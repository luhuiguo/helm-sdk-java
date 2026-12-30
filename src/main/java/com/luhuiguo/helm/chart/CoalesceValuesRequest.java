// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.chart;

import com.luhuiguo.helm.ChartSource;
import com.luhuiguo.helm.ValuesInput;
import java.util.Objects;

/**
 * Request to coalesce chart defaults with explicit overrides using official Helm rules.
 *
 * @param source chart source
 * @param values caller overrides
 */
public record CoalesceValuesRequest(ChartSource source, ValuesInput values) {
  /** Validates required inputs. */
  public CoalesceValuesRequest {
    Objects.requireNonNull(source, "source");
    values = values == null ? ValuesInput.empty() : values;
  }

  /**
   * Creates a coalesce values request.
   *
   * @param source chart source
   * @param values caller overrides
   * @return coalesce values request
   */
  public static CoalesceValuesRequest of(ChartSource source, ValuesInput values) {
    return new CoalesceValuesRequest(source, values);
  }
}
