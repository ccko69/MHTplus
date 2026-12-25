package com.ccko.mhtplus.core.ocr;

import android.graphics.Rect;
/** A stable OCR text block with coordinates in the source bitmap's pixel space. */
public final class OcrTextBlock {
  private final String id;
  private final String text;
  private final Rect bounds;

  public OcrTextBlock(String id, String text, Rect bounds) {
    this.id = id == null ? "" : id;
    this.text = text == null ? "" : text;
    this.bounds = bounds == null ? null : new Rect(bounds);
  }
  public String getId() {
    return id;
  }
  public String getText() {
    return text;
  }
  /** Returns a defensive copy; coordinates are relative to the OCR source bitmap. */
  public Rect getBounds() {
    return bounds == null ? null : new Rect(bounds);
  }
}
