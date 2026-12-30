// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.chart;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Declared chart dependency entry from {@code Chart.yaml}.
 *
 * @param name dependency chart name
 * @param version optional version constraint
 * @param repository optional repository URL or {@code oci://}/{@code file://} source
 * @param alias optional subchart alias
 * @param condition optional values condition path
 * @param tags immutable list of dependency tags
 * @param enabled optional explicit enabled flag from {@code Chart.yaml}
 */
public record ChartDependency(
    String name,
    Optional<String> version,
    Optional<String> repository,
    Optional<String> alias,
    Optional<String> condition,
    List<String> tags,
    Optional<Boolean> enabled) {

  /** Validates fields and copies tags defensively. */
  public ChartDependency {
    Objects.requireNonNull(name, "name");
    version = version == null ? Optional.empty() : version;
    repository = repository == null ? Optional.empty() : repository;
    alias = alias == null ? Optional.empty() : alias;
    condition = condition == null ? Optional.empty() : condition;
    tags = tags == null ? List.of() : List.copyOf(tags);
    enabled = enabled == null ? Optional.empty() : enabled;
  }
}
