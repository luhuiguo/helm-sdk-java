// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.cluster;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Reported Kubernetes server version, upstream Helm compatibility classification, and non-blocking
 * warnings captured during the cluster operation.
 *
 * <p>Operations against Kubernetes clusters outside Helm 4.3.x's tested compatibility window
 * (Kubernetes 1.34–1.37) succeed by default and populate {@link #compatibilityWarning()} for caller
 * logging or operator notification. Hard rejection only occurs when a caller explicitly enables
 * {@code GuardrailPolicy.builder().requireSupportedKubeVersion(true)} or when a chart itself
 * declares an incompatible {@code Chart.yaml} {@code kubeVersion} constraint.
 *
 * @param compatibility compatibility diagnostic relative to Helm 4.3.x's tested 1.34–1.37 window
 * @param serverVersion raw {@code gitVersion} string when reported (e.g., {@code v1.35.0-eks-123})
 * @param major major Kubernetes version string when reported
 * @param minor minor Kubernetes version string when reported
 * @param compatibilityWarning human-readable non-blocking warning when {@code compatibility} is not
 *     {@link ClusterCompatibility#WITHIN_SUPPORTED_RANGE}
 * @param serverWarnings deduplicated, bounded Kubernetes API server {@code Warning} HTTP header
 *     messages captured during the operation (e.g., deprecated API or PodSecurity notices)
 */
public record ClusterVersionInfo(
    ClusterCompatibility compatibility,
    Optional<String> serverVersion,
    Optional<String> major,
    Optional<String> minor,
    Optional<String> compatibilityWarning,
    List<String> serverWarnings) {

  /** Validates required fields and snapshots server warnings defensively. */
  public ClusterVersionInfo {
    Objects.requireNonNull(compatibility, "compatibility");
    Objects.requireNonNull(serverVersion, "serverVersion");
    Objects.requireNonNull(major, "major");
    Objects.requireNonNull(minor, "minor");
    Objects.requireNonNull(compatibilityWarning, "compatibilityWarning");
    serverWarnings = List.copyOf(Objects.requireNonNull(serverWarnings, "serverWarnings"));
  }

  /**
   * Returns {@code true} when the cluster server version falls within Helm 4.3.x's official tested
   * compatibility window (Kubernetes 1.34–1.37).
   *
   * @return {@code true} if within the tested compatibility range
   */
  public boolean isWithinSupportedRange() {
    return compatibility == ClusterCompatibility.WITHIN_SUPPORTED_RANGE;
  }

  /**
   * Returns all non-blocking warnings reported for this cluster call, starting with {@link
   * #compatibilityWarning()} (when present) followed by any {@link #serverWarnings()}.
   *
   * @return immutable list of warning messages (empty when no warnings were reported)
   */
  public List<String> allWarnings() {
    if (compatibilityWarning.isEmpty()) {
      return serverWarnings;
    }
    if (serverWarnings.isEmpty()) {
      return List.of(compatibilityWarning.get());
    }
    List<String> combined = new ArrayList<>(1 + serverWarnings.size());
    combined.add(compatibilityWarning.get());
    combined.addAll(serverWarnings);
    return List.copyOf(combined);
  }
}
