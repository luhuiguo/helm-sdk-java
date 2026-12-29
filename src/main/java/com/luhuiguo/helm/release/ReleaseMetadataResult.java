// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import com.luhuiguo.helm.cluster.ClusterVersionInfo;
import java.util.Objects;

/**
 * Result of reading a single Helm release revision's metadata.
 *
 * @param cluster probed cluster version metadata
 * @param release release summary
 */
public record ReleaseMetadataResult(ClusterVersionInfo cluster, ReleaseSummary release) {
  /** Validates non-null fields. */
  public ReleaseMetadataResult {
    Objects.requireNonNull(cluster, "cluster");
    Objects.requireNonNull(release, "release");
  }
}
