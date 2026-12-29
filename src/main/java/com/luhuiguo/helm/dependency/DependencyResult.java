// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.dependency;

import com.luhuiguo.helm.ChartSource;
import com.luhuiguo.helm.PackageResult;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Result of offline Helm dependency build or update.
 *
 * @param chartArchive verified dependency-complete chart archive
 * @param lockYaml serialized {@code Chart.lock} YAML when dependencies exist
 * @param lockSha256 SHA-256 of {@code lockYaml} when present
 * @param sources ordered digest evidence of consumed artifacts
 */
public record DependencyResult(
    PackageResult chartArchive,
    Optional<String> lockYaml,
    Optional<String> lockSha256,
    List<DependencyEvidence> sources) {

  /** Validates fields and snapshots evidence defensively. */
  public DependencyResult {
    Objects.requireNonNull(chartArchive, "chartArchive");
    Objects.requireNonNull(lockYaml, "lockYaml");
    Objects.requireNonNull(lockSha256, "lockSha256");
    sources = List.copyOf(Objects.requireNonNull(sources, "sources"));
  }

  /**
   * Converts the assembled archive directly to an in-memory {@link ChartSource}.
   *
   * @return in-memory chart source
   */
  public ChartSource toChartSource() {
    return chartArchive.toChartSource();
  }
}
