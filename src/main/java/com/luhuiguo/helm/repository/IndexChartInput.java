// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.repository;

import com.luhuiguo.helm.ChartSource;
import com.luhuiguo.helm.PackageResult;
import java.util.Objects;
import java.util.Optional;

/**
 * Packaged chart archive entry to include when generating or merging a classic Helm repository
 * {@code index.yaml}.
 *
 * @param chart packaged chart source ({@link ChartSource.Kind#ARCHIVE_PATH} or {@link
 *     ChartSource.Kind#ARCHIVE_BYTES})
 * @param fileName optional portable {@code .tgz} filename for the generated index URL (defaults to
 *     {@code <name>-<version>.tgz})
 */
public record IndexChartInput(ChartSource chart, Optional<String> fileName) {
  /** Validates that the chart source is a packaged archive. */
  public IndexChartInput {
    Objects.requireNonNull(chart, "chart");
    Objects.requireNonNull(fileName, "fileName");
    if (chart.kind() == ChartSource.Kind.DIRECTORY) {
      throw new IllegalArgumentException(
          "IndexChartInput requires a packaged archive ChartSource (ARCHIVE_PATH or ARCHIVE_BYTES)");
    }
  }

  /**
   * Creates an index entry from an in-memory {@link PackageResult}.
   *
   * @param pkg packaged chart
   * @return index chart input
   */
  public static IndexChartInput fromPackage(PackageResult pkg) {
    Objects.requireNonNull(pkg, "pkg");
    return new IndexChartInput(pkg.toChartSource(), Optional.of(pkg.fileName()));
  }

  /**
   * Creates an index entry from an archive chart source with default {@code <name>-<version>.tgz}
   * filename.
   *
   * @param archive archive chart source
   * @return index chart input
   */
  public static IndexChartInput of(ChartSource archive) {
    return new IndexChartInput(archive, Optional.empty());
  }

  /**
   * Creates an index entry with an explicit archive filename.
   *
   * @param archive archive chart source
   * @param fileName portable archive filename
   * @return index chart input
   */
  public static IndexChartInput of(ChartSource archive, String fileName) {
    return new IndexChartInput(archive, Optional.of(Objects.requireNonNull(fileName, "fileName")));
  }
}
