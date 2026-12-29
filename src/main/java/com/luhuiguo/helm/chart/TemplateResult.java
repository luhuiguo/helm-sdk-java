// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.chart;

import com.luhuiguo.helm.ChartFile;
import com.luhuiguo.helm.cluster.ClusterVersionInfo;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Structured result of chart rendering separating regular Kubernetes manifests, hook manifests,
 * rendered {@code NOTES.txt}, optional CRD documents, and optional cluster version/warnings when
 * rendered with a cluster connection. Rendered outputs are redacted in {@link #toString()}.
 *
 * @param manifest combined sorted Kubernetes YAML manifests (may be empty)
 * @param hooks rendered Helm hook manifests
 * @param notes rendered {@code NOTES.txt} content (empty if absent)
 * @param crds optional CRD files when {@code includeCrds} was requested
 * @param cluster optional probed cluster version/warnings when rendered against a live cluster
 */
public record TemplateResult(
    String manifest,
    List<TemplateHook> hooks,
    String notes,
    List<ChartFile> crds,
    Optional<ClusterVersionInfo> cluster) {

  /** Validates fields and snapshots lists defensively. */
  public TemplateResult {
    Objects.requireNonNull(manifest, "manifest");
    hooks = List.copyOf(Objects.requireNonNull(hooks, "hooks"));
    Objects.requireNonNull(notes, "notes");
    crds = List.copyOf(Objects.requireNonNull(crds, "crds"));
    Objects.requireNonNull(cluster, "cluster");
  }

  @Override
  public String toString() {
    return "TemplateResult[manifestBytes="
        + manifest.length()
        + ", hooks="
        + hooks.size()
        + ", hasNotes="
        + !notes.isEmpty()
        + ", crds="
        + crds.size()
        + "]";
  }
}
