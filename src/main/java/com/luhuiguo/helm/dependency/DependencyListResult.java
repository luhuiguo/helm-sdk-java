// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.dependency;

import java.util.List;
import java.util.Objects;

/**
 * Declared and vendored dependency status of a Helm chart.
 *
 * @param chartName chart name
 * @param chartVersion chart version
 * @param hasLock whether {@code Chart.lock} is present
 * @param dependencies ordered status of declared dependencies
 */
public record DependencyListResult(
    String chartName, String chartVersion, boolean hasLock, List<DependencyStatus> dependencies) {

  /** Snapshots dependencies defensively. */
  public DependencyListResult {
    Objects.requireNonNull(chartName, "chartName");
    Objects.requireNonNull(chartVersion, "chartVersion");
    dependencies = List.copyOf(Objects.requireNonNull(dependencies, "dependencies"));
  }
}
