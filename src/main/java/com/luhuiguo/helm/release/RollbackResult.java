// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import com.luhuiguo.helm.cluster.ClusterVersionInfo;
import java.util.List;
import java.util.Objects;

/**
 * Receipt returned after rolling back a Helm release.
 *
 * @param cluster probed cluster version metadata
 * @param targetRevision resolved historical target revision
 * @param previousRelease prior release summary before rollback
 * @param release resulting release summary
 * @param manifestSha256 SHA-256 hex digest of the rolled-back manifest
 * @param resources sorted identities of live resources
 */
public record RollbackResult(
    ClusterVersionInfo cluster,
    int targetRevision,
    ReleaseSummary previousRelease,
    ReleaseSummary release,
    String manifestSha256,
    List<AppliedResourceIdentity> resources) {
  /** Validates and copies resources. */
  public RollbackResult {
    Objects.requireNonNull(cluster, "cluster");
    Objects.requireNonNull(previousRelease, "previousRelease");
    Objects.requireNonNull(release, "release");
    Objects.requireNonNull(manifestSha256, "manifestSha256");
    resources = List.copyOf(Objects.requireNonNull(resources, "resources"));
  }
}
