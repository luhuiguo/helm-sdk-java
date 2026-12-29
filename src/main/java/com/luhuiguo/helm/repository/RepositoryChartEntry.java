// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.repository;

import java.util.Objects;
import java.util.Optional;

/**
 * Projected chart entry from a classic Helm repository {@code index.yaml}.
 *
 * @param name chart name
 * @param version chart version
 * @param appVersion optional application version
 * @param description optional chart description
 * @param digest optional lower-case SHA-256 digest declared in index
 * @param deprecated whether marked deprecated in index
 * @param urlCount number of declared download URLs
 */
public record RepositoryChartEntry(
    String name,
    String version,
    Optional<String> appVersion,
    Optional<String> description,
    Optional<String> digest,
    boolean deprecated,
    int urlCount) {

  /** Validates required fields. */
  public RepositoryChartEntry {
    Objects.requireNonNull(name, "name");
    Objects.requireNonNull(version, "version");
    Objects.requireNonNull(appVersion, "appVersion");
    Objects.requireNonNull(description, "description");
    Objects.requireNonNull(digest, "digest");
  }
}
