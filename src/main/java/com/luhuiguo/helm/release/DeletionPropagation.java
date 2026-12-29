// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

/** Kubernetes cascading deletion propagation policy for uninstall operations. */
public enum DeletionPropagation {
  /** Delete resources asynchronously in the background. */
  BACKGROUND,
  /** Wait for dependent objects to be deleted before deleting owners. */
  FOREGROUND,
  /** Orphan dependent objects. */
  ORPHAN
}
