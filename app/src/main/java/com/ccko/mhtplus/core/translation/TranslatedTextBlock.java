package com.ccko.mhtplus.core.translation;

import android.graphics.Rect;
/** Translation result mapped back to the original OCR block ID and bounds. */
public final class TranslatedTextBlock {
  private final String id;
  private final String sourceText;
  private final String translatedText;
  private final Rect bounds;
  private final String errorMessage;

  public TranslatedTextBlock(String id, String sourceText, String translatedText, Rect bounds,
    String errorMessage) {
    this.id = id == null ? "" : id;
    this.sourceText = sourceText == null ? "" : sourceText;
    this.translatedText = translatedText == null ? "" : translatedText;
    this.bounds = bounds == null ? null : new Rect(bounds);
    this.errorMessage = errorMessage == null ? "" : errorMessage;
  }
  public String getId() {
    return id;
  }
  public String getSourceText() {
    return sourceText;
  }
  public String getTranslatedText() {
    return translatedText;
  }
  public Rect getBounds() {
    return bounds == null ? null : new Rect(bounds);
  }
  public String getErrorMessage() {
    return errorMessage;
  }
}
