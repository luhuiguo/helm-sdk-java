// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import com.luhuiguo.helm.cluster.ClusterVersionInfo;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Stored manifest, notes, or hooks returned for a release revision.
 *
 * @param cluster probed cluster version metadata
 * @param release release summary
 * @param section requested content section
 * @param text manifest or notes text (present for {@link ReleaseContentSection#MANIFEST} and {@link
 *     ReleaseContentSection#NOTES})
 * @param hooks stored hooks (present for {@link ReleaseContentSection#HOOKS})
 */
public record ReleaseContentResult(
    ClusterVersionInfo cluster,
    ReleaseSummary release,
    ReleaseContentSection section,
    Optional<String> text,
    List<ReleaseHook> hooks) {
  /** Validates and copies collections. */
  public ReleaseContentResult {
    Objects.requireNonNull(cluster, "cluster");
    Objects.requireNonNull(release, "release");
    Objects.requireNonNull(section, "section");
    text = text == null ? Optional.empty() : text;
    hooks = hooks == null ? List.of() : List.copyOf(hooks);
  }
}
