package com.ccko.mhtplus.core.translation

import android.content.Context
import android.os.Build
import java.io.File
import com.ccko.mhtplus.core.processing.CancellationToken
import io.github.yinvoker.foxlet.Foxlet
import io.github.yinvoker.foxlet.LanguagePair
import io.github.yinvoker.foxlet.ModelRetention
import io.github.yinvoker.foxlet.ModelSource
import io.github.yinvoker.foxlet.Threading
import io.github.yinvoker.foxlet.Workload
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Duration.Companion.seconds

/**
 * Offline translation adapter backed by Foxlet Translate (Bergamot/Marian).
 *
 * The Foxlet client is shared for the lifetime of the Android process because its
 * native runtime permits only one active client per process. Each adapter instance
 * owns only its request scope; closing an Activity must not shut down the process
 * client while another Activity may be using it.
 *
 * Models are prepared on demand. Foxlet downloads a missing model during prepare();
 * after it is installed, inference is performed locally. Persian output uses the
 * source -> English -> Persian pivot for non-English source languages. Both pivot
 * models are retained together during inference for faster full-page block translation.
 */
class FoxletTranslationEngine(context: Context) : TranslationEngine, TranslationModelManager {
    private val appContext = context.applicationContext
    private val requestScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val closed = java.util.concurrent.atomic.AtomicBoolean(false)

    override fun ensureModel(
        sourceLanguageTag: String,
        targetLanguageTag: String,
        token: CancellationToken,
        callback: TranslationModelManager.Callback
    ) {
        launchRequest(token, callback::onFailure) {
            requireSupportedAbi()
            FoxletClientHolder.operationMutex.withLock {
                val client = FoxletClientHolder.get(appContext)
                val route = resolveRoute(sourceLanguageTag, targetLanguageTag)
                route.forEach { leg ->
                    if (token.isCancelled) throw CancellationException("Translation was cancelled.")
                    callback.onStatus("Preparing ${leg.from} → ${leg.to} translation model…")
                    prepareModel(client, leg.asLanguagePair()) { stage ->
                        if (!token.isCancelled) {
                            callback.onStatus("${leg.from} → ${leg.to}: $stage")
                        }
                    }
                    // Models are stored on disk in the app-owned lang directory. Keep
                    // prepared models available for the paired pivot and subsequent blocks.
                }
                if (!token.isCancelled) callback.onReady()
            }
        }
    }

    override fun translate(
        request: TranslationRequest,
        token: CancellationToken,
        callback: TranslationEngine.Callback
    ) {
        launchRequest(token, callback::onFailure) {
            requireSupportedAbi()
            FoxletClientHolder.operationMutex.withLock {
                val client = FoxletClientHolder.get(appContext)
                val route = resolveRoute(request.sourceLanguageTag, request.targetLanguageTag)
                val translated = if (route.size == 1) {
                    val model = prepareModel(client, route[0].asLanguagePair()) { /* prepared by coordinator */ }
                    client.translator.translate(request.text, model)
                } else {
                    val firstModel = prepareModel(client, route[0].asLanguagePair()) { /* prepared by coordinator */ }
                    if (token.isCancelled) throw CancellationException("Translation was cancelled.")
                    val secondModel = prepareModel(client, route[1].asLanguagePair()) { /* prepared by coordinator */ }
                    if (token.isCancelled) throw CancellationException("Translation was cancelled.")
                    client.translator.translatePivot(request.text, firstModel, secondModel)
                }
                if (!token.isCancelled) callback.onSuccess(translated)
            }
        }
    }

    private fun launchRequest(
        token: CancellationToken,
        onFailure: (Exception) -> Unit,
        block: suspend () -> Unit
    ) {
        if (closed.get()) {
            onFailure(IllegalStateException("The translation engine has been closed."))
            return
        }
        if (token.isCancelled) return

        val job: Job = requestScope.launch {
            try {
                block()
            } catch (_: CancellationException) {
                // Cancellation is expected when the user changes language or closes OCR.
            } catch (error: Exception) {
                if (!token.isCancelled) onFailure(error)
            }
        }
        token.addCancellationListener(Runnable { job.cancel() })
    }

    private fun requireSupportedAbi() {
        if (Build.SUPPORTED_ABIS.none { it.equals("arm64-v8a", ignoreCase = true) }) {
            throw UnsupportedOperationException(
                "Offline Bergamot translation currently requires an arm64-v8a Android device."
            )
        }
    }

    private data class ModelRoute(val from: String, val to: String) {
        fun asLanguagePair(): LanguagePair = LanguagePair(from, to)
    }

    private fun resolveRoute(sourceLanguageTag: String, targetLanguageTag: String): List<ModelRoute> {
        val source = canonicalModelTag(sourceLanguageTag)
        val target = canonicalModelTag(targetLanguageTag)
        require(source.isNotBlank()) { "A source language is required." }
        require(target == "en" || target == "fa") {
            "MHT+ currently supports English and Persian translation targets."
        }
        if (target == "fa" && source != "en") {
            return listOf(ModelRoute(source, "en"), ModelRoute("en", "fa"))
        }
        return listOf(ModelRoute(source, target))
    }

    private fun canonicalModelTag(languageTag: String): String {
        val tag = languageTag.trim().replace('_', '-').lowercase(java.util.Locale.ROOT)
        if (tag.isEmpty()) return ""
        return when {
            tag == "zh" || tag == "zh-cn" || tag == "zh-sg" || tag == "zh-hans" -> "zh-Hans"
            tag == "zh-tw" || tag == "zh-hk" || tag == "zh-mo" || tag == "zh-hant" -> "zh-Hant"
            else -> tag.substringBefore('-')
        }
    }

    private suspend fun prepareModel(
        client: Foxlet,
        pair: LanguagePair,
        onProgress: (String) -> Unit
    ) = client.models.prepare(pair) { progress ->
        onProgress(progress.stage.toString())
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            requestScope.cancel()
        }
        // Do not call Foxlet.shutdown() here: this adapter belongs to an Activity,
        // while FoxletClientHolder owns the single client for the whole app process.
    }

    private object FoxletClientHolder {
        private val creationMutex = Mutex()
        // Serialize preparation and inference against the shared process client so requests
        // from multiple Activity instances cannot interfere with one another.
        val operationMutex = Mutex()
        @Volatile private var sharedClient: Foxlet? = null

        suspend fun get(context: Context): Foxlet {
            sharedClient?.let { return it }
            return creationMutex.withLock {
                sharedClient ?: run {
                    val appContext = context.applicationContext
                    val modelDirectory = File(
                        appContext.getExternalFilesDir(null) ?: appContext.filesDir,
                        "lang"
                    ).apply { mkdirs() }
                    Foxlet.create(appContext) {
                        models {
                            source = ModelSource.Mozilla
                            directory = modelDirectory
                        }
                        translation {
                            // Use the SDK's device-aware pivot workload strategy and keep
                            // models warm across the screen's sequential OCR blocks.
                            threading = Threading.Auto(Workload.PIVOT)
                            retention = ModelRetention.Idle(300.seconds)
                        }
                    }.also { created -> sharedClient = created }
                }
            }
        }
    }
}
