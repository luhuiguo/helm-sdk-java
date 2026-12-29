// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import com.luhuiguo.helm.cluster.ClusterVersionInfo;
import java.util.List;
import java.util.Objects;

/**
 * Aggregated full-workload readiness assessment for a Helm release revision combining Helm v4's
 * {@code kstatus} evaluation across all manifest resources with detailed {@code apps/v1/Deployment}
 * projections.
 *
 * @param cluster probed cluster version metadata and warnings
 * @param release release summary
 * @param completion {@code COMPLETE} or {@code PARTIAL}
 * @param allReady {@code true} when observation is {@code COMPLETE} and every manifest resource
 *     reports {@link ResourceReadinessStatus#CURRENT}
 * @param otherKindCount count of non-Deployment resources in the manifest
 * @param deployments immutable Deployment-specific readiness observations
 * @param resources immutable full-workload {@code kstatus} readiness observations for every
 *     manifest resource
 */
public record ReleaseReadinessResult(
    ClusterVersionInfo cluster,
    ReleaseSummary release,
    String completion,
    boolean allReady,
    int otherKindCount,
    List<DeploymentReadinessObservation> deployments,
    List<ResourceReadinessObservation> resources) {
  /** Validates and defensively copies observation lists. */
  public ReleaseReadinessResult {
    Objects.requireNonNull(cluster, "cluster");
    Objects.requireNonNull(release, "release");
    Objects.requireNonNull(completion, "completion");
    deployments = List.copyOf(Objects.requireNonNull(deployments, "deployments"));
    resources = List.copyOf(Objects.requireNonNull(resources, "resources"));
  }
}
