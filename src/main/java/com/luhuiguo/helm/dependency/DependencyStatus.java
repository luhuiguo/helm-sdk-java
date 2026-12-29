// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.dependency;

import java.util.Objects;
import java.util.Optional;

/**
 * Status of a single declared chart dependency.
 *
 * @param name dependency chart name
 * @param version declared version constraint
 * @param repository optional declared repository URL
 * @param alias optional dependency alias
 * @param condition optional condition expression
 * @param vendored whether a matching subchart is present under {@code charts/}
 * @param status status string ({@code OK}, {@code MISSING}, {@code WRONG_VERSION})
 */
public record DependencyStatus(
    String name,
    String version,
    Optional<String> repository,
    Optional<String> alias,
    Optional<String> condition,
    boolean vendored,
    String status) {

  /** Validates required fields. */
  public DependencyStatus {
    Objects.requireNonNull(name, "name");
    Objects.requireNonNull(version, "version");
    Objects.requireNonNull(repository, "repository");
    Objects.requireNonNull(alias, "alias");
    Objects.requireNonNull(condition, "condition");
    Objects.requireNonNull(status, "status");
  }
}
