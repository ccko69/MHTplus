package com.ccko.mhtplus.core.translation;

import com.ccko.mhtplus.core.processing.CancellationToken;
import com.jlpka.langidentify.Detector;
import com.jlpka.langidentify.Language;
import com.jlpka.langidentify.Model;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Fully offline language identification using the compact LangIdentify lite profiles.
 * The detector instance is confined to one worker thread because its scoring buffers
 * are intentionally not thread-safe.
 */
public final class OfflineLanguageDetector implements LanguageDetector {
  private static final String LANGUAGE_GROUPS = "europe,cjk,arabic_alphabet,unique_alphabet";

  private final ExecutorService executor = Executors.newSingleThreadExecutor(runnable -> {
    Thread thread = new Thread(runnable, "mhtplus-language-id");
    thread.setDaemon(true);
    return thread;
  });
  private final AtomicBoolean closed = new AtomicBoolean(false);
  private volatile Detector detector;

  @Override
  public void detectLanguage(String text, CancellationToken token, Callback callback) {
    if (text == null || text.trim().isEmpty()) {
      callback.onFailure(new IllegalArgumentException("There is no text to identify."));
      return;
    }
    if (closed.get()) {
      callback.onFailure(new IllegalStateException("The language detector has been closed."));
      return;
    }
    if (token != null && token.isCancelled()) {
      return;
    }

    Future<?> future = executor.submit(() -> {
      try {
        if (token != null && token.isCancelled()) return;
        Detector activeDetector = getDetector();
        Language language = activeDetector.detect(text);
        String languageTag = language == null ? "" : language.isoCode();
        if (languageTag == null || languageTag.trim().isEmpty() || "und".equalsIgnoreCase(languageTag)) {
          throw new IllegalStateException("The source language could not be detected confidently.");
        }
        if (token == null || !token.isCancelled()) {
          callback.onSuccess(languageTag.toLowerCase(java.util.Locale.ROOT));
        }
      } catch (Exception error) {
        if (token == null || !token.isCancelled()) {
          callback.onFailure(error);
        }
      }
    });

    if (token != null) {
      token.addCancellationListener(() -> future.cancel(true));
    }
  }

  private Detector getDetector() throws IOException {
    Detector current = detector;
    if (current != null) return current;
    synchronized (this) {
      current = detector;
      if (current == null) {
        List<Language> languages = new ArrayList<>(new LinkedHashSet<>(
            Language.fromCommaSeparated(LANGUAGE_GROUPS)));
        Model model = Model.loadLite(languages);
        current = new Detector(model);
        detector = current;
      }
    }
    return current;
  }

  @Override
  public void close() {
    if (closed.compareAndSet(false, true)) {
      executor.shutdownNow();
    }
  }
}
