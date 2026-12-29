// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import java.util.Locale;

/** Planned resource mutation action reported by a release preview. */
public enum PreviewAction {
  /** Resource will be created. */
  CREATE,
  /** Resource will be modified. */
  UPDATE,
  /** Resource will be deleted. */
  DELETE,
  /** Resource projection has no effective change. */
  NO_CHANGE;

  /**
   * Maps a wire action string to {@link PreviewAction}.
   *
   * @param raw wire value
   * @return preview action
   */
  public static PreviewAction fromWire(String raw) {
    if (raw == null || raw.isBlank()) {
      return NO_CHANGE;
    }
    try {
      return valueOf(raw.trim().toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException ex) {
      return NO_CHANGE;
    }
  }
}
