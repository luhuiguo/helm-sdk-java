// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

/** Deterministic sort order for {@link ListReleasesRequest}. */
public enum ReleaseSort {
  /** Alphabetical ascending by release name. */
  NAME_ASC,
  /** Alphabetical descending by release name. */
  NAME_DESC,
  /** Chronological ascending by last deployed timestamp. */
  DATE_ASC,
  /** Chronological descending by last deployed timestamp (newest first). */
  DATE_DESC
}
