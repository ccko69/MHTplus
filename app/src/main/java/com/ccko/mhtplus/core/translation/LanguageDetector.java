package com.ccko.mhtplus.core.translation;

import com.ccko.mhtplus.core.processing.CancellationToken;
/** Replaceable on-device language-identification contract. */
public interface LanguageDetector {
  interface Callback {
    void onSuccess(String languageTag);

    void onFailure(Exception error);
  }

  void detectLanguage(String text, CancellationToken token, Callback callback);

  void close();
}
