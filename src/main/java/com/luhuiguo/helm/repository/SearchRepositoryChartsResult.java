// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.repository;

import java.util.List;
import java.util.Objects;

/**
 * Search result page from a classic chart repository.
 *
 * @param indexSha256 SHA-256 of the fetched {@code index.yaml}
 * @param total total matched entries before pagination
 * @param entries bounded page of chart entries
 */
public record SearchRepositoryChartsResult(
    String indexSha256, int total, List<RepositoryChartEntry> entries) {

  /** Validates fields and snapshots entries defensively. */
  public SearchRepositoryChartsResult {
    Objects.requireNonNull(indexSha256, "indexSha256");
    entries = List.copyOf(Objects.requireNonNull(entries, "entries"));
  }
}
