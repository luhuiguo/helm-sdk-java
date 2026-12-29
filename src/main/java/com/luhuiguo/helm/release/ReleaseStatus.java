// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import java.util.Locale;

/** Helm release lifecycle status. */
public enum ReleaseStatus {
  /** Release is deployed and active. */
  DEPLOYED,
  /** Release has been uninstalled (history kept). */
  UNINSTALLED,
  /** Release revision has been superseded by a newer revision. */
  SUPERSEDED,
  /** Release operation failed. */
  FAILED,
  /** Release is currently uninstalling. */
  UNINSTALLING,
  /** Release install is in progress. */
  PENDING_INSTALL,
  /** Release upgrade is in progress. */
  PENDING_UPGRADE,
  /** Release rollback is in progress. */
  PENDING_ROLLBACK,
  /** Status could not be classified. */
  UNKNOWN;

  /**
   * Maps a Helm wire status string to a typed {@link ReleaseStatus}.
   *
   * @param raw wire status string
   * @return typed status (defaults to {@link #UNKNOWN})
   */
  public static ReleaseStatus fromWire(String raw) {
    if (raw == null || raw.isBlank()) {
      return UNKNOWN;
    }
    try {
      return valueOf(raw.trim().replace('-', '_').toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException ex) {
      return UNKNOWN;
    }
  }
}
