// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import java.util.Locale;

/** Summary outcome of executing Helm release test hooks. */
public enum ReleaseTestOutcome {
  /** All executed test hooks succeeded. */
  PASSED,
  /** One or more test hooks failed. */
  FAILED,
  /** Release contained no test hooks. */
  NO_TESTS;

  /**
   * Maps a wire outcome string to {@link ReleaseTestOutcome}.
   *
   * @param raw wire value
   * @return test outcome
   */
  public static ReleaseTestOutcome fromWire(String raw) {
    if (raw == null || raw.isBlank()) {
      return FAILED;
    }
    try {
      return valueOf(raw.trim().toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException ex) {
      return FAILED;
    }
  }
}
