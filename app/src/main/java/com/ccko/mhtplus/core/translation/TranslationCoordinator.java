package com.ccko.mhtplus.core.translation;

import com.ccko.mhtplus.core.ocr.OcrTextBlock;
import com.ccko.mhtplus.core.processing.CancellationToken;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Resolves the source language, prepares the requested offline model and performs
 * translations. It contains no Android View or rendering logic.
 */
public final class TranslationCoordinator {
  public interface TextCallback {
    void onStatus(String message);

    void onSuccess(TranslationResult result);

    void onFailure(Exception error);
  }

  public interface BlocksCallback {
    void onStatus(String message, int completed, int total);

    void onSuccess(List<TranslatedTextBlock> results, String resolvedSourceLanguageTag);

    void onFailure(Exception error);
  }

  private final LanguageDetector languageDetector;
  private final TranslationModelManager modelManager;
  private final TranslationEngine translationEngine;

  public TranslationCoordinator(LanguageDetector languageDetector, TranslationModelManager modelManager,
      TranslationEngine translationEngine) {
    if (modelManager == null || translationEngine == null) {
      throw new IllegalArgumentException("Translation model manager and engine are required.");
    }
    this.languageDetector = languageDetector;
    this.modelManager = modelManager;
    this.translationEngine = translationEngine;
  }

  public CancellationToken translateText(String text, String requestedSourceTag, String requestedTargetTag,
      TextCallback callback) {
    CancellationToken token = new CancellationToken();
    if (text == null || text.trim().isEmpty()) {
      callback.onFailure(new IllegalArgumentException("There is no text to translate."));
      return token;
    }
    String targetTag = normalizeTag(requestedTargetTag, "en");
    resolveSourceLanguage(text, requestedSourceTag, token, new SourceCallback() {
      @Override
      public void onSuccess(String sourceTag) {
        prepareAndTranslate(text, sourceTag, targetTag, token, callback);
      }

      @Override
      public void onFailure(Exception error) {
        if (!token.isCancelled()) {
          callback.onFailure(error);
        }
      }

      @Override
      public void onStatus(String message) {
        if (!token.isCancelled()) {
          callback.onStatus(message);
        }
      }
    });
    return token;
  }

  public CancellationToken translateBlocks(List<OcrTextBlock> blocks, String requestedSourceTag, String requestedTargetTag,
      BlocksCallback callback) {
    CancellationToken token = new CancellationToken();
    List<OcrTextBlock> safeBlocks = blocks == null ? Collections.emptyList() : new ArrayList<>(blocks);
    if (safeBlocks.isEmpty()) {
      callback.onSuccess(Collections.emptyList(), "");
      return token;
    }

    StringBuilder joinedText = new StringBuilder();
    for (OcrTextBlock block : safeBlocks) {
      if (block != null && !block.getText().trim().isEmpty()) {
        if (joinedText.length() > 0) {
          joinedText.append('\n');
        }
        joinedText.append(block.getText());
      }
    }
    if (joinedText.length() == 0) {
      callback.onSuccess(Collections.emptyList(), "");
      return token;
    }

    String targetTag = normalizeTag(requestedTargetTag, "en");
    resolveSourceLanguage(joinedText.toString(), requestedSourceTag, token, new SourceCallback() {
      @Override
      public void onSuccess(String sourceTag) {
        if (token.isCancelled()) {
          return;
        }
        if (sameLanguage(sourceTag, targetTag)) {
          List<TranslatedTextBlock> identityResults = new ArrayList<>();
          for (OcrTextBlock block : safeBlocks) {
            if (block != null) {
              identityResults.add(new TranslatedTextBlock(block.getId(), block.getText(), block.getText(), block.getBounds(), ""));
            }
          }
          callback.onSuccess(identityResults, sourceTag);
          return;
        }
        callback.onStatus("Preparing translation model...", 0, safeBlocks.size());
        modelManager.ensureModel(sourceTag, targetTag, token, new TranslationModelManager.Callback() {
          @Override
          public void onReady() {
            if (!token.isCancelled()) {
              translateBlockAt(0, safeBlocks, new ArrayList<>(), sourceTag, targetTag, token, callback);
            }
          }

          @Override
          public void onFailure(Exception error) {
            if (!token.isCancelled()) {
              callback.onFailure(error);
            }
          }

          @Override
          public void onStatus(String message) {
            if (!token.isCancelled()) {
              callback.onStatus(message, 0, safeBlocks.size());
            }
          }
        });
      }

      @Override
      public void onFailure(Exception error) {
        if (!token.isCancelled()) {
          callback.onFailure(error);
        }
      }

      @Override
      public void onStatus(String message) {
        if (!token.isCancelled()) {
          callback.onStatus(message, 0, safeBlocks.size());
        }
      }
    });
    return token;
  }

  private void translateBlockAt(int index, List<OcrTextBlock> blocks, List<TranslatedTextBlock> results,
      String sourceTag, String targetTag, CancellationToken token, BlocksCallback callback) {
    if (token.isCancelled()) {
      return;
    }
    if (index >= blocks.size()) {
      callback.onSuccess(Collections.unmodifiableList(new ArrayList<>(results)), sourceTag);
      return;
    }

    OcrTextBlock block = blocks.get(index);
    if (block == null || block.getText().trim().isEmpty()) {
      if (block != null) {
        results.add(new TranslatedTextBlock(block.getId(), block.getText(), "", block.getBounds(), "Empty OCR block."));
      }
      callback.onStatus("Translating blocks...", index + 1, blocks.size());
      translateBlockAt(index + 1, blocks, results, sourceTag, targetTag, token, callback);
      return;
    }

    TranslationRequest request = new TranslationRequest(block.getText(), sourceTag, targetTag);
    translationEngine.translate(request, token, new TranslationEngine.Callback() {
      @Override
      public void onSuccess(String translatedText) {
        if (token.isCancelled()) {
          return;
        }
        results.add(new TranslatedTextBlock(block.getId(), block.getText(), translatedText, block.getBounds(), ""));
        callback.onStatus("Translating blocks...", index + 1, blocks.size());
        translateBlockAt(index + 1, blocks, results, sourceTag, targetTag, token, callback);
      }

      @Override
      public void onFailure(Exception error) {
        if (token.isCancelled()) {
          return;
        }
        results.add(new TranslatedTextBlock(block.getId(), block.getText(), "", block.getBounds(), safeMessage(error)));
        callback.onStatus("Translating blocks...", index + 1, blocks.size());
        translateBlockAt(index + 1, blocks, results, sourceTag, targetTag, token, callback);
      }
    });
  }

  private void prepareAndTranslate(String text, String sourceTag, String targetTag, CancellationToken token,
      TextCallback callback) {
    if (token.isCancelled()) {
      return;
    }
    if (sameLanguage(sourceTag, targetTag)) {
      callback.onSuccess(new TranslationResult(text, sourceTag, targetTag));
      return;
    }

    callback.onStatus("Preparing translation model...");
    modelManager.ensureModel(sourceTag, targetTag, token, new TranslationModelManager.Callback() {
      @Override
      public void onReady() {
        if (token.isCancelled()) {
          return;
        }
        callback.onStatus("Translating...");
        translationEngine.translate(new TranslationRequest(text, sourceTag, targetTag), token, new TranslationEngine.Callback() {
          @Override
          public void onSuccess(String translatedText) {
            if (!token.isCancelled()) {
              callback.onSuccess(new TranslationResult(translatedText, sourceTag, targetTag));
            }
          }

          @Override
          public void onFailure(Exception error) {
            if (!token.isCancelled()) {
              callback.onFailure(error);
            }
          }

        });
      }

      @Override
      public void onFailure(Exception error) {
        if (!token.isCancelled()) {
          callback.onFailure(error);
        }
      }

      @Override
      public void onStatus(String message) {
        if (!token.isCancelled()) {
          callback.onStatus(message);
        }
      }
    });
  }

  private void resolveSourceLanguage(String text, String requestedSourceTag, CancellationToken token, SourceCallback callback) {
    String sourceTag = normalizeTag(requestedSourceTag, "auto");
    if (!"auto".equals(sourceTag)) {
      callback.onSuccess(sourceTag);
      return;
    }
    if (languageDetector == null) {
      callback.onFailure(new IllegalStateException("Automatic language detection is unavailable."));
      return;
    }
    callback.onStatus("Detecting language...");
    languageDetector.detectLanguage(text, token, new LanguageDetector.Callback() {
      @Override
      public void onSuccess(String detectedTag) {
        if (!token.isCancelled()) {
          String resolved = normalizeTag(detectedTag, "");
          if (resolved.isEmpty() || "und".equals(resolved) || "auto".equals(resolved)) {
            callback.onFailure(new IllegalStateException("The source language could not be detected."));
          } else {
            callback.onSuccess(resolved);
          }
        }
      }

      @Override
      public void onFailure(Exception error) {
        if (!token.isCancelled()) {
          callback.onFailure(error);
        }
      }
    });
  }

  private boolean sameLanguage(String sourceTag, String targetTag) {
    return languageFamily(sourceTag).equals(languageFamily(targetTag));
  }

  private String languageFamily(String tag) {
    String normalized = normalizeTag(tag, "");
    int separator = normalized.indexOf('-');
    return separator >= 0 ? normalized.substring(0, separator) : normalized;
  }

  private String normalizeTag(String tag, String fallback) {
    return tag == null || tag.trim().isEmpty() ? fallback : tag.trim().toLowerCase(Locale.ROOT);
  }

  private String safeMessage(Exception error) {
    if (error == null || error.getLocalizedMessage() == null || error.getLocalizedMessage().trim().isEmpty()) {
      return "Translation failed.";
    }
    return error.getLocalizedMessage();
  }

  private interface SourceCallback {
    void onStatus(String message);

    void onSuccess(String sourceTag);

    void onFailure(Exception error);
  }

  public void close() {
    try {
      if (translationEngine != null) {
        translationEngine.close();
      }
    } catch (Exception ignored) {
    }
    try {
      if (languageDetector != null) {
        languageDetector.close();
      }
    } catch (Exception ignored) {
    }
  }
}
