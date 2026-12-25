package com.ccko.mhtplus.core.translation;

/** Immutable translation output with the resolved source and requested target tags. */
public final class TranslationResult {
  private final String translatedText;
  private final String sourceLanguageTag;
  private final String targetLanguageTag;

  public TranslationResult(String translatedText, String sourceLanguageTag,
    String targetLanguageTag) {
    this.translatedText = translatedText == null ? "" : translatedText;
    this.sourceLanguageTag = sourceLanguageTag == null ? "" : sourceLanguageTag;
    this.targetLanguageTag = targetLanguageTag == null ? "" : targetLanguageTag;
  }
  public String getTranslatedText() {
    return translatedText;
  }
  public String getSourceLanguageTag() {
    return sourceLanguageTag;
  }
  public String getTargetLanguageTag() {
    return targetLanguageTag;
  }
}
