// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import com.luhuiguo.helm.cluster.ClusterVersionInfo;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Receipt returned after installing a Helm release.
 *
 * @param cluster probed cluster version metadata
 * @param release resulting release summary
 * @param chartSha256 optional archive SHA-256 digest
 * @param manifestSha256 SHA-256 hex digest of the stored manifest
 * @param resources sorted identities of applied resources
 */
public record InstallResult(
    ClusterVersionInfo cluster,
    ReleaseSummary release,
    Optional<String> chartSha256,
    String manifestSha256,
    List<AppliedResourceIdentity> resources) {
  /** Validates and copies resources. */
  public InstallResult {
    Objects.requireNonNull(cluster, "cluster");
    Objects.requireNonNull(release, "release");
    chartSha256 = chartSha256 == null ? Optional.empty() : chartSha256;
    Objects.requireNonNull(manifestSha256, "manifestSha256");
    resources = List.copyOf(Objects.requireNonNull(resources, "resources"));
  }
}
