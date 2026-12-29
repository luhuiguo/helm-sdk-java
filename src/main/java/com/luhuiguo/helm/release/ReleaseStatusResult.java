// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import com.luhuiguo.helm.cluster.ClusterVersionInfo;
import java.util.List;
import java.util.Objects;

/**
 * Release status combined with live cluster resource presence observations.
 *
 * @param cluster probed cluster version metadata
 * @param release release summary
 * @param completion {@code COMPLETE} or {@code PARTIAL}
 * @param observations live observations for manifest resources
 */
public record ReleaseStatusResult(
    ClusterVersionInfo cluster,
    ReleaseSummary release,
    String completion,
    List<ResourceObservation> observations) {
  /** Validates fields and copies observations. */
  public ReleaseStatusResult {
    Objects.requireNonNull(cluster, "cluster");
    Objects.requireNonNull(release, "release");
    Objects.requireNonNull(completion, "completion");
    observations = List.copyOf(Objects.requireNonNull(observations, "observations"));
  }
}
