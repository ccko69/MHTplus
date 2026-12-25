package com.ccko.mhtplus.core.ocr;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
/** Provider-independent OCR result. */
public final class OcrResult {
  private final List<OcrTextBlock> blocks;
  private final int imageWidth;
  private final int imageHeight;

  public OcrResult(List<OcrTextBlock> blocks, int imageWidth, int imageHeight) {
    List<OcrTextBlock> safeBlocks = blocks == null ? new ArrayList<>() : new ArrayList<>(blocks);
    this.blocks = Collections.unmodifiableList(safeBlocks);
    this.imageWidth = Math.max(0, imageWidth);
    this.imageHeight = Math.max(0, imageHeight);
  }
  public List<OcrTextBlock> getBlocks() {
    return blocks;
  }
  public int getImageWidth() {
    return imageWidth;
  }
  public int getImageHeight() {
    return imageHeight;
  }
  public String getFullText() {
    StringBuilder text = new StringBuilder();
    for (OcrTextBlock block : blocks) {
      if (block.getText().isEmpty()) {
        continue;
      }
      if (text.length() > 0) {
        text.append('\n');
      }
      text.append(block.getText());
    }
    return text.toString();
  }
}
