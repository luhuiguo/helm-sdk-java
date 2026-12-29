// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import java.util.Objects;

/**
 * Request to read revision history for a Helm release (newest revision first).
 *
 * @param release target release reference
 * @param max maximum revisions to return (0 uses Helm default)
 */
public record HistoryRequest(ReleaseRef release, int max) {
  /** Validates release reference and max bound. */
  public HistoryRequest {
    Objects.requireNonNull(release, "release");
    if (max < 0 || max > 1024) {
      throw new IllegalArgumentException("max must be in 0..1024");
    }
  }

  /**
   * Creates a history request with default revision cap.
   *
   * @param release target release
   * @return history request
   */
  public static HistoryRequest of(ReleaseRef release) {
    return new HistoryRequest(release, 0);
  }
}
