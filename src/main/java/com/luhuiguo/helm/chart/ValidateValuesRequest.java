// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.chart;

import com.luhuiguo.helm.ChartSource;
import com.luhuiguo.helm.ValuesInput;
import java.util.Objects;

/**
 * Request to validate coalesced values against a chart's {@code values.schema.json}.
 *
 * @param source chart source
 * @param values caller overrides
 */
public record ValidateValuesRequest(ChartSource source, ValuesInput values) {
  /** Validates required inputs. */
  public ValidateValuesRequest {
    Objects.requireNonNull(source, "source");
    values = values == null ? ValuesInput.empty() : values;
  }

  /**
   * Creates a values validation request.
   *
   * @param source chart source
   * @param values caller overrides
   * @return validate values request
   */
  public static ValidateValuesRequest of(ChartSource source, ValuesInput values) {
    return new ValidateValuesRequest(source, values);
  }
}
