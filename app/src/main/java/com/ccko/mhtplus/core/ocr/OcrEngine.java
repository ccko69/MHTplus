package com.ccko.mhtplus.core.ocr;

import android.graphics.Bitmap;
import com.ccko.mhtplus.core.processing.CancellationToken;
/** Replaceable OCR provider contract. */
public interface OcrEngine {
  interface Callback {
    void onSuccess(OcrResult result);

    void onFailure(Exception error);
  }

  /** Recognizes text in a bitmap. Bounds in the result use the bitmap's pixel coordinates. */
  CancellationToken recognize(Bitmap bitmap, String requestedLanguageTag, Callback callback);

  void close();
}
