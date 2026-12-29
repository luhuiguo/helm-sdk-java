// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import com.luhuiguo.helm.cluster.ClusterVersionInfo;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Lightweight release metadata returned by official Helm {@code action.GetMetadata} ({@code helm
 * get metadata}), including {@code Chart.yaml} annotations, release storage labels, and chart
 * dependencies without returning raw manifests or values.
 *
 * @param cluster probed cluster version metadata and warnings
 * @param name release name
 * @param namespace release namespace
 * @param revision release revision number
 * @param status release lifecycle status
 * @param chartName chart name
 * @param chartVersion chart version
 * @param appVersion optional chart {@code appVersion}
 * @param deployedAt optional last deployment timestamp
 * @param applyMethod Helm apply method ({@code CLIENT_SIDE} or {@code SERVER_SIDE})
 * @param annotations immutable {@code Chart.yaml} annotations map
 * @param labels immutable release storage labels map
 * @param dependencies immutable chart metadata dependency declarations
 */
public record ReleaseMetadataInfo(
    ClusterVersionInfo cluster,
    String name,
    String namespace,
    int revision,
    ReleaseStatus status,
    String chartName,
    String chartVersion,
    Optional<String> appVersion,
    Optional<Instant> deployedAt,
    ApplyMethod applyMethod,
    Map<String, String> annotations,
    Map<String, String> labels,
    List<ReleaseMetadataDependency> dependencies) {

  /** Validates fields and copies collections defensively. */
  public ReleaseMetadataInfo {
    Objects.requireNonNull(cluster, "cluster");
    Objects.requireNonNull(name, "name");
    Objects.requireNonNull(namespace, "namespace");
    Objects.requireNonNull(status, "status");
    Objects.requireNonNull(chartName, "chartName");
    Objects.requireNonNull(chartVersion, "chartVersion");
    Objects.requireNonNull(appVersion, "appVersion");
    Objects.requireNonNull(deployedAt, "deployedAt");
    Objects.requireNonNull(applyMethod, "applyMethod");
    annotations = Map.copyOf(Objects.requireNonNull(annotations, "annotations"));
    labels = Map.copyOf(Objects.requireNonNull(labels, "labels"));
    dependencies = List.copyOf(Objects.requireNonNull(dependencies, "dependencies"));
  }
}
