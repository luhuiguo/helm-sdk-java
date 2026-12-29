// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.chart;

import java.util.Objects;
import java.util.Optional;

/**
 * Selector matching rendered Kubernetes resources for a {@link ManifestPatchRule}. Empty fields
 * match any value.
 *
 * @param apiVersion optional exact {@code apiVersion} filter (e.g., {@code apps/v1})
 * @param kind optional exact {@code kind} filter (e.g., {@code Deployment})
 * @param namespace optional exact {@code metadata.namespace} filter
 * @param name optional exact {@code metadata.name} filter
 */
public record ManifestPatchTarget(
    Optional<String> apiVersion,
    Optional<String> kind,
    Optional<String> namespace,
    Optional<String> name) {

  /** Validates optional fields. */
  public ManifestPatchTarget {
    Objects.requireNonNull(apiVersion, "apiVersion");
    Objects.requireNonNull(kind, "kind");
    Objects.requireNonNull(namespace, "namespace");
    Objects.requireNonNull(name, "name");
  }

  /**
   * Returns a selector matching all rendered resources.
   *
   * @return match-all target
   */
  public static ManifestPatchTarget all() {
    return new ManifestPatchTarget(
        Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
  }

  /**
   * Returns a selector matching resources of the given Kubernetes {@code kind}.
   *
   * @param kind Kubernetes kind (e.g., {@code Deployment})
   * @return kind-filtered target
   */
  public static ManifestPatchTarget ofKind(String kind) {
    return new ManifestPatchTarget(
        Optional.empty(),
        Optional.of(Objects.requireNonNull(kind, "kind")),
        Optional.empty(),
        Optional.empty());
  }

  /**
   * Returns a selector matching a specific Kubernetes {@code kind} and {@code metadata.name}.
   *
   * @param kind Kubernetes kind
   * @param name resource name
   * @return kind+name target
   */
  public static ManifestPatchTarget ofKindAndName(String kind, String name) {
    return new ManifestPatchTarget(
        Optional.empty(),
        Optional.of(Objects.requireNonNull(kind, "kind")),
        Optional.empty(),
        Optional.of(Objects.requireNonNull(name, "name")));
  }
}
