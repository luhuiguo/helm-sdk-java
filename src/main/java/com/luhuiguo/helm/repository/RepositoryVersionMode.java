// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.repository;

/** Version selection mode for classic chart repository search. */
public enum RepositoryVersionMode {
  /** Return only the latest matching version per chart name. */
  LATEST_ONLY,
  /** Return every matching version across all charts. */
  ALL_VERSIONS
}
