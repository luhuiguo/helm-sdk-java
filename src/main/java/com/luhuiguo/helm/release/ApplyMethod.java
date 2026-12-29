// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import java.util.Locale;

/** Resource application strategy recorded on a Helm release revision. */
public enum ApplyMethod {
  /** Traditional client-side three-way strategic merge apply. */
  CLIENT_SIDE,
  /** Kubernetes Server-Side Apply (SSA). */
  SERVER_SIDE;

  /**
   * Maps a wire apply method string to {@link ApplyMethod}.
   *
   * @param raw wire value
   * @return apply method
   */
  public static ApplyMethod fromWire(String raw) {
    if (raw != null && "SERVER_SIDE".equals(raw.trim().toUpperCase(Locale.ROOT))) {
      return SERVER_SIDE;
    }
    return CLIENT_SIDE;
  }
}
