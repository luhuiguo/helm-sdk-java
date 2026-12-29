// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.chart;

import java.util.Objects;
import java.util.Optional;

/**
 * Result of validating coalesced values against a chart's {@code values.schema.json}.
 *
 * @param valid {@code true} if values satisfy the schema (or if the chart defines no schema)
 * @param hasSchema whether the chart contains a {@code values.schema.json}
 * @param detail optional sanitized schema mismatch description when {@code valid} is {@code false}
 */
public record ValidateValuesResult(boolean valid, boolean hasSchema, Optional<String> detail) {
  /** Validates required optional field. */
  public ValidateValuesResult {
    Objects.requireNonNull(detail, "detail");
  }
}
