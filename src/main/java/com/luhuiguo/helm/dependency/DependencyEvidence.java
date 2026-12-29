// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.dependency;

import java.util.Objects;
import java.util.Optional;

/**
 * Cryptographic provenance record of a local artifact consumed during offline dependency assembly.
 *
 * @param name dependency chart name
 * @param version selected dependency version
 * @param repository optional canonical repository URL
 * @param sha256 lower-case SHA-256 of the consumed archive
 */
public record DependencyEvidence(
    String name, String version, Optional<String> repository, String sha256) {

  /** Validates required fields. */
  public DependencyEvidence {
    Objects.requireNonNull(name, "name");
    Objects.requireNonNull(version, "version");
    Objects.requireNonNull(repository, "repository");
    Objects.requireNonNull(sha256, "sha256");
  }
}
