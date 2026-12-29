// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.repository;

import java.util.Objects;

/**
 * Resolved chart metadata from a classic repository.
 *
 * @param indexSha256 SHA-256 of the fetched {@code index.yaml}
 * @param entry resolved chart entry
 */
public record ResolveRepositoryChartResult(String indexSha256, RepositoryChartEntry entry) {
  /** Validates required fields. */
  public ResolveRepositoryChartResult {
    Objects.requireNonNull(indexSha256, "indexSha256");
    Objects.requireNonNull(entry, "entry");
  }
}
