// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Summary metadata for a single Helm release revision.
 *
 * @param name release name
 * @param namespace release namespace
 * @param revision revision number
 * @param status release lifecycle status
 * @param chartName chart name
 * @param chartVersion chart version
 * @param appVersion optional chart appVersion
 * @param description optional release description
 * @param applyMethod apply strategy recorded on the revision
 * @param firstDeployed optional first deployed UTC instant
 * @param lastDeployed optional last deployed UTC instant
 * @param deleted optional deletion UTC instant
 * @param labels immutable release labels
 */
public record ReleaseSummary(
    String name,
    String namespace,
    int revision,
    ReleaseStatus status,
    String chartName,
    String chartVersion,
    Optional<String> appVersion,
    Optional<String> description,
    ApplyMethod applyMethod,
    Optional<Instant> firstDeployed,
    Optional<Instant> lastDeployed,
    Optional<Instant> deleted,
    Map<String, String> labels) {
  /** Validates and defensively copies mutable collections. */
  public ReleaseSummary {
    Objects.requireNonNull(name, "name");
    Objects.requireNonNull(namespace, "namespace");
    Objects.requireNonNull(status, "status");
    Objects.requireNonNull(chartName, "chartName");
    Objects.requireNonNull(chartVersion, "chartVersion");
    appVersion = appVersion == null ? Optional.empty() : appVersion;
    description = description == null ? Optional.empty() : description;
    Objects.requireNonNull(applyMethod, "applyMethod");
    firstDeployed = firstDeployed == null ? Optional.empty() : firstDeployed;
    lastDeployed = lastDeployed == null ? Optional.empty() : lastDeployed;
    deleted = deleted == null ? Optional.empty() : deleted;
    labels = labels == null ? Map.of() : Map.copyOf(labels);
  }
}
