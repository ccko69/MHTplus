package com.ccko.mhtplus.core.ocr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.util.Log
import com.ccko.mhtplus.core.processing.CancellationToken
import com.paddle.ocr.EngineConfig
import com.paddle.ocr.PaddleOCR
import com.paddle.ocr.PaddleOCRConfig
import com.paddle.ocr.util.OpenCVUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.ceil
import kotlin.math.floor

/**
 * PaddleOCR Android adapter. Recognition models are supplied as app assets and loaded
 * lazily. Auto mode compares script-specialized recognizers and keeps the strongest
 * script-consistent result. The rest of the application sees only OcrEngine/OcrResult.
 */
class PaddleOcrEngine(context: Context) : OcrEngine {
    private val appContext = context.applicationContext
    private val requestScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val engineMutex = Mutex()
    // Keep a single ONNX pipeline resident. Each PaddleOCR instance owns both a detector
    // and a recognizer session; retaining every Auto profile would multiply memory use.
    private var activeProfile: RecognitionProfile? = null
    private var activeEngine: PaddleOCR? = null
    private val closed = AtomicBoolean(false)
    @Volatile private var openCvReady = false

    override fun recognize(
        bitmap: Bitmap,
        requestedLanguageTag: String?,
        callback: OcrEngine.Callback
    ): CancellationToken {
        val token = CancellationToken()
        if (bitmap.isRecycled) {
            callback.onFailure(IllegalArgumentException("The source bitmap has already been recycled."))
            return token
        }
        if (closed.get()) {
            callback.onFailure(IllegalStateException("The OCR engine has been closed."))
            return token
        }

        val job: Job = requestScope.launch {
            try {
                val result = engineMutex.withLock {
                    ensureOpenCvInitialized()
                    val tag = normalizeLanguageTag(requestedLanguageTag)
                    val profiles = profilesFor(tag)
                    Log.i(TAG, "OCR start: source=$tag, image=${bitmap.width}x${bitmap.height}, profiles=$profiles")
                    val candidates = ArrayList<ProfileResult>(profiles.size)

                    for (profile in profiles) {
                        if (token.isCancelled) throw CancellationException("OCR was cancelled.")
                        val engine = getEngine(profile)
                        val run = engine.recognize(bitmap)
                        if (token.isCancelled) throw CancellationException("OCR was cancelled.")
                        val mapped = mapResults(run.results, bitmap.width, bitmap.height)
                        Log.i(TAG, "OCR profile=$profile: sdkResults=${run.results.size}, mappedBlocks=${mapped.blocks.size}, totalMs=${run.totalTimeMs}")
                        if (mapped.blocks.isNotEmpty()) {
                            val meanConfidence = run.results.map { it.confidence }.average()
                                .toFloat().coerceIn(0f, 1f)
                            candidates.add(
                                ProfileResult(
                                    result = mapped,
                                    score = scoreCandidate(profile, mapped.blocks, meanConfidence)
                                )
                            )
                        }
                        // Explicit language mode has one profile. Auto mode evaluates
                        // each relevant script model, then selects one coherent result.
                    }

                    val selected = candidates
                        .filter { it.score >= 0f }
                        .maxByOrNull { it.score }
                    selected?.result ?: OcrResult(emptyList(), bitmap.width, bitmap.height)
                }
                if (!token.isCancelled) {
                    Log.i(TAG, "OCR complete: blocks=${result.blocks.size}")
                    callback.onSuccess(result)
                }
            } catch (_: CancellationException) {
                // Stale/closed OCR jobs are expected to cancel without updating the overlay.
            } catch (error: Exception) {
                Log.e(TAG, "OCR request failed", error)
                if (!token.isCancelled) callback.onFailure(error)
            } catch (error: LinkageError) {
                Log.e(TAG, "OCR native dependency failed to load", error)
                if (!token.isCancelled) {
                    callback.onFailure(IllegalStateException(
                        "OCR native runtime could not load. Check the OpenCV and ONNX Runtime dependencies.", error
                    ))
                }
            }
        }
        token.addCancellationListener(Runnable { job.cancel() })
        return token
    }

    private suspend fun ensureOpenCvInitialized() {
        if (openCvReady) return
        Log.i(TAG, "Initializing OpenCV native library (opencv_java4)")
        if (!OpenCVUtils.init(appContext)) {
            Log.e(TAG, "OpenCV native initialization returned false; verify com.quickbirdstudios:opencv:4.5.3.0")
            throw IllegalStateException(
                "PaddleOCR could not initialize OpenCV (opencv_java4). Verify the OpenCV 4.5.3.0 dependency and device ABI."
            )
        }
        openCvReady = true
        Log.i(TAG, "OpenCV native runtime initialized")
    }

    private suspend fun getEngine(profile: RecognitionProfile): PaddleOCR {
        if (activeProfile == profile) {
            activeEngine?.let { return it }
        }

        // Release the previous detector + recognizer sessions before loading another
        // profile. Auto mode is slower because it switches profiles, but peak native
        // memory stays bounded to one OCR pipeline.
        activeEngine?.release()
        activeEngine = null
        activeProfile = null

        requireAsset(DETECTOR_ASSET)
        requireAsset(profile.recognitionAsset)
        requireAsset(profile.configAsset)
        Log.i(TAG, "Loading PaddleOCR profile=$profile")
        val created = try {
            PaddleOCR.create(
                context = appContext,
                config = PaddleOCRConfig(
                    detMaxSideLimit = 4000,
                    detThresh = 0.3f,
                    detBoxThresh = 0.6f,
                    recScoreThresh = 0.0f,
                    recBatchSize = 1
                ),
                engineConfig = EngineConfig(numThreads = 2),
                detModelAssetPath = DETECTOR_ASSET,
                recModelAssetPath = profile.recognitionAsset,
                recConfigAssetPath = profile.configAsset
            )
        } catch (error: Exception) {
            Log.e(TAG, "Failed to create PaddleOCR profile=$profile. Check ONNX model paths and runtime compatibility.", error)
            throw IllegalStateException(
                "Could not load PaddleOCR profile ${profile.name}. Check the detector/recognizer inference.onnx assets and ONNX Runtime 1.21.1.",
                error
            )
        } catch (error: LinkageError) {
            Log.e(TAG, "PaddleOCR native/linkage error while creating profile=$profile", error)
            throw IllegalStateException("PaddleOCR native runtime could not be linked.", error)
        }
        Log.i(TAG, "PaddleOCR profile=$profile loaded in ${created.coldLoadTimeMs}ms")
        activeProfile = profile
        activeEngine = created
        return created
    }


    private fun requireAsset(path: String) {
        try {
            appContext.assets.open(path).use { /* Verify that the required model asset exists. */ }
        } catch (error: Exception) {
            throw IllegalStateException(
                "Missing PaddleOCR asset '$path'. Follow PADDLEOCR_SETUP.md to install the models.",
                error
            )
        }
    }

    private fun mapResults(
        recognized: List<com.paddle.ocr.model.OCRResult>,
        imageWidth: Int,
        imageHeight: Int
    ): OcrResult {
        val blocks = ArrayList<OcrTextBlock>(recognized.size)
        var index = 0
        for (item in recognized) {
            val text = item.text.trim()
            if (text.isEmpty()) continue
            val points = item.box.points
            if (points.isEmpty()) continue

            val left = floor(points.minOf { it.x }.toDouble()).toInt().coerceIn(0, imageWidth - 1)
            val top = floor(points.minOf { it.y }.toDouble()).toInt().coerceIn(0, imageHeight - 1)
            val right = ceil(points.maxOf { it.x }.toDouble()).toInt().coerceIn(left + 1, imageWidth)
            val bottom = ceil(points.maxOf { it.y }.toDouble()).toInt().coerceIn(top + 1, imageHeight)
            if (right > left && bottom > top) {
                blocks.add(OcrTextBlock("paddle-$index", text, Rect(left, top, right, bottom)))
                index++
            }
        }
        return OcrResult(blocks, imageWidth, imageHeight)
    }

    private fun scoreCandidate(
        profile: RecognitionProfile,
        blocks: List<OcrTextBlock>,
        meanConfidence: Float
    ): Float {
        val combined = blocks.joinToString(" ") { it.text }
        val letters = combined.codePoints().filter { Character.isLetter(it) }.toArray()
        if (letters.isEmpty()) return 0f

        // Require at least one character from the recognizer's intended script. Several
        // multilingual recognizers can emit Latin-looking output for an unsupported script;
        // counting Latin as a match for every profile would let a wrong model win Auto mode.
        val matching = letters.count { codePoint ->
            val script = Character.UnicodeScript.of(codePoint)
            when (profile) {
                RecognitionProfile.CJK -> script == Character.UnicodeScript.HAN ||
                    script == Character.UnicodeScript.HIRAGANA || script == Character.UnicodeScript.KATAKANA
                RecognitionProfile.KOREAN -> script == Character.UnicodeScript.HANGUL
                RecognitionProfile.ARABIC -> script == Character.UnicodeScript.ARABIC
                RecognitionProfile.CYRILLIC -> script == Character.UnicodeScript.CYRILLIC
                RecognitionProfile.GREEK -> script == Character.UnicodeScript.GREEK
                RecognitionProfile.LATIN -> script == Character.UnicodeScript.LATIN
            }
        }
        if (matching == 0) return -1f

        val scriptRatio = matching.toFloat() / letters.size.toFloat()
        // Even a small amount of the target script is useful on mixed-language pages;
        // model confidence then distinguishes plausible recognition from noisy output.
        return (scriptRatio * 0.65f) + (meanConfidence * 0.35f)
    }

    private fun profilesFor(tag: String): List<RecognitionProfile> {
        if (tag == "auto") return AUTO_PROFILES
        val baseTag = tag.substringBefore('-')
        return when {
            baseTag == "ja" || baseTag == "zh" -> listOf(RecognitionProfile.CJK)
            baseTag == "ko" -> listOf(RecognitionProfile.KOREAN)
            baseTag in ARABIC_SCRIPT_LANGUAGES -> listOf(RecognitionProfile.ARABIC)
            baseTag in CYRILLIC_LANGUAGES -> listOf(RecognitionProfile.CYRILLIC)
            baseTag == "el" -> listOf(RecognitionProfile.GREEK)
            baseTag in LATIN_SCRIPT_LANGUAGES -> listOf(RecognitionProfile.LATIN)
            else -> AUTO_PROFILES
        }
    }

    private fun normalizeLanguageTag(languageTag: String?): String {
        val normalized = languageTag?.trim()?.replace('_', '-')?.lowercase(Locale.ROOT).orEmpty()
        return if (normalized.isBlank() || normalized == "und" || normalized == "auto") "auto" else normalized
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        requestScope.cancel()
        cleanupScope.launch {
            try {
                engineMutex.withLock {
                    try {
                        activeEngine?.release()
                    } catch (_: Exception) {
                        // Cleanup still clears references if ONNX session release fails.
                    } finally {
                        activeEngine = null
                        activeProfile = null
                    }
                }
            } finally {
                cleanupScope.cancel()
            }
        }
    }

    private data class ProfileResult(
        val result: OcrResult,
        val score: Float
    )

    private enum class RecognitionProfile(
        val recognitionAsset: String,
        val configAsset: String
    ) {
        CJK(
            "paddleocr/rec/ppocrv5_mobile/inference.onnx",
            "paddleocr/rec/ppocrv5_mobile/inference.yml"
        ),
        KOREAN(
            "paddleocr/rec/korean_ppocrv5_mobile/inference.onnx",
            "paddleocr/rec/korean_ppocrv5_mobile/inference.yml"
        ),
        ARABIC(
            "paddleocr/rec/arabic_ppocrv5_mobile/inference.onnx",
            "paddleocr/rec/arabic_ppocrv5_mobile/inference.yml"
        ),
        CYRILLIC(
            "paddleocr/rec/cyrillic_ppocrv5_mobile/inference.onnx",
            "paddleocr/rec/cyrillic_ppocrv5_mobile/inference.yml"
        ),
        GREEK(
            "paddleocr/rec/el_ppocrv5_mobile/inference.onnx",
            "paddleocr/rec/el_ppocrv5_mobile/inference.yml"
        ),
        LATIN(
            "paddleocr/rec/latin_ppocrv5_mobile/inference.onnx",
            "paddleocr/rec/latin_ppocrv5_mobile/inference.yml"
        )
    }

    private companion object {
        private const val TAG = "MHTplus.PaddleOCR"
        private const val DETECTOR_ASSET = "paddleocr/det/ppocrv5_mobile/inference.onnx"
        private val AUTO_PROFILES = listOf(
            RecognitionProfile.CJK,
            RecognitionProfile.KOREAN,
            RecognitionProfile.ARABIC,
            RecognitionProfile.CYRILLIC,
            RecognitionProfile.GREEK,
            RecognitionProfile.LATIN
        )
        private val ARABIC_SCRIPT_LANGUAGES = setOf("ar", "fa", "ur", "ps", "ug", "ku", "sd")
        private val CYRILLIC_LANGUAGES = setOf(
            "ru", "uk", "be", "bg", "sr", "mk", "mn", "kk", "ky", "tg", "tt", "ba", "cv"
        )
        private val LATIN_SCRIPT_LANGUAGES = setOf(
            "af", "bs", "ca", "cs", "cy", "da", "de", "en", "es", "et", "eu",
            "fi", "fr", "ga", "gl", "hr", "hu", "id", "is", "it", "la", "lb", "lt",
            "lv", "mi", "ms", "mt", "nl", "no", "oc", "pl", "pt", "ro", "rm", "sk",
            "sl", "sq", "sv", "sw", "tl", "tr", "uz", "vi", "az"
        )
    }
}
