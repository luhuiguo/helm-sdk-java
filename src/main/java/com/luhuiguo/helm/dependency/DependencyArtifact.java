// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.dependency;

import com.luhuiguo.helm.ChartSource;
import java.util.Objects;
import java.util.Optional;

/**
 * An approved local or in-memory dependency chart source paired with an optional source repository
 * URL (supports classic HTTP(S), {@code oci://}, and {@code file://} local subchart dependencies).
 *
 * @param chart chart source ({@link ChartSource.Kind#ARCHIVE_PATH} or {@link
 *     ChartSource.Kind#ARCHIVE_BYTES} for remote repos, or {@link ChartSource.Kind#DIRECTORY} for
 *     {@code file://} dependencies)
 * @param repository optional repository URL matching {@code Chart.yaml} dependency {@code
 *     repository}
 */
public record DependencyArtifact(ChartSource chart, Optional<String> repository) {
  /** Validates chart source compatibility with repository URL. */
  public DependencyArtifact {
    Objects.requireNonNull(chart, "chart");
    Objects.requireNonNull(repository, "repository");
    if (chart.kind() == ChartSource.Kind.DIRECTORY
        && (repository.isEmpty() || !repository.get().startsWith("file://"))) {
      throw new IllegalArgumentException(
          "DIRECTORY DependencyArtifact requires a file:// repository URL");
    }
  }

  /**
   * Creates an archive artifact matching any repository URL for its chart name.
   *
   * @param chart archive source
   * @return dependency artifact
   */
  public static DependencyArtifact of(ChartSource chart) {
    return new DependencyArtifact(chart, Optional.empty());
  }

  /**
   * Creates an artifact scoped to a specific repository URL (classic, {@code oci://}, or {@code
   * file://}).
   *
   * @param chart chart source (directory allowed for {@code file://} repositories)
   * @param repository repository URL
   * @return dependency artifact
   */
  public static DependencyArtifact of(ChartSource chart, String repository) {
    return new DependencyArtifact(
        chart, Optional.of(Objects.requireNonNull(repository, "repository")));
  }
}
