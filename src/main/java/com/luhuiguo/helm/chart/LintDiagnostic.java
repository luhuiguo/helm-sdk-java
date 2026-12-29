// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.chart;

import java.util.Objects;

/**
 * An actionable, scratch-path-sanitized Helm lint diagnostic finding.
 *
 * @param severity finding severity
 * @param path chart-relative path (or {@code "."} for chart-level structure findings)
 * @param code rule-family category code ({@code CHART_METADATA}, {@code VALUES}, {@code TEMPLATES},
 *     {@code CRDS}, {@code CHART_STRUCTURE})
 * @param message sanitized actionable Helm lint explanation
 */
public record LintDiagnostic(LintSeverity severity, String path, String code, String message) {
  /** Validates non-null fields. */
  public LintDiagnostic {
    Objects.requireNonNull(severity, "severity");
    Objects.requireNonNull(path, "path");
    Objects.requireNonNull(code, "code");
    Objects.requireNonNull(message, "message");
  }
}
