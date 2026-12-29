// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

/**
 * Kubernetes resource readiness status computed via Helm v4's {@code kstatus} engine across all
 * workload and manifest resource kinds.
 */
public enum ResourceReadinessStatus {
  /** Resource has reconciled and is ready/current. */
  CURRENT,
  /** Resource is actively reconciling or awaiting rollout/status updates. */
  IN_PROGRESS,
  /** Resource failed reconciliation or reported a terminal error condition. */
  FAILED,
  /** Resource is being deleted/terminated. */
  TERMINATING,
  /** Resource does not exist in the cluster. */
  NOT_FOUND,
  /** Readiness could not be determined. */
  UNKNOWN;

  /**
   * Parses a wire status string defensively.
   *
   * @param raw wire status
   * @return parsed enum or {@link #UNKNOWN}
   */
  public static ResourceReadinessStatus fromWire(String raw) {
    if (raw == null || raw.isBlank()) {
      return UNKNOWN;
    }
    try {
      return valueOf(raw.trim().toUpperCase(java.util.Locale.ROOT));
    } catch (IllegalArgumentException ex) {
      return UNKNOWN;
    }
  }
}
