// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.chart;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Result of coalescing chart defaults with caller overrides. Values are redacted in {@link
 * #toString()}.
 *
 * @param values unmodifiable coalesced values map
 * @param valuesYaml YAML serialization of coalesced values
 */
public record CoalesceValuesResult(Map<String, Object> values, String valuesYaml) {
  /** Snapshots the map defensively. */
  public CoalesceValuesResult {
    Objects.requireNonNull(values, "values");
    Objects.requireNonNull(valuesYaml, "valuesYaml");
    values = Collections.unmodifiableMap(new LinkedHashMap<>(values));
  }

  /**
   * Returns an unmodifiable snapshot of the coalesced values map.
   *
   * @return coalesced values map
   */
  @Override
  public Map<String, Object> values() {
    return values.isEmpty() ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(values));
  }

  @Override
  public String toString() {
    return "CoalesceValuesResult[keys=" + values.size() + ", content=<redacted>]";
  }
}
