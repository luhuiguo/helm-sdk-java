// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.chart;

import java.util.List;
import java.util.Objects;

/**
 * Result of running official Helm lint rules on a chart.
 *
 * @param passed {@code true} if no failing findings were reported under the selected strictness
 * @param diagnostics ordered sanitized findings
 */
public record LintResult(boolean passed, List<LintDiagnostic> diagnostics) {
  /** Snapshots the diagnostic list defensively. */
  public LintResult {
    diagnostics = List.copyOf(Objects.requireNonNull(diagnostics, "diagnostics"));
  }
}
