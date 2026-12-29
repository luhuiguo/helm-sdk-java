// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.chart;

import com.luhuiguo.helm.ChartFile;
import com.luhuiguo.helm.ChartSource;
import com.luhuiguo.helm.PackageResult;
import java.util.List;
import java.util.Objects;

/**
 * Result of scaffolding a new Helm chart ({@link ChartClient#createChart(CreateChartRequest)}).
 *
 * @param archive packaged, verified {@code .tgz} archive of the created chart
 * @param files sorted UTF-8 text files in the scaffolded chart
 */
public record CreateChartResult(PackageResult archive, List<ChartFile> files) {
  /** Validates required fields and snapshots files defensively. */
  public CreateChartResult {
    Objects.requireNonNull(archive, "archive");
    files = List.copyOf(Objects.requireNonNull(files, "files"));
  }

  /**
   * Converts the packaged scaffold directly into an in-memory {@link ChartSource}.
   *
   * @return in-memory chart source
   */
  public ChartSource toChartSource() {
    return archive.toChartSource();
  }
}
