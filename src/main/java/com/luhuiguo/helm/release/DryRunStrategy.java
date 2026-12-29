// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

/** Helm dry-run execution strategy for lifecycle operations. */
public enum DryRunStrategy {
  /** Execute persistently against the cluster. */
  NONE,
  /** Render and simulate client-side without cluster writes. */
  CLIENT,
  /** Render with cluster lookup/capabilities without writing release state. */
  SERVER
}
