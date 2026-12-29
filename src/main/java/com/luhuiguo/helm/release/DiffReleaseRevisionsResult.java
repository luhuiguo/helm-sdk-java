// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import com.luhuiguo.helm.cluster.ClusterVersionInfo;
import java.util.List;
import java.util.Objects;

/**
 * Structured comparison between two historical revisions of a Helm release.
 *
 * @param cluster probed cluster version metadata and warnings
 * @param fromRelease base revision summary
 * @param toRelease target revision summary
 * @param fromManifestSha256 SHA-256 of the base revision's stored manifest
 * @param toManifestSha256 SHA-256 of the target revision's stored manifest
 * @param chartChanged whether chart name, chart version, or {@code appVersion} changed
 * @param valuesChanged whether user-supplied release values changed between revisions
 * @param resources ordered per-resource diff entries
 */
public record DiffReleaseRevisionsResult(
    ClusterVersionInfo cluster,
    ReleaseSummary fromRelease,
    ReleaseSummary toRelease,
    String fromManifestSha256,
    String toManifestSha256,
    boolean chartChanged,
    boolean valuesChanged,
    List<ResourceDiffEntry> resources) {

  /** Validates fields and snapshots resources defensively. */
  public DiffReleaseRevisionsResult {
    Objects.requireNonNull(cluster, "cluster");
    Objects.requireNonNull(fromRelease, "fromRelease");
    Objects.requireNonNull(toRelease, "toRelease");
    Objects.requireNonNull(fromManifestSha256, "fromManifestSha256");
    Objects.requireNonNull(toManifestSha256, "toManifestSha256");
    resources = List.copyOf(Objects.requireNonNull(resources, "resources"));
  }
}
