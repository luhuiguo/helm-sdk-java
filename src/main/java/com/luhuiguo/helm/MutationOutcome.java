// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm;

/**
 * Side-effect classification for a failed mutating operation (cluster release mutation or OCI chart
 * publication).
 */
public enum MutationOutcome {
  /** No mutating network request was dispatched to the remote target before failing. */
  NOT_ATTEMPTED,
  /**
   * At least one mutating network request was dispatched and the final remote state could not be
   * confirmed. Reconcile independently rather than automatically retrying.
   */
  INDETERMINATE
}
