// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.repository;

/** Digest pin enforcement policy when pulling charts from classic repositories. */
public enum RepositoryIntegrityPolicy {
  /** Require either an index digest or caller {@code expectedChartSha256} pin. */
  REQUIRE_PIN,
  /** Verify SHA-256 whenever a digest pin is present; allow unpinned archives when absent. */
  VERIFY_IF_PRESENT
}
