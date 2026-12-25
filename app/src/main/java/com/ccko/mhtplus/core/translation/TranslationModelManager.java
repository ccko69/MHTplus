package com.ccko.mhtplus.core.translation;

import com.ccko.mhtplus.core.processing.CancellationToken;

/** Handles the availability/download lifecycle of a source-target model pair. */
public interface TranslationModelManager {
  interface Callback {
    void onReady();

    void onFailure(Exception error);

    /** Optional progress/status update while an offline model is prepared or downloaded. */
    default void onStatus(String message) {
    }
  }

  void ensureModel(String sourceLanguageTag, String targetLanguageTag, CancellationToken token, Callback callback);
}
