// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import com.luhuiguo.helm.cluster.ClusterVersionInfo;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Result of executing Helm release test hooks.
 *
 * @param cluster probed cluster version metadata
 * @param release release summary
 * @param outcome aggregate test outcome ({@code PASSED}, {@code FAILED}, or {@code NO_TESTS})
 * @param hooks per-hook execution outcomes
 * @param logs optional captured Pod logs when {@code captureLogs=true}
 */
public record ReleaseTestResult(
    ClusterVersionInfo cluster,
    ReleaseSummary release,
    ReleaseTestOutcome outcome,
    List<ReleaseTestHookResult> hooks,
    Optional<String> logs) {
  /** Validates fields and copies hooks. */
  public ReleaseTestResult {
    Objects.requireNonNull(cluster, "cluster");
    Objects.requireNonNull(release, "release");
    Objects.requireNonNull(outcome, "outcome");
    hooks = List.copyOf(Objects.requireNonNull(hooks, "hooks"));
    logs = logs == null ? Optional.empty() : logs;
  }
}
