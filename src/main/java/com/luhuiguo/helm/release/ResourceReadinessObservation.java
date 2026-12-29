// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * Live readiness observation computed via Helm v4's {@code kstatus} engine for any Kubernetes
 * resource declared in a release manifest ({@code Deployment}, {@code StatefulSet}, {@code
 * DaemonSet}, {@code Job}, {@code Pod}, {@code Service}, {@code PVC}, {@code Ingress}, {@code
 * ConfigMap}, custom resources, etc.).
 *
 * @param apiVersion Kubernetes {@code apiVersion}
 * @param kind Kubernetes {@code kind}
 * @param namespace target namespace
 * @param name resource name
 * @param state observation presence state ({@code PRESENT}, {@code MISSING}, {@code FORBIDDEN}, or
 *     {@code UNKNOWN})
 * @param status computed {@code kstatus} readiness status
 * @param ready {@code true} when {@code state} is {@code PRESENT} and {@code status} is {@link
 *     ResourceReadinessStatus#CURRENT}
 * @param message optional human-readable {@code kstatus} diagnostic message
 * @param uid optional live object UID
 * @param resourceVersion optional live {@code metadata.resourceVersion}
 * @param generation optional live {@code metadata.generation}
 * @param observedGeneration optional live {@code status.observedGeneration}
 * @param conditions extracted status conditions
 */
public record ResourceReadinessObservation(
    String apiVersion,
    String kind,
    String namespace,
    String name,
    String state,
    ResourceReadinessStatus status,
    boolean ready,
    Optional<String> message,
    Optional<String> uid,
    Optional<String> resourceVersion,
    OptionalLong generation,
    OptionalLong observedGeneration,
    List<DeploymentCondition> conditions) {

  /** Validates fields and snapshots conditions defensively. */
  public ResourceReadinessObservation {
    Objects.requireNonNull(apiVersion, "apiVersion");
    Objects.requireNonNull(kind, "kind");
    Objects.requireNonNull(namespace, "namespace");
    Objects.requireNonNull(name, "name");
    Objects.requireNonNull(state, "state");
    Objects.requireNonNull(status, "status");
    Objects.requireNonNull(message, "message");
    Objects.requireNonNull(uid, "uid");
    Objects.requireNonNull(resourceVersion, "resourceVersion");
    Objects.requireNonNull(generation, "generation");
    Objects.requireNonNull(observedGeneration, "observedGeneration");
    conditions = List.copyOf(Objects.requireNonNull(conditions, "conditions"));
  }
}
