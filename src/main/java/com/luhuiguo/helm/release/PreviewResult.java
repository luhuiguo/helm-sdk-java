// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import com.luhuiguo.helm.cluster.ClusterVersionInfo;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * Read-only preview result for install, upgrade, rollback, uninstall, or Server-Side Apply
 * admission dry-run.
 *
 * @param mode preview mode executed
 * @param namespace target namespace
 * @param releaseName target release name
 * @param previousRevision optional current revision prior to the planned change
 * @param plannedRevision optional next revision number
 * @param previousManifestSha256 optional SHA-256 of the prior stored manifest
 * @param manifestSha256 SHA-256 of the planned manifest
 * @param chartSha256 optional chart archive SHA-256
 * @param planSha256 optional generation-pinned SSA plan digest (present on {@code
 *     previewServerSideUpgrade})
 * @param cluster optional probed cluster version (absent for {@link PreviewMode#OFFLINE_RENDER})
 * @param resources planned per-resource changes
 */
public record PreviewResult(
    PreviewMode mode,
    String namespace,
    String releaseName,
    OptionalInt previousRevision,
    OptionalInt plannedRevision,
    Optional<String> previousManifestSha256,
    String manifestSha256,
    Optional<String> chartSha256,
    Optional<String> planSha256,
    Optional<ClusterVersionInfo> cluster,
    List<PreviewResource> resources) {
  /** Validates and copies resources. */
  public PreviewResult {
    Objects.requireNonNull(mode, "mode");
    Objects.requireNonNull(namespace, "namespace");
    Objects.requireNonNull(releaseName, "releaseName");
    previousRevision = previousRevision == null ? OptionalInt.empty() : previousRevision;
    plannedRevision = plannedRevision == null ? OptionalInt.empty() : plannedRevision;
    previousManifestSha256 =
        previousManifestSha256 == null ? Optional.empty() : previousManifestSha256;
    Objects.requireNonNull(manifestSha256, "manifestSha256");
    chartSha256 = chartSha256 == null ? Optional.empty() : chartSha256;
    planSha256 = planSha256 == null ? Optional.empty() : planSha256;
    cluster = cluster == null ? Optional.empty() : cluster;
    resources = List.copyOf(Objects.requireNonNull(resources, "resources"));
  }
}
