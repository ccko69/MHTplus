package com.ccko.mhtplus.core.processing;

import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
/**
 * Cooperative cancellation token for asynchronous OCR and translation work.
 * Adapters may register a listener to cancel underlying work where supported.
 */
public final class CancellationToken {
  private final AtomicBoolean cancelled = new AtomicBoolean(false);
  private final CopyOnWriteArrayList<Runnable> cancellationListeners = new CopyOnWriteArrayList<>();

  public void cancel() {
    if (!cancelled.compareAndSet(false, true)) {
      return;
    }
    for (Runnable listener : cancellationListeners) {
      try {
        listener.run();
      } catch (RuntimeException ignored) {
        // A listener must not prevent other operations from being cancelled.
      }
    }
    cancellationListeners.clear();
  }
  public boolean isCancelled() {
    return cancelled.get();
  }
  /** Registers an action that runs once if this token is cancelled. */
  public void addCancellationListener(Runnable listener) {
    if (listener == null) {
      return;
    }
    if (cancelled.get()) {
      listener.run();
      return;
    }
    cancellationListeners.add(listener);
    // Close the race where cancellation occurs immediately after the first check.
    if (cancelled.get() && cancellationListeners.remove(listener)) {
      listener.run();
    }
  }
}
