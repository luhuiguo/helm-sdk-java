// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * Single planned resource change reported by a release preview or SSA dry-run.
 *
 * @param apiVersion Kubernetes apiVersion
 * @param kind Kubernetes kind
 * @param namespace resource namespace
 * @param name resource name
 * @param action planned action ({@code CREATE}, {@code UPDATE}, {@code DELETE}, {@code NO_CHANGE})
 * @param uid optional live resource UID
 * @param generation optional live {@code metadata.generation} (used for stable SSA plan pinning)
 * @param changeCount field-level change count relative to the stable projection
 */
public record PreviewResource(
    String apiVersion,
    String kind,
    String namespace,
    String name,
    PreviewAction action,
    Optional<String> uid,
    OptionalLong generation,
    int changeCount) {
  /** Validates required fields. */
  public PreviewResource {
    Objects.requireNonNull(apiVersion, "apiVersion");
    Objects.requireNonNull(kind, "kind");
    Objects.requireNonNull(namespace, "namespace");
    Objects.requireNonNull(name, "name");
    Objects.requireNonNull(action, "action");
    uid = uid == null ? Optional.empty() : uid;
    generation = generation == null ? OptionalLong.empty() : generation;
  }
}
