// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import java.util.Objects;
import java.util.Optional;

/**
 * Live cluster presence observation for a single resource declared in a release manifest.
 *
 * @param apiVersion Kubernetes apiVersion
 * @param kind Kubernetes resource kind
 * @param namespace resource namespace
 * @param name resource name
 * @param state observation state ({@code PRESENT}, {@code MISSING}, {@code FORBIDDEN}, {@code
 *     UNKNOWN})
 * @param uid optional live object UID when present
 * @param reason optional failure reason code
 */
public record ResourceObservation(
    String apiVersion,
    String kind,
    String namespace,
    String name,
    String state,
    Optional<String> uid,
    Optional<String> reason) {
  /** Validates required fields. */
  public ResourceObservation {
    Objects.requireNonNull(apiVersion, "apiVersion");
    Objects.requireNonNull(kind, "kind");
    Objects.requireNonNull(namespace, "namespace");
    Objects.requireNonNull(name, "name");
    Objects.requireNonNull(state, "state");
    uid = uid == null ? Optional.empty() : uid;
    reason = reason == null ? Optional.empty() : reason;
  }
}
