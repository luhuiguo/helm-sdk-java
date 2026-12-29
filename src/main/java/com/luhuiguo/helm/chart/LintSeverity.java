// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.chart;

/** Severity levels reported by official Helm chart linting. */
public enum LintSeverity {
  /** Informational suggestion; never fails lint. */
  INFO,
  /** Warning; fails lint only when {@code strict} mode is enabled. */
  WARNING,
  /** Error; always fails lint. */
  ERROR
}
