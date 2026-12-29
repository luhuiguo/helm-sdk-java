// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import com.luhuiguo.helm.cluster.ClusterVersionInfo;
import java.util.Objects;
import java.util.Optional;

/**
 * Receipt returned after uninstalling a Helm release.
 *
 * @param cluster probed cluster version metadata
 * @param release uninstalled release summary (empty when {@code ignoreNotFound} matched no release)
 * @param keepHistory whether release history was kept
 * @param info optional informational message returned by Helm
 */
public record UninstallResult(
    ClusterVersionInfo cluster,
    Optional<ReleaseSummary> release,
    boolean keepHistory,
    Optional<String> info) {
  /** Validates fields. */
  public UninstallResult {
    Objects.requireNonNull(cluster, "cluster");
    release = release == null ? Optional.empty() : release;
    info = info == null ? Optional.empty() : info;
  }
}
