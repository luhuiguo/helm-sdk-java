// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import java.util.List;
import java.util.Objects;

/**
 * Detailed readiness status for a live Kubernetes {@code apps/v1} Deployment.
 *
 * @param uid live object UID
 * @param resourceVersion live resourceVersion
 * @param generation live metadata.generation
 * @param observedGeneration controller status.observedGeneration
 * @param desiredReplicas desired replica count (defaults to 1 if {@code spec.replicas} is omitted)
 * @param replicas current status.replicas
 * @param updatedReplicas current status.updatedReplicas
 * @param readyReplicas current status.readyReplicas
 * @param availableReplicas current status.availableReplicas
 * @param unavailableReplicas current status.unavailableReplicas
 * @param assessment readiness classification ({@code AVAILABLE}, {@code NOT_AVAILABLE}, {@code
 *     STALE_GENERATION}, {@code SCALED_TO_ZERO}, {@code TERMINATING}, {@code PENDING_STATUS})
 * @param conditions immutable Deployment conditions
 */
public record DeploymentReadiness(
    String uid,
    String resourceVersion,
    long generation,
    long observedGeneration,
    int desiredReplicas,
    int replicas,
    int updatedReplicas,
    int readyReplicas,
    int availableReplicas,
    int unavailableReplicas,
    String assessment,
    List<DeploymentCondition> conditions) {
  /** Validates required fields and copies conditions. */
  public DeploymentReadiness {
    Objects.requireNonNull(uid, "uid");
    Objects.requireNonNull(resourceVersion, "resourceVersion");
    Objects.requireNonNull(assessment, "assessment");
    conditions = List.copyOf(Objects.requireNonNull(conditions, "conditions"));
  }
}
