// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import java.util.Objects;
import java.util.Optional;

/**
 * Chart dependency entry reported by {@link ReleaseClient#getMetadata(GetReleaseRequest)}.
 *
 * @param name dependency chart name
 * @param version dependency version constraint or pinned version
 * @param repository optional dependency repository URL
 */
public record ReleaseMetadataDependency(String name, String version, Optional<String> repository) {
  /** Validates required fields. */
  public ReleaseMetadataDependency {
    Objects.requireNonNull(name, "name");
    Objects.requireNonNull(version, "version");
    Objects.requireNonNull(repository, "repository");
  }
}
