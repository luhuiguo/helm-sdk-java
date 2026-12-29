// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.cluster;

/**
 * Upstream Helm 4.3.x Kubernetes version compatibility classification relative to its tested
 * Kubernetes 1.34–1.37 support window.
 *
 * <p>This classification is non-blocking diagnostic metadata by default: operations against older
 * or newer clusters proceed with a {@link ClusterVersionInfo#compatibilityWarning()} unless a
 * caller explicitly opts into hard gating via {@code
 * GuardrailPolicy.builder().requireSupportedKubeVersion(true)}.
 */
public enum ClusterCompatibility {
  /** Reported cluster version falls within Helm 4.3.x's tested 1.34–1.37 support window. */
  WITHIN_SUPPORTED_RANGE,
  /**
   * Reported cluster version is outside Helm 4.3.x's tested 1.34–1.37 window (warn-only by
   * default).
   */
  OUTSIDE_SUPPORTED_RANGE,
  /** Cluster version could not be determined or parsed (warn-only by default). */
  UNKNOWN
}
