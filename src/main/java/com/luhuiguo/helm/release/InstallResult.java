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
 * @param notes optional rendered {@code NOTES.txt} text for the installed release
 */
public record InstallResult(
    ClusterVersionInfo cluster,
    ReleaseSummary release,
    Optional<String> chartSha256,
    String manifestSha256,
    List<AppliedResourceIdentity> resources,
    Optional<String> notes) {

  /**
   * Source-compatible constructor matching {@code 0.1.0} with empty notes.
   *
   * @param cluster probed cluster version metadata
   * @param release resulting release summary
   * @param chartSha256 optional archive SHA-256 digest
   * @param manifestSha256 SHA-256 hex digest of the stored manifest
   * @param resources sorted identities of applied resources
   */
  public InstallResult(
      ClusterVersionInfo cluster,
      ReleaseSummary release,
      Optional<String> chartSha256,
      String manifestSha256,
      List<AppliedResourceIdentity> resources) {
    this(cluster, release, chartSha256, manifestSha256, resources, Optional.empty());
  }

  /** Validates and copies resources. */
  public InstallResult {
    Objects.requireNonNull(cluster, "cluster");
    Objects.requireNonNull(release, "release");
    chartSha256 = chartSha256 == null ? Optional.empty() : chartSha256;
    Objects.requireNonNull(manifestSha256, "manifestSha256");
    resources = List.copyOf(Objects.requireNonNull(resources, "resources"));
    notes = notes == null ? Optional.empty() : notes;
  }

  @Override
  public String toString() {
    return "InstallResult[cluster="
        + cluster
        + ", release="
        + release
        + ", chartSha256="
        + chartSha256
        + ", manifestSha256="
        + manifestSha256
        + ", resources="
        + resources.size()
        + ", hasNotes="
        + notes.isPresent()
        + "]";
  }
}
