// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

/** Server-Side Apply selection mode for upgrade and rollback operations. */
public enum ServerSideApplyMode {
  /** Inherit the apply method from the previous release revision (Helm default). */
  AUTO,
  /** Explicitly use Server-Side Apply. */
  TRUE,
  /** Explicitly use client-side apply. */
  FALSE
}
