// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Cooperative cancellation token for in-flight native Helm SDK calls. Calling {@link #cancel()}
 * from any thread immediately signals the native Go {@code context.Context} via {@code
 * helm_sdk_cancel}.
 */
public final class CancelToken {
  private final AtomicBoolean cancelled = new AtomicBoolean(false);
  private final AtomicReference<Runnable> hook = new AtomicReference<>();

  /** Creates a new active cancellation token. */
  public CancelToken() {}

  /**
   * Signals cancellation for any operation bound to this token. Safe to call multiple times or
   * before the operation begins.
   */
  public void cancel() {
    if (cancelled.compareAndSet(false, true)) {
      Runnable action = hook.getAndSet(null);
      if (action != null) {
        action.run();
      }
    }
  }

  /**
   * Returns whether cancellation has been requested.
   *
   * @return {@code true} if cancelled
   */
  public boolean isCancelled() {
    return cancelled.get();
  }

  /**
   * Registers an internal native cancellation callback. Invokes immediately if already cancelled.
   *
   * @param action callback to cancel the active native call
   */
  public void bind(Runnable action) {
    Objects.requireNonNull(action, "action");
    if (cancelled.get()) {
      action.run();
      return;
    }
    hook.set(action);
    if (cancelled.get()) {
      Runnable pending = hook.getAndSet(null);
      if (pending != null) {
        pending.run();
      }
    }
  }

  /** Clears any bound native callback after the call finishes. */
  public void clear() {
    hook.set(null);
  }
}
