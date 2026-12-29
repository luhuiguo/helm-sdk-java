// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.provenance;

import java.util.Objects;

/**
 * Cryptographic provenance verification receipt.
 *
 * @param verified always {@code true} on successful verification
 * @param fileName verified chart archive filename
 * @param chartName signed chart name
 * @param chartVersion signed chart version
 * @param chartSha256 SHA-256 hex digest of the chart archive
 * @param provenanceSha256 SHA-256 hex digest of the {@code .prov} payload
 * @param primaryFingerprint OpenPGP primary certificate fingerprint
 * @param signingFingerprint OpenPGP primary or signing subkey fingerprint that issued the signature
 */
public record VerifyProvenanceResult(
    boolean verified,
    String fileName,
    String chartName,
    String chartVersion,
    String chartSha256,
    String provenanceSha256,
    String primaryFingerprint,
    String signingFingerprint) {
  /** Validates required receipt fields. */
  public VerifyProvenanceResult {
    Objects.requireNonNull(fileName, "fileName");
    Objects.requireNonNull(chartName, "chartName");
    Objects.requireNonNull(chartVersion, "chartVersion");
    Objects.requireNonNull(chartSha256, "chartSha256");
    Objects.requireNonNull(provenanceSha256, "provenanceSha256");
    Objects.requireNonNull(primaryFingerprint, "primaryFingerprint");
    Objects.requireNonNull(signingFingerprint, "signingFingerprint");
  }
}
