package com.ccko.mhtplus;

import android.content.Context;
import android.graphics.*;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.util.AttributeSet;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import androidx.annotation.Nullable;
import com.ccko.mhtplus.core.ocr.OcrEngine;
import com.ccko.mhtplus.core.ocr.OcrResult;
import com.ccko.mhtplus.core.ocr.OcrTextBlock;
import com.ccko.mhtplus.core.processing.CancellationToken;
import com.ccko.mhtplus.core.translation.TranslatedTextBlock;
import com.ccko.mhtplus.core.translation.TranslationCoordinator;
import com.ccko.mhtplus.core.translation.TranslationResult;
import java.util.HashMap;
import java.util.Map;

/**
 * OcrOverlayView: A custom View placed on top of the WebView to handle user selection (cropping)
 * and display of translated text results.
 */
public class OcrOverlayView extends View {
  // ============================================================
  // 0. Class-level constants and fields
  // ============================================================
  private static final String TAG = "OcrOverlayView";
  // --- Visual / bitmap state
  private Bitmap sourceBitmap;
  private final Paint clearPaint = new Paint();
  private final Paint selectionPaint = new Paint();
  private final Paint textPaint = new Paint();
  private final Rect textDisplayBounds = new Rect();
  // --- Selection tracking
  private float startX = 0f;
  private float startY = 0f;
  private float endX = 0f;
  private float endY = 0f;
  private boolean isSelecting = false;
  // --- Provider-independent OCR / translation dependencies
  private OcrEngine ocrEngine;
  private TranslationCoordinator translationCoordinator;
  private CancellationToken activeOcrToken;
  private CancellationToken activeTranslationToken;
  private long ocrGeneration = 0L;
  private long translationGeneration = 0L;
  // Text results
  private String recognizedText = ""; // user-facing OCR status / result
  private String translatedText = ""; // final translated text to display
  // Language tags
  private String sourceLanguageTag = "auto"; // "auto" means detect
  private String targetLanguageTag = "en"; // default target
  // Listener for activity to restore touch handling etc.
  public interface SelectionListener {
    void onSelectionFinished();

    void onSelectionCancelled();
  }

  private SelectionListener selectionListener;
  // --- Lens/FullPage Mode state
  private boolean isFullPageMode = false;
  private boolean isJapaneseSource = false;
  private final java.util.List<TranslatedBlock> fullPageResults = new java.util.ArrayList<>();

  // Helper class for spatial results
  private static class TranslatedBlock {
    final String id;
    final android.graphics.Rect bounds;
    String translatedText;

    TranslatedBlock(String id, android.graphics.Rect bounds, String text) {
      this.id = id;
      this.bounds = bounds == null ? null : new android.graphics.Rect(bounds);
      this.translatedText = text == null ? "" : text;
    }
  }

  // ============================================================
  // 1. Constructors and initialization
  // 1.1 Constructors
  // 1.2 init() - paints, language identifier
  // ============================================================
  public OcrOverlayView(Context context) {
    this(context, null);
  }

  public OcrOverlayView(Context context, @Nullable AttributeSet attrs) {
    super(context, attrs);
    init();
  }

  private void init() {
    // Paints
    clearPaint.setColor(Color.TRANSPARENT);
    selectionPaint.setColor(Color.RED);
    selectionPaint.setStyle(Paint.Style.STROKE);
    selectionPaint.setStrokeWidth(3f);
    textPaint.setColor(Color.WHITE);
    textPaint.setTextSize(30f);
    textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
    // By default overlay is not clickable until a bitmap is prepared
    setClickable(false);
    setFocusable(false);
  }

  // ============================================================
  // 2. Public API - configuration and listener wiring
  // 2.1 SelectionListener
  // 2.2 Setters / getters for language tags
  // 2.3 engine wiring / prepareForSelection / reset helpers
  // ============================================================
  // 2.1 SelectionListener
  public void setSelectionListener(SelectionListener l) {
    this.selectionListener = l;
  }

  // 2.2 Language tag setters/getters
  public void setSourceLanguageTag(String tag) {
    String newTag = (tag == null || tag.isEmpty()) ? "auto" : tag;
    if (!newTag.equals(this.sourceLanguageTag)) {
      this.sourceLanguageTag = newTag;
      cancelActiveTranslation();
    }
  }

  public String getSourceLanguageTag() {
    return sourceLanguageTag;
  }

  public void setTargetLanguageTag(String tag) {
    String newTag = (tag == null || tag.isEmpty() || tag.equalsIgnoreCase("auto")) ? "en" : tag;
    if (!newTag.equals(this.targetLanguageTag)) {
      this.targetLanguageTag = newTag;
      cancelActiveTranslation();
    }
  }

  public String getTargetLanguageTag() {
    return targetLanguageTag;
  }

  private void cancelActiveTranslation() {
    translationGeneration++;
    if (activeTranslationToken != null) {
      activeTranslationToken.cancel();
      activeTranslationToken = null;
    }
  }

  private void cancelActiveOcr() {
    ocrGeneration++;
    if (activeOcrToken != null) {
      activeOcrToken.cancel();
      activeOcrToken = null;
    }
  }

  private void cancelActiveProcessing() {
    cancelActiveOcr();
    cancelActiveTranslation();
  }

  public void setOcrEngine(OcrEngine engine) {
    if (this.ocrEngine != engine) {
      cancelActiveOcr();
      this.ocrEngine = engine;
    }
  }

  public void setTranslationCoordinator(TranslationCoordinator coordinator) {
    if (this.translationCoordinator != coordinator) {
      cancelActiveTranslation();
      this.translationCoordinator = coordinator;
    }
  }

  public void setSourceBitmap(Bitmap bitmap) {
    cancelActiveProcessing();
    this.sourceBitmap = bitmap;
    this.recognizedText = "";
    this.translatedText = "";
    if (bitmap != null) {
      Log.d(TAG, "Set source bitmap: " + bitmap.getWidth() + "x" + bitmap.getHeight());
    }
    invalidate();
  }

  /**
   * Prepare the overlay with a captured screenshot bitmap. Makes the overlay clickable and ready
   * for selection.
   */
  public void prepareForSelection(Bitmap bitmap) {
    cancelActiveProcessing();
    this.sourceBitmap = bitmap;
    this.recognizedText = "";
    this.translatedText = "";
    this.startX = this.startY = this.endX = this.endY = 0;
    this.isSelecting = false;
    if (bitmap != null) {
      Log.d(TAG, "Captured bitmap: " + bitmap.getWidth() + "x" + bitmap.getHeight());
    }
    setClickable(bitmap != null);
    setFocusable(bitmap != null);
    invalidate();
  }

  /**
   * Reset selection state and clear texts without hiding the overlay. Useful when re-using the
   * overlay while keeping it visible.
   */
  public void resetSelectionState() {
    cancelActiveProcessing();
    this.isSelecting = false;
    this.startX = this.startY = this.endX = this.endY = 0;
    this.recognizedText = "";
    this.translatedText = "";
    this.isFullPageMode = false;
    this.fullPageResults.clear();
    invalidate();
  }

  // ============================================================
  // 3. Drawing logic
  // 3.1 onDraw
  // 3.2 helper draw methods
  // ============================================================
  @Override
  protected void onDraw(Canvas canvas) {
    super.onDraw(canvas);
    // Nothing to draw until a captured bitmap exists
    if (sourceBitmap == null) return;
    // Draw captured bitmap as background
    canvas.drawBitmap(sourceBitmap, 0, 0, null);
    // Compute selection rectangle
    float left = Math.min(startX, endX);
    float top = Math.min(startY, endY);
    float right = Math.max(startX, endX);
    float bottom = Math.max(startY, endY);
    // Draw dimmed mask and selection border
    if (isSelecting || (right > left && bottom > top)) {
      // Mask areas around selection
      canvas.drawRect(0, 0, getWidth(), top, clearPaint); // top
      canvas.drawRect(0, bottom, getWidth(), getHeight(), clearPaint); // bottom
      canvas.drawRect(0, top, left, bottom, clearPaint); // left
      canvas.drawRect(right, top, getWidth(), bottom, clearPaint); // right
      // Selection border
      canvas.drawRect(left, top, right, bottom, selectionPaint);
    } else {
      // Full mask when no selection yet
      canvas.drawRect(0, 0, getWidth(), getHeight(), clearPaint);
    }
    // ... existing bitmap and mask drawing ...
    if (isFullPageMode) {
      // LENS MODE: Draw all translated blocks in their original positions
      for (TranslatedBlock block : fullPageResults) {
        if (block.bounds != null && !block.translatedText.isEmpty()) {
          drawResultText(
              canvas,
              block.bounds.left,
              block.bounds.top,
              block.bounds.right,
              block.bounds.bottom,
              block.translatedText);
        }
      }
      // Show hint to dismiss if results are ready and no processing message
      if (!fullPageResults.isEmpty() && recognizedText.isEmpty()) {
        drawDismissHint(canvas);
      } else if (!recognizedText.isEmpty()) {
        // Show processing status
        drawInstructionText(canvas, recognizedText);
      }
    } else {
      // Draw recognized or translated text
      if (!translatedText.isEmpty()) {
        drawResultText(canvas, left, top, right, bottom, translatedText);
      } else if (!recognizedText.isEmpty()) {
        drawInstructionText(canvas, recognizedText);
      }
    }
  }

  // private TextPaint textPaint = new TextPaint();
  // Centered instruction text (keeps previous look but uses StaticLayout for wrapping)
  private void drawInstructionText(Canvas canvas, String text) {
    final int padding = 24;
    textPaint.setAntiAlias(true);
    textPaint.setTextSize(40f);
    textPaint.setColor(Color.WHITE);
    textPaint.setTextAlign(Paint.Align.LEFT);
    int availWidth = Math.min(getWidth() - padding * 2, 800);
    TextPaint tp = new TextPaint(textPaint);
    tp.setAntiAlias(true);
    tp.setTextSize(40f);
    tp.setColor(textPaint.getColor());
    StaticLayout layout =
        new StaticLayout(text, tp, availWidth, Layout.Alignment.ALIGN_NORMAL, 1.0f, 0f, false);
    int layoutWidth = layout.getWidth();
    int layoutHeight = layout.getHeight();
    float cx = getWidth() / 2f;
    float cy = getHeight() / 2f;
    float left = cx - layoutWidth / 2f - padding;
    float top = cy - layoutHeight / 2f - padding;
    float right = cx + layoutWidth / 2f + padding;
    float bottom = cy + layoutHeight / 2f + padding;
    Paint bg = new Paint();
    bg.setColor(Color.argb(200, 0, 0, 0));
    canvas.drawRoundRect(left, top, right, bottom, 16f, 16f, bg);
    canvas.save();
    canvas.translate(left + padding, top + padding);
    layout.draw(canvas);
    canvas.restore();
  }

  // Small hint at bottom of screen to indicate tap-to-dismiss
  private void drawDismissHint(Canvas canvas) {
    final String hint = "Tap anywhere to close";
    textPaint.setAntiAlias(true);
    textPaint.setTextSize(24f);
    textPaint.setColor(Color.WHITE);
    textPaint.setTextAlign(Paint.Align.CENTER);
    float textWidth = textPaint.measureText(hint);
    float x = getWidth() / 2f;
    float y = getHeight() - 60f;
    // Small background
    Paint bgPaint = new Paint();
    bgPaint.setColor(Color.argb(180, 0, 0, 0));
    canvas.drawRoundRect(
        x - textWidth / 2f - 16f, y - 32f, x + textWidth / 2f + 16f, y + 8f, 12f, 12f, bgPaint);
    canvas.drawText(hint, x, y, textPaint);
  }

  // Draw translated text near or inside the user's selection box.
  // If a selection exists, prefer placing the translation above the box (if space), otherwise
  // below.
  // If no selection, center on screen. The translation may extend beyond the selection rectangle.
  private void drawResultText(
      Canvas canvas,
      float selLeft,
      float selTop,
      float selRight,
      float selBottom,
      String textToDraw) {
    // In fullPage mode, use specialized compact rendering
    if (isFullPageMode) {
      drawFullPageBlock(canvas, selLeft, selTop, selRight, selBottom, textToDraw);
      return;
    }
    textPaint.setAntiAlias(true);
    textPaint.setTextSize(30f);
    textPaint.setColor(Color.WHITE);
    textPaint.setTextAlign(Paint.Align.LEFT);
    final int padding = 20;
    final int maxWidth = Math.min(getWidth() - padding * 2, 900); // cap width for readability
    // Create StaticLayout for multiline wrapping (older API constructor)
    TextPaint tp1 = new TextPaint(textPaint);
    tp1.setAntiAlias(true);
    tp1.setTextSize(40f);
    tp1.setColor(textPaint.getColor());
    TextPaint tp = new TextPaint(textPaint);
    tp.setAntiAlias(true);
    tp.setTextSize(textPaint.getTextSize());
    int screenMax = getWidth() - padding;
    int selWidth = (int) Math.max((selRight - selLeft) - padding, 300);
    int availWidth = Math.min(screenMax, Math.max(selWidth, 300));
    StaticLayout layout =
        new StaticLayout(
            translatedText, tp, availWidth, Layout.Alignment.ALIGN_NORMAL, 1.0f, 0f, false);
    int layoutWidth = layout.getWidth();
    int layoutHeight = layout.getHeight();
    // Determine preferred placement relative to selection
    float outLeft, outTop;
    boolean hasSelection = (selRight > selLeft && selBottom > selTop);
    if (hasSelection) {
      // Try placing above selection
      float aboveTop = selTop - layoutHeight - padding * 2 - 8f;
      if (aboveTop >= 0) {
        outLeft = clamp(selLeft, padding, getWidth() - layoutWidth - padding);
        outTop = aboveTop;
      } else {
        // Place below selection if not enough space above
        float belowTop = selBottom + 8f;
        outLeft = clamp(selLeft, padding, getWidth() - layoutWidth - padding);
        // If below would go off-screen vertically, clamp to fit
        outTop = Math.min(belowTop, getHeight() - layoutHeight - padding);
        if (outTop < padding) outTop = padding;
      }
    } else {
      // No selection: center horizontally and vertically
      outLeft = (getWidth() - layoutWidth) / 2f;
      outTop = (getHeight() - layoutHeight) / 2f;
    }
    // Background box (rounded)
    float boxLeft = outLeft - padding;
    float boxTop = outTop - padding;
    float boxRight = outLeft + layoutWidth + padding;
    float boxBottom = outTop + layoutHeight + padding;
    Paint bgPaint = new Paint();
    bgPaint.setColor(Color.argb(230, 0, 0, 0));
    canvas.drawRoundRect(boxLeft, boxTop, boxRight, boxBottom, 16f, 16f, bgPaint);
    // Draw the layout; allow it to extend beyond selection rectangle horizontally if needed
    canvas.save();
    canvas.translate(outLeft, outTop);
    layout.draw(canvas);
    canvas.restore();
  }

  private void drawRotatedJapaneseBlock(
      Canvas canvas, float left, float top, float right, float bottom, String text) {
    final int padding = 6;
    final float minTextSize = 12f;
    final float maxTextSize = 22f;

    float availableWidth = right - left - padding * 2;
    float availableHeight = bottom - top - padding * 2;

    if (availableWidth <= 0 || availableHeight <= 0) {
      return;
    }

    TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    tp.setColor(Color.WHITE);

    StaticLayout layout = null;

    // After rotation, layout width uses the block's height.
    // Layout height uses the block's width.
    for (float textSize = maxTextSize; textSize >= minTextSize; textSize -= 0.5f) {

      tp.setTextSize(textSize);

      layout =
          new StaticLayout(
              text,
              tp,
              Math.max(1, (int) availableHeight),
              Layout.Alignment.ALIGN_CENTER,
              1.0f,
              0f,
              false);

      if (layout.getHeight() <= availableWidth) {
        break;
      }
    }

    // Keep the existing dark background for now.
    Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    bgPaint.setColor(Color.argb(230, 0, 0, 0));
    canvas.drawRect(left, top, right, bottom, bgPaint);

    // Rotate the text 90 degrees clockwise around the block center.
    canvas.save();

    canvas.translate((left + right) / 2f, (top + bottom) / 2f);

    canvas.rotate(90f);

    canvas.translate(-layout.getWidth() / 2f, -layout.getHeight() / 2f);

    layout.draw(canvas);
    canvas.restore();
  }

  // Specialized drawing for fullPage mode - compact overlay directly on original text
  private void drawFullPageBlock(
      Canvas canvas, float left, float top, float right, float bottom, String text) {
    final int padding = 6;
    final int minTextSize = 12;
    final int maxTextSize = 22;
    // 1. Calculate available space in the original text area
    float availableWidth = right - left - padding * 2;
    float availableHeight = bottom - top - padding * 2;
    // 2. Find the best text size that fits (if possible)
    if (isJapaneseSource && (bottom - top) > (right - left)) {
      drawRotatedJapaneseBlock(canvas, left, top, right, bottom, text);
      return;
    }
    TextPaint tp = new TextPaint();
    tp.setAntiAlias(true);
    tp.setColor(Color.WHITE);
    float textSize = maxTextSize;
    tp.setTextSize(textSize);
    StaticLayout layout = null;
    boolean fits = false;
    // Try to find a text size that fits within the original area
    while (textSize >= minTextSize) {
      layout =
          new StaticLayout(
              text, tp, (int) availableWidth, Layout.Alignment.ALIGN_NORMAL, 1.0f, 0f, false);
      if (layout.getHeight() <= availableHeight) {
        fits = true;
        break;
      }
      textSize -= 0.5f; // Reduce gradually
      tp.setTextSize(textSize);
    }
    // 3. If text doesn't fit even at minimum size, use minimum size
    if (!fits) {
      tp.setTextSize(minTextSize);
      layout =
          new StaticLayout(
              text, tp, (int) availableWidth, Layout.Alignment.ALIGN_NORMAL, 1.0f, 0f, false);
    }
    // 4. Calculate required height for the text (with padding)
    float requiredHeight = layout.getHeight() + padding * 2;
    float originalHeight = bottom - top;
    // 5. Adjust background height if text needs more space
    float finalBottom = bottom;
    if (requiredHeight > originalHeight) {
      // Expand background downward
      float expandBy = requiredHeight - originalHeight;
      finalBottom = top + requiredHeight;
      // Note: You might want to clear any overlapping content here
      // or ensure this doesn't overlap with other blocks
    }
    // 6. Draw the background (expanded if needed)
    Paint bgPaint = new Paint();
    bgPaint.setColor(Color.argb(230, 0, 0, 0));
    canvas.drawRect(left, top, right, finalBottom, bgPaint);
    // 7. Center the text vertically in the final background
    float finalAvailableHeight = finalBottom - top - padding * 2;
    float verticalOffset = top + padding + (finalAvailableHeight - layout.getHeight()) / 2;
    canvas.save();
    canvas.translate(left + padding, verticalOffset);
    layout.draw(canvas);
    canvas.restore();
  }

  // Utility: clamp value between min and max
  private float clamp(float value, float min, float max) {
    if (value < min) return min;
    if (value > max) return max;
    return value;
  }

  // ============================================================
  // 4. Touch & selection logic
  // 4.1 onTouchEvent (new, minimal, consumes events)
  // 4.2 commented backup of previous version (kept as requested)
  // ============================================================
  @Override
  public boolean onTouchEvent(MotionEvent event) {
    // Guard: only handle touches when a bitmap is prepared and overlay is clickable
    if (sourceBitmap == null || !isClickable()) {
      return false;
    }
    // In fullPage mode, allow tap to dismiss
    if (isFullPageMode) {
      if (event.getAction() == MotionEvent.ACTION_UP) {
        // User tapped - they want to dismiss/cancel
        if (selectionListener != null) {
          selectionListener.onSelectionCancelled();
        }
      }
      return true;
    }
    float x = event.getX();
    float y = event.getY();
    switch (event.getAction()) {
      case MotionEvent.ACTION_DOWN:
        isSelecting = true;
        startX = x;
        startY = y;
        endX = x;
        endY = y;
        recognizedText = "Selecting area...";
        translatedText = "";
        invalidate();
        break;
      case MotionEvent.ACTION_MOVE:
        if (isSelecting) {
          endX = x;
          endY = y;
          invalidate();
        }
        break;
      case MotionEvent.ACTION_UP:
        isSelecting = false;
        endX = x;
        endY = y;
        int left = (int) Math.min(startX, endX);
        int top = (int) Math.min(startY, endY);
        int right = (int) Math.max(startX, endX);
        int bottom = (int) Math.max(startY, endY);
        // dp-based threshold to distinguish taps from real selections
        final float MIN_SELECTION_DP = 12f;
        final float density = getResources().getDisplayMetrics().density;
        final int minPx = (int) (MIN_SELECTION_DP * density + 0.5f);
        if (right - left > minPx && bottom - top > minPx) {
          // Valid selection: perform OCR. Do NOT notify activity here;
          // the overlay will notify after OCR+translation completes.
          performOcr(left, top, right, bottom);
        } else {
          // Too small: treat as cancel. Notify listener only about cancellation.
          // Do NOT call any activity toggle that hides toolbar/overlay here.
          resetSelectionState();
          if (selectionListener != null) {
            selectionListener.onSelectionCancelled();
          }
        }
        invalidate();
        break;
    }
    // Consume the touch while overlay is active so taps don't propagate and hide toolbar
    return true;
  }

  // ============================================================
  // 5. OCR trigger and provider-independent processing flow
  // ============================================================
  private void performOcr(int left, int top, int right, int bottom) {
    try {
      int width = right - left;
      int height = bottom - top;
      if (width <= 0 || height <= 0) {
        Log.w(TAG, "performOcr: invalid crop size");
        if (selectionListener != null) {
          selectionListener.onSelectionCancelled();
        }
        return;
      }
      if (ocrEngine == null) {
        showOcrFailure(new IllegalStateException("OCR engine is unavailable."));
        return;
      }
      Bitmap cropped = Bitmap.createBitmap(sourceBitmap, left, top, width, height);
      isFullPageMode = false;
      recognizedText = "Recognizing text...";
      translatedText = "";
      invalidate();
      startOcr(cropped);
    } catch (Exception error) {
      Log.e(TAG, "performOcr failed", error);
      showOcrFailure(error);
    }
  }

  private void startOcr(Bitmap bitmap) {
    if (ocrEngine == null || bitmap == null) {
      showOcrFailure(new IllegalStateException("OCR engine or source image is unavailable."));
      return;
    }
    final long requestGeneration = ++ocrGeneration;
    activeOcrToken =
        ocrEngine.recognize(
            bitmap,
            sourceLanguageTag,
            new OcrEngine.Callback() {
              @Override
              public void onSuccess(OcrResult result) {
                post(
                    () -> {
                      if (requestGeneration != ocrGeneration) {
                        return;
                      }
                      activeOcrToken = null;
                      handleOcrSuccess(result);
                    });
              }

              @Override
              public void onFailure(Exception error) {
                post(
                    () -> {
                      if (requestGeneration != ocrGeneration) {
                        return;
                      }
                      activeOcrToken = null;
                      showOcrFailure(error);
                    });
              }
            });
  }

  private void handleOcrSuccess(OcrResult result) {
    if (result == null || result.getBlocks().isEmpty()) {
      recognizedText = "No text recognized.";
      translatedText = "";
      invalidate();
      if (selectionListener != null) {
        selectionListener.onSelectionFinished();
      }
      return;
    }
    if (isFullPageMode) {
      processFullPageBlocks(result);
      return;
    }
    recognizedText = result.getFullText();
    if (recognizedText.trim().isEmpty()) {
      recognizedText = "No text recognized.";
      invalidate();
      if (selectionListener != null) {
        selectionListener.onSelectionFinished();
      }
      return;
    }
    translateText(recognizedText);
  }

  private void showOcrFailure(Exception error) {
    Log.e(TAG, "OCR processing failed", error);
    recognizedText = "OCR failed: " + safeMessage(error);
    translatedText = "";
    invalidate();
    // A processing failure is not a user cancellation. Keep the overlay visible so
    // the underlying initialization/model error remains readable and diagnosable.
    if (selectionListener != null) {
      selectionListener.onSelectionFinished();
    }
  }

  private void processFullPageBlocks(OcrResult result) {
    fullPageResults.clear();
    for (OcrTextBlock block : result.getBlocks()) {
      if (block != null) {
        fullPageResults.add(new TranslatedBlock(block.getId(), block.getBounds(), ""));
      }
    }
    if (fullPageResults.isEmpty()) {
      recognizedText = "No text found on page.";
      invalidate();
      if (selectionListener != null) {
        selectionListener.onSelectionFinished();
      }
      return;
    }
    if (translationCoordinator == null) {
      recognizedText = "Translation engine is unavailable.";
      invalidate();
      if (selectionListener != null) {
        selectionListener.onSelectionFinished();
      }
      return;
    }
    cancelActiveTranslation();
    final long requestGeneration = ++translationGeneration;
    recognizedText = "Preparing translation...";
    invalidate();
    activeTranslationToken =
        translationCoordinator.translateBlocks(
            result.getBlocks(),
            sourceLanguageTag,
            targetLanguageTag,
            new TranslationCoordinator.BlocksCallback() {
              @Override
              public void onStatus(String message, int completed, int total) {
                post(
                    () -> {
                      if (requestGeneration != translationGeneration) {
                        return;
                      }
                      recognizedText =
                          total > 0 && message.startsWith("Translating")
                              ? message + " " + completed + "/" + total
                              : message;
                      invalidate();
                    });
              }

              @Override
              public void onSuccess(
                  java.util.List<TranslatedTextBlock> translatedBlocks,
                  String resolvedSourceLanguageTag) {
                post(
                    () -> {
                      if (requestGeneration != translationGeneration) {
                        return;
                      }
                      isJapaneseSource =
                          resolvedSourceLanguageTag != null
                              && resolvedSourceLanguageTag
                                  .toLowerCase(java.util.Locale.ROOT)
                                  .startsWith("ja");

                      Map<String, TranslatedBlock> blocksById = new HashMap<>();
                      for (TranslatedBlock block : fullPageResults) {
                        blocksById.put(block.id, block);
                      }
                      int failedCount = 0;
                      for (TranslatedTextBlock translated : translatedBlocks) {
                        TranslatedBlock target = blocksById.get(translated.getId());
                        if (target != null) {
                          target.translatedText = translated.getTranslatedText();
                        }
                        if (!translated.getErrorMessage().isEmpty()) {
                          failedCount++;
                        }
                      }
                      recognizedText =
                          failedCount == 0
                              ? ""
                              : failedCount + " text block(s) could not be translated.";
                      activeTranslationToken = null;
                      invalidate();
                      if (selectionListener != null) {
                        selectionListener.onSelectionFinished();
                      }
                    });
              }

              @Override
              public void onFailure(Exception error) {
                post(
                    () -> {
                      if (requestGeneration != translationGeneration) {
                        return;
                      }
                      recognizedText = "Translation failed: " + safeMessage(error);
                      activeTranslationToken = null;
                      invalidate();
                      if (selectionListener != null) {
                        selectionListener.onSelectionFinished();
                      }
                    });
              }
            });
  }

  /** Runs OCR across the captured viewport and translates each block independently. */
  public void performFullPageOcr() {
    if (sourceBitmap == null || ocrEngine == null) {
      recognizedText = "OCR is unavailable.";
      invalidate();
      return;
    }
    cancelActiveProcessing();
    isFullPageMode = true;
    fullPageResults.clear();
    recognizedText = "Analyzing page...";
    translatedText = "";
    invalidate();
    startOcr(sourceBitmap);
  }

  private void translateText(String text) {
    if (translationCoordinator == null) {
      recognizedText = "Translation engine is unavailable.";
      translatedText = text;
      invalidate();
      if (selectionListener != null) {
        selectionListener.onSelectionFinished();
      }
      return;
    }
    cancelActiveTranslation();
    final long requestGeneration = ++translationGeneration;
    recognizedText = "Preparing translation...";
    translatedText = "";
    invalidate();
    activeTranslationToken =
        translationCoordinator.translateText(
            text,
            sourceLanguageTag,
            targetLanguageTag,
            new TranslationCoordinator.TextCallback() {
              @Override
              public void onStatus(String message) {
                post(
                    () -> {
                      if (requestGeneration != translationGeneration) {
                        return;
                      }
                      recognizedText = message;
                      invalidate();
                    });
              }

              @Override
              public void onSuccess(TranslationResult result) {
                post(
                    () -> {
                      if (requestGeneration != translationGeneration) {
                        return;
                      }
                      translatedText = result.getTranslatedText();
                      recognizedText = "";
                      activeTranslationToken = null;
                      invalidate();
                      if (selectionListener != null) {
                        selectionListener.onSelectionFinished();
                      }
                    });
              }

              @Override
              public void onFailure(Exception error) {
                post(
                    () -> {
                      if (requestGeneration != translationGeneration) {
                        return;
                      }
                      translatedText = "";
                      recognizedText = "Translation failed: " + safeMessage(error);
                      activeTranslationToken = null;
                      invalidate();
                      if (selectionListener != null) {
                        selectionListener.onSelectionFinished();
                      }
                    });
              }
            });
  }

  private String safeMessage(Exception error) {
    if (error == null
        || error.getLocalizedMessage() == null
        || error.getLocalizedMessage().trim().isEmpty()) {
      return "Unknown error.";
    }
    return error.getLocalizedMessage();
  }

  // ============================================================
  // 7. Utilities and lifecycle helpers
  // 7.1 clearSelectionBitmap
  // 7.2 closeTranslationResources
  // ============================================================
  public void clearSelectionBitmap() {
    cancelActiveProcessing();
    try {
      if (this.sourceBitmap != null && !this.sourceBitmap.isRecycled()) {
        this.sourceBitmap.recycle();
      }
    } catch (Exception ignored) {
    }
    this.sourceBitmap = null;
    setClickable(false);
    setFocusable(false);
    this.recognizedText = "";
    this.translatedText = "";
    invalidate();
  }

  /** Close translation resources. Call from Activity.onDestroy(). */
  public void closeTranslationResources() {
    cancelActiveProcessing();
    if (translationCoordinator != null) {
      translationCoordinator.close();
      translationCoordinator = null;
    }
  }
}
