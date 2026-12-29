// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import com.luhuiguo.helm.cluster.ClusterVersionInfo;
import java.util.List;
import java.util.Objects;

/**
 * Paginated list of Helm release summaries returned by {@code list} or {@code history}.
 *
 * @param cluster probed cluster version metadata
 * @param releases immutable page of release summaries
 * @param total total matching releases prior to pagination
 */
public record ReleasePage(ClusterVersionInfo cluster, List<ReleaseSummary> releases, int total) {
  /** Validates and copies releases. */
  public ReleasePage {
    Objects.requireNonNull(cluster, "cluster");
    releases = List.copyOf(Objects.requireNonNull(releases, "releases"));
  }
}
