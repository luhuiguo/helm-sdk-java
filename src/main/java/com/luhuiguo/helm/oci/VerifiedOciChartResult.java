// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.oci;

import com.luhuiguo.helm.provenance.VerifyProvenanceResult;
import java.util.Objects;

/**
 * Combined result of pulling a chart from an OCI registry and verifying its OpenPGP provenance
 * signature.
 *
 * @param pulled pulled OCI chart descriptor, archive, and optional provenance layer
 * @param provenance cryptographic verification receipt
 */
public record VerifiedOciChartResult(PullOciChartResult pulled, VerifyProvenanceResult provenance) {
  /** Validates required fields. */
  public VerifiedOciChartResult {
    Objects.requireNonNull(pulled, "pulled");
    Objects.requireNonNull(provenance, "provenance");
  }
}
