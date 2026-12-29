// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

/** Execution mode for read-only install/upgrade/rollback/uninstall previews. */
public enum PreviewMode {
  /** Pure offline chart rendering with zero cluster contact. */
  OFFLINE_RENDER,
  /** Read-only Helm cluster preview using cluster capabilities and release state. */
  HELM_CLUSTER_PREVIEW,
  /** Full Kubernetes API server admission dry-run ({@code ?dryRun=All}). */
  SERVER_DRY_RUN
}
