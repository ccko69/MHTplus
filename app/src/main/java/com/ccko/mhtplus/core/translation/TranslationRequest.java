package com.ccko.mhtplus.core.translation;

/** Immutable provider-independent translation request. */
public final class TranslationRequest {
  private final String text;
  private final String sourceLanguageTag;
  private final String targetLanguageTag;

  public TranslationRequest(String text, String sourceLanguageTag, String targetLanguageTag) {
    this.text = text == null ? "" : text;
    this.sourceLanguageTag = sourceLanguageTag == null ? "" : sourceLanguageTag;
    this.targetLanguageTag = targetLanguageTag == null ? "" : targetLanguageTag;
  }
  public String getText() {
    return text;
  }
  public String getSourceLanguageTag() {
    return sourceLanguageTag;
  }
  public String getTargetLanguageTag() {
    return targetLanguageTag;
  }
}
