// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.repository;

import java.util.Objects;

/**
 * Generated or merged classic Helm repository {@code index.yaml}.
 *
 * @param indexYaml sorted canonical {@code index.yaml} text
 * @param sha256 lower-case hex SHA-256 of {@code indexYaml} UTF-8 bytes
 * @param chartCount distinct chart names present in the index
 * @param versionCount total chart versions across all charts
 */
public record GenerateRepositoryIndexResult(
    String indexYaml, String sha256, int chartCount, int versionCount) {
  /** Validates required fields. */
  public GenerateRepositoryIndexResult {
    Objects.requireNonNull(indexYaml, "indexYaml");
    Objects.requireNonNull(sha256, "sha256");
  }
}
