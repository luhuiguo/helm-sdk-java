// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import com.luhuiguo.helm.cluster.ClusterVersionInfo;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Receipt returned after executing a plan-pinned Server-Side Apply upgrade.
 *
 * @param cluster probed cluster version metadata
 * @param previousRelease prior release summary
 * @param release resulting release summary
 * @param planSha256 verified generation-pinned plan digest
 * @param manifestSha256 SHA-256 hex digest of the applied manifest
 * @param chartSha256 optional archive SHA-256
 * @param fieldManager SSA field manager identity
 * @param resources sorted identities of applied resources
 * @param notes optional rendered {@code NOTES.txt} text for the upgraded release
 */
public record ServerSideUpgradeResult(
    ClusterVersionInfo cluster,
    ReleaseSummary previousRelease,
    ReleaseSummary release,
    String planSha256,
    String manifestSha256,
    Optional<String> chartSha256,
    String fieldManager,
    List<AppliedResourceIdentity> resources,
    Optional<String> notes) {

  /**
   * Source-compatible constructor matching {@code 0.1.0} with empty notes.
   *
   * @param cluster probed cluster version metadata
   * @param previousRelease prior release summary
   * @param release resulting release summary
   * @param planSha256 verified generation-pinned plan digest
   * @param manifestSha256 SHA-256 hex digest of the applied manifest
   * @param chartSha256 optional archive SHA-256
   * @param fieldManager SSA field manager identity
   * @param resources sorted identities of applied resources
   */
  public ServerSideUpgradeResult(
      ClusterVersionInfo cluster,
      ReleaseSummary previousRelease,
      ReleaseSummary release,
      String planSha256,
      String manifestSha256,
      Optional<String> chartSha256,
      String fieldManager,
      List<AppliedResourceIdentity> resources) {
    this(
        cluster,
        previousRelease,
        release,
        planSha256,
        manifestSha256,
        chartSha256,
        fieldManager,
        resources,
        Optional.empty());
  }

  /** Validates fields and copies resources. */
  public ServerSideUpgradeResult {
    Objects.requireNonNull(cluster, "cluster");
    Objects.requireNonNull(previousRelease, "previousRelease");
    Objects.requireNonNull(release, "release");
    Objects.requireNonNull(planSha256, "planSha256");
    Objects.requireNonNull(manifestSha256, "manifestSha256");
    chartSha256 = chartSha256 == null ? Optional.empty() : chartSha256;
    Objects.requireNonNull(fieldManager, "fieldManager");
    resources = List.copyOf(Objects.requireNonNull(resources, "resources"));
    notes = notes == null ? Optional.empty() : notes;
  }

  @Override
  public String toString() {
    return "ServerSideUpgradeResult[cluster="
        + cluster
        + ", previousRelease="
        + previousRelease
        + ", release="
        + release
        + ", planSha256="
        + planSha256
        + ", manifestSha256="
        + manifestSha256
        + ", chartSha256="
        + chartSha256
        + ", fieldManager="
        + fieldManager
        + ", resources="
        + resources.size()
        + ", hasNotes="
        + notes.isPresent()
        + "]";
  }
}
