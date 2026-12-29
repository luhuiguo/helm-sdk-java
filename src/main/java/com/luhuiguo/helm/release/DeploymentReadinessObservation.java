// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import java.util.Objects;
import java.util.Optional;

/**
 * Live readiness observation for a single Deployment declared in a release manifest.
 *
 * @param apiVersion Kubernetes apiVersion
 * @param kind Kubernetes kind
 * @param namespace namespace
 * @param name Deployment name
 * @param state {@code PRESENT}, {@code MISSING}, {@code FORBIDDEN}, or {@code UNKNOWN}
 * @param reason optional failure reason
 * @param readiness detailed readiness snapshot when {@code state} is {@code PRESENT}
 */
public record DeploymentReadinessObservation(
    String apiVersion,
    String kind,
    String namespace,
    String name,
    String state,
    Optional<String> reason,
    Optional<DeploymentReadiness> readiness) {
  /** Validates fields. */
  public DeploymentReadinessObservation {
    Objects.requireNonNull(apiVersion, "apiVersion");
    Objects.requireNonNull(kind, "kind");
    Objects.requireNonNull(namespace, "namespace");
    Objects.requireNonNull(name, "name");
    Objects.requireNonNull(state, "state");
    reason = reason == null ? Optional.empty() : reason;
    readiness = readiness == null ? Optional.empty() : readiness;
  }
}
