// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

/** Stored values retrieval mode for {@link GetReleaseValuesRequest}. */
public enum ReleaseValuesMode {
  /** Return only user-supplied values overrides stored on the release revision. */
  SUPPLIED,
  /** Return fully coalesced chart default plus user-supplied values. */
  COMPUTED
}
