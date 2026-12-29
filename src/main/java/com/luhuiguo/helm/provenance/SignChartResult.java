// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.provenance;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Objects;

/**
 * Signed Helm chart provenance output containing the verified clearsigned {@code .prov} bytes and
 * primary/subkey fingerprints.
 */
public final class SignChartResult {
  private final String fileName;
  private final String chartName;
  private final String chartVersion;
  private final String chartSha256;
  private final byte[] provenance;
  private final String provenanceSha256;
  private final String primaryFingerprint;
  private final String signingFingerprint;

  /**
   * Creates an immutable provenance signing result.
   *
   * @param fileName signed archive filename
   * @param chartName chart name
   * @param chartVersion chart version
   * @param chartSha256 SHA-256 hex digest of the chart archive
   * @param provenance clearsigned {@code .prov} payload bytes
   * @param provenanceSha256 SHA-256 hex digest of {@code provenance}
   * @param primaryFingerprint OpenPGP primary certificate fingerprint
   * @param signingFingerprint OpenPGP primary or signing subkey fingerprint
   */
  public SignChartResult(
      String fileName,
      String chartName,
      String chartVersion,
      String chartSha256,
      byte[] provenance,
      String provenanceSha256,
      String primaryFingerprint,
      String signingFingerprint) {
    this.fileName = Objects.requireNonNull(fileName, "fileName");
    this.chartName = Objects.requireNonNull(chartName, "chartName");
    this.chartVersion = Objects.requireNonNull(chartVersion, "chartVersion");
    this.chartSha256 = Objects.requireNonNull(chartSha256, "chartSha256");
    this.provenance = Objects.requireNonNull(provenance, "provenance").clone();
    this.provenanceSha256 = Objects.requireNonNull(provenanceSha256, "provenanceSha256");
    this.primaryFingerprint = Objects.requireNonNull(primaryFingerprint, "primaryFingerprint");
    this.signingFingerprint = Objects.requireNonNull(signingFingerprint, "signingFingerprint");
  }

  /**
   * Returns the signed archive filename.
   *
   * @return filename
   */
  public String fileName() {
    return fileName;
  }

  /**
   * Returns the chart name.
   *
   * @return chart name
   */
  public String chartName() {
    return chartName;
  }

  /**
   * Returns the chart version.
   *
   * @return chart version
   */
  public String chartVersion() {
    return chartVersion;
  }

  /**
   * Returns the chart archive SHA-256 digest.
   *
   * @return chart SHA-256
   */
  public String chartSha256() {
    return chartSha256;
  }

  /**
   * Returns a defensive copy of the clearsigned {@code .prov} bytes.
   *
   * @return provenance bytes
   */
  public byte[] provenance() {
    return provenance.clone();
  }

  /**
   * Returns the clearsigned provenance payload decoded as UTF-8 text.
   *
   * @return provenance text
   */
  public String provenanceText() {
    return new String(provenance, StandardCharsets.UTF_8);
  }

  /**
   * Returns the provenance payload byte length without copying the backing array.
   *
   * @return provenance length in bytes
   */
  public int provenanceLength() {
    return provenance.length;
  }

  /**
   * Returns the SHA-256 digest of the provenance bytes.
   *
   * @return provenance SHA-256
   */
  public String provenanceSha256() {
    return provenanceSha256;
  }

  /**
   * Returns the primary OpenPGP key fingerprint.
   *
   * @return primary fingerprint
   */
  public String primaryFingerprint() {
    return primaryFingerprint;
  }

  /**
   * Returns the actual OpenPGP key (primary or signing subkey) fingerprint that signed the file.
   *
   * @return signing fingerprint
   */
  public String signingFingerprint() {
    return signingFingerprint;
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (!(obj instanceof SignChartResult other)) {
      return false;
    }
    return fileName.equals(other.fileName)
        && chartName.equals(other.chartName)
        && chartVersion.equals(other.chartVersion)
        && chartSha256.equals(other.chartSha256)
        && Arrays.equals(provenance, other.provenance)
        && provenanceSha256.equals(other.provenanceSha256)
        && primaryFingerprint.equals(other.primaryFingerprint)
        && signingFingerprint.equals(other.signingFingerprint);
  }

  @Override
  public int hashCode() {
    int h =
        Objects.hash(
            fileName,
            chartName,
            chartVersion,
            chartSha256,
            provenanceSha256,
            primaryFingerprint,
            signingFingerprint);
    return 31 * h + Arrays.hashCode(provenance);
  }

  @Override
  public String toString() {
    return "SignChartResult[fileName="
        + fileName
        + ", provenanceBytes="
        + provenance.length
        + ", signingFingerprint="
        + signingFingerprint
        + "]";
  }
}
