// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.oci;

import java.nio.file.Path;
import java.time.Instant;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;

/**
 * Convenience request combining {@link OciClient#pull(OciChartRequest)} with OpenPGP verification
 * of the attached OCI provenance layer (or explicit caller-supplied {@code .prov} bytes).
 */
public final class PullAndVerifyOciChartRequest {
  private final OciChartRequest chartRequest;
  private final byte[] explicitProvenanceBytes;
  private final byte[] publicKeyBytes;
  private final Path publicKeyPath;
  private final String expectedSignerFingerprint;
  private final Instant verificationTime;

  private PullAndVerifyOciChartRequest(Builder b) {
    this.chartRequest = Objects.requireNonNull(b.chartRequest, "chartRequest");
    this.explicitProvenanceBytes =
        b.explicitProvenanceBytes == null ? null : b.explicitProvenanceBytes.clone();
    this.publicKeyBytes = b.publicKeyBytes == null ? null : b.publicKeyBytes.clone();
    this.publicKeyPath = b.publicKeyPath;
    this.expectedSignerFingerprint = b.expectedSignerFingerprint;
    this.verificationTime = b.verificationTime;
    if ((publicKeyBytes == null) == (publicKeyPath == null)) {
      throw new IllegalArgumentException("Provide exactly one of publicKeyBytes or publicKeyPath");
    }
  }

  /**
   * Starts a builder to pull and verify a chart from an OCI registry.
   *
   * @param chartRequest OCI chart pull parameters
   * @return builder
   */
  public static Builder builder(OciChartRequest chartRequest) {
    return new Builder(chartRequest);
  }

  /**
   * Underlying OCI chart request.
   *
   * @return chart request
   */
  public OciChartRequest chartRequest() {
    return chartRequest;
  }

  /**
   * Optional explicit {@code .prov} bytes overriding the OCI provenance layer.
   *
   * @return optional provenance bytes copy
   */
  public Optional<byte[]> explicitProvenanceBytes() {
    return explicitProvenanceBytes == null
        ? Optional.empty()
        : Optional.of(explicitProvenanceBytes.clone());
  }

  /**
   * Optional inline OpenPGP public key / keyring bytes.
   *
   * @return optional public key bytes copy
   */
  public Optional<byte[]> publicKeyBytes() {
    return publicKeyBytes == null ? Optional.empty() : Optional.of(publicKeyBytes.clone());
  }

  /**
   * Optional host path to an OpenPGP public key / keyring file.
   *
   * @return optional public key path
   */
  public Optional<Path> publicKeyPath() {
    return Optional.ofNullable(publicKeyPath);
  }

  /**
   * Optional pinned 40-char uppercase hex OpenPGP signer fingerprint.
   *
   * @return optional fingerprint
   */
  public Optional<String> expectedSignerFingerprint() {
    return Optional.ofNullable(expectedSignerFingerprint);
  }

  /**
   * Optional verification reference timestamp.
   *
   * @return optional verification time
   */
  public Optional<Instant> verificationTime() {
    return Optional.ofNullable(verificationTime);
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (!(obj instanceof PullAndVerifyOciChartRequest other)) {
      return false;
    }
    return chartRequest.equals(other.chartRequest)
        && Arrays.equals(explicitProvenanceBytes, other.explicitProvenanceBytes)
        && Arrays.equals(publicKeyBytes, other.publicKeyBytes)
        && Objects.equals(publicKeyPath, other.publicKeyPath)
        && Objects.equals(expectedSignerFingerprint, other.expectedSignerFingerprint)
        && Objects.equals(verificationTime, other.verificationTime);
  }

  @Override
  public int hashCode() {
    int h = Objects.hash(chartRequest, publicKeyPath, expectedSignerFingerprint, verificationTime);
    h = 31 * h + Arrays.hashCode(explicitProvenanceBytes);
    h = 31 * h + Arrays.hashCode(publicKeyBytes);
    return h;
  }

  /** Fluent builder for {@link PullAndVerifyOciChartRequest}. */
  public static final class Builder {
    private final OciChartRequest chartRequest;
    private byte[] explicitProvenanceBytes;
    private byte[] publicKeyBytes;
    private Path publicKeyPath;
    private String expectedSignerFingerprint;
    private Instant verificationTime;

    private Builder(OciChartRequest chartRequest) {
      this.chartRequest = Objects.requireNonNull(chartRequest, "chartRequest");
    }

    /**
     * Supplies explicit {@code .prov} bytes instead of relying on the OCI provenance layer.
     *
     * @param provenanceBytes provenance file bytes
     * @return this builder
     */
    public Builder explicitProvenanceBytes(byte[] provenanceBytes) {
      this.explicitProvenanceBytes =
          Objects.requireNonNull(provenanceBytes, "provenanceBytes").clone();
      return this;
    }

    /**
     * Sets inline OpenPGP public key / keyring bytes.
     *
     * @param publicKeyBytes public key bytes
     * @return this builder
     */
    public Builder publicKeyBytes(byte[] publicKeyBytes) {
      this.publicKeyBytes = Objects.requireNonNull(publicKeyBytes, "publicKeyBytes").clone();
      return this;
    }

    /**
     * Sets host path to an OpenPGP public key / keyring file.
     *
     * @param publicKeyPath absolute host path
     * @return this builder
     */
    public Builder publicKeyPath(Path publicKeyPath) {
      this.publicKeyPath = Objects.requireNonNull(publicKeyPath, "publicKeyPath");
      return this;
    }

    /**
     * Pins expected signer fingerprint.
     *
     * @param fingerprint 40-char uppercase hex fingerprint
     * @return this builder
     */
    public Builder expectedSignerFingerprint(String fingerprint) {
      this.expectedSignerFingerprint = fingerprint;
      return this;
    }

    /**
     * Sets explicit verification timestamp.
     *
     * @param verificationTime reference instant
     * @return this builder
     */
    public Builder verificationTime(Instant verificationTime) {
      this.verificationTime = verificationTime;
      return this;
    }

    /**
     * Builds the immutable request.
     *
     * @return pull-and-verify OCI request
     */
    public PullAndVerifyOciChartRequest build() {
      return new PullAndVerifyOciChartRequest(this);
    }
  }
}
