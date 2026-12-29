// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import com.luhuiguo.helm.cluster.ClusterVersionInfo;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Stored supplied or computed values returned for a release revision. Sensitive values are redacted
 * in {@link #toString()}.
 *
 * @param cluster probed cluster version metadata
 * @param release target release reference
 * @param revision resolved release revision
 * @param mode supplied or computed mode
 * @param values immutable values tree
 * @param valuesJson serialized JSON text of {@code values}
 */
public record ReleaseValuesResult(
    ClusterVersionInfo cluster,
    ReleaseRef release,
    int revision,
    ReleaseValuesMode mode,
    Map<String, Object> values,
    String valuesJson) {
  /** Validates and defensively wraps the values map. */
  public ReleaseValuesResult {
    Objects.requireNonNull(cluster, "cluster");
    Objects.requireNonNull(release, "release");
    Objects.requireNonNull(mode, "mode");
    Objects.requireNonNull(valuesJson, "valuesJson");
    values =
        values == null || values.isEmpty()
            ? Map.of()
            : Collections.unmodifiableMap(new LinkedHashMap<>(values));
  }

  /**
   * Returns an unmodifiable snapshot of the stored release values map.
   *
   * @return release values map
   */
  @Override
  public Map<String, Object> values() {
    return values.isEmpty() ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(values));
  }

  @Override
  public String toString() {
    return "ReleaseValuesResult[release="
        + release
        + ", revision="
        + revision
        + ", mode="
        + mode
        + ", values=<redacted>]";
  }
}
