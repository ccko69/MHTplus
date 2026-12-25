package com.ccko.mhtplus.core.translation;

import com.ccko.mhtplus.core.processing.CancellationToken;
/** Translation inference contract. Model availability is managed separately. */
public interface TranslationEngine {
  interface Callback {
    void onSuccess(String translatedText);

    void onFailure(Exception error);
  }

  void translate(TranslationRequest request, CancellationToken token, Callback callback);

  void close();
}
