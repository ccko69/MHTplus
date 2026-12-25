package com.ccko.mhtplus;

import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
public class OcrHudHelper {
  private final View hudCard;
  private final View fullMode, miniMode;
  private float dX, dY;
  private static float lastX = -1, lastY = -1;

  public interface HudListener {
    void onCaptureDraw(); // CHANGED: Capture button always triggers Draw mode

    void onCaptureFullPage(); // NEW: Toggle button triggers FullPage mode

    void onClose();

    void onPickSource();

    void onPickTarget();
  }

  public OcrHudHelper(View hudCard, HudListener listener) {
    this.hudCard = hudCard;
    this.fullMode = hudCard.findViewById(R.id.panel_full_mode);
    this.miniMode = hudCard.findViewById(R.id.panel_mini_mode);
    if (lastX != -1 && lastY != -1) {
      hudCard.setX(lastX);
      hudCard.setY(lastY);
    }
    setupUniversalTouchLogic(listener);
  }
  private void setupUniversalTouchLogic(final HudListener listener) {
    final int touchSlop = ViewConfiguration.get(hudCard.getContext()).getScaledTouchSlop();
    final boolean[] isDragging = { false };
    final float[] startRawX = { 0 }, startRawY = { 0 };
    final GestureDetector detector = new GestureDetector(hudCard.getContext(),
      new GestureDetector.SimpleOnGestureListener() {
        @Override
        public boolean onSingleTapConfirmed(MotionEvent e) {
          // PASS RAW COORDINATES HERE (e.getRawX, e.getRawY)
          handleUniversalClick(e.getRawX(), e.getRawY(), listener);
          return true;
        }
        @Override
        public boolean onDoubleTap(MotionEvent e) {
          isDragging[0] = false;
          toggleMode();
          return true;
        }
      });
    hudCard.setOnTouchListener((view, event) -> {
      detector.onTouchEvent(event);
      switch (event.getActionMasked()) {
        case MotionEvent.ACTION_DOWN:
          dX = view.getX() - event.getRawX();
          dY = view.getY() - event.getRawY();
          startRawX[0] = event.getRawX();
          startRawY[0] = event.getRawY();
          isDragging[0] = false;
          return true;
        case MotionEvent.ACTION_MOVE:
          if (!isDragging[0]) {
            float dist = (float) Math
              .hypot(event.getRawX() - startRawX[0], event.getRawY() - startRawY[0]);
            if (dist > touchSlop)
              isDragging[0] = true;
          }
          if (isDragging[0]) {
            float newX = event.getRawX() + dX;
            float newY = event.getRawY() + dY;
            View parent = (View) view.getParent();
            newX = Math.max(0, Math.min(newX, parent.getWidth() - view.getWidth()));
            newY = Math.max(0, Math.min(newY, parent.getHeight() - view.getHeight()));
            view.setX(newX);
            view.setY(newY);
            // save the last position.
            lastX = newX;
            lastY = newY;
          }
          return true;
        case MotionEvent.ACTION_UP:
          return isDragging[0];
      }
      return false;
    });
  }
  private void handleUniversalClick(float rawX, float rawY, HudListener listener) {
    if (fullMode.getVisibility() == View.VISIBLE) {
      if (isTouchAt(hudCard.findViewById(R.id.btn_ocr_capture), rawX, rawY)) {
        // Capture button always triggers Draw mode
        listener.onCaptureDraw();
      } else if (isTouchAt(hudCard.findViewById(R.id.btn_mode_toggle), rawX, rawY)) {
        // Toggle button triggers FullPage mode
        listener.onCaptureFullPage();
      } else if (isTouchAt(hudCard.findViewById(R.id.btn_ocr_close), rawX, rawY)) {
        listener.onClose();
      } else if (isTouchAt(hudCard.findViewById(R.id.btn_source_lang), rawX, rawY)) {
        listener.onPickSource();
      } else if (isTouchAt(hudCard.findViewById(R.id.btn_target_lang), rawX, rawY)) {
        listener.onPickTarget();
      }
    } else {
      // Mini mode - just trigger Draw mode
      listener.onCaptureDraw();
    }
  }
  private boolean isTouchAt(View v, float rawX, float rawY) {
    if (v == null || v.getVisibility() != View.VISIBLE)
      return false;
    int[] location = new int[2];
    v.getLocationOnScreen(location); // Get absolute pixel position on display
    int left = location[0];
    int top = location[1];
    int right = left + v.getWidth();
    int bottom = top + v.getHeight();
    return rawX >= left && rawX <= right && rawY >= top && rawY <= bottom;
  }
  public void toggleMode() {
    boolean isFull = fullMode.getVisibility() == View.VISIBLE;
    fullMode.setVisibility(isFull ? View.GONE : View.VISIBLE);
    miniMode.setVisibility(isFull ? View.VISIBLE : View.GONE);
  }
}
