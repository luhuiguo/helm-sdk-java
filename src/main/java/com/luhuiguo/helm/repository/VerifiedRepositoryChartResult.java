// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.repository;

import com.luhuiguo.helm.provenance.VerifyProvenanceResult;
import java.util.Objects;

/**
 * Combined result of pulling a chart from a classic repository and verifying its OpenPGP provenance
 * signature.
 *
 * @param pulled downloaded chart archive and optional fetched provenance
 * @param provenance cryptographic verification receipt
 */
public record VerifiedRepositoryChartResult(
    PullRepositoryChartResult pulled, VerifyProvenanceResult provenance) {
  /** Validates required fields. */
  public VerifiedRepositoryChartResult {
    Objects.requireNonNull(pulled, "pulled");
    Objects.requireNonNull(provenance, "provenance");
  }
}
