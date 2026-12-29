// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.repository;

import java.nio.file.Path;
import java.time.Instant;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;

/**
 * Convenience request combining {@link RepositoryClient#pull(PullRepositoryChartRequest)} with
 * OpenPGP cryptographic verification against either the fetched {@code .prov} file or explicit
 * caller-supplied provenance bytes.
 */
public final class PullAndVerifyRepositoryChartRequest {
  private final PullRepositoryChartRequest pullRequest;
  private final byte[] explicitProvenanceBytes;
  private final byte[] publicKeyBytes;
  private final Path publicKeyPath;
  private final String expectedSignerFingerprint;
  private final Instant verificationTime;

  private PullAndVerifyRepositoryChartRequest(Builder b) {
    this.pullRequest = Objects.requireNonNull(b.pullRequest, "pullRequest");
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
   * Starts a builder to pull and verify a chart from a classic repository.
   *
   * @param pullRequest pull request parameters
   * @return builder
   */
  public static Builder builder(PullRepositoryChartRequest pullRequest) {
    return new Builder(pullRequest);
  }

  /**
   * Underlying pull parameters.
   *
   * @return pull request
   */
  public PullRepositoryChartRequest pullRequest() {
    return pullRequest;
  }

  /**
   * Optional caller-supplied {@code .prov} bytes (when absent, {@code <chartUrl>.prov} is fetched
   * automatically from the repository).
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
   * Optional reference timestamp for cryptographic signature verification.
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
    if (!(obj instanceof PullAndVerifyRepositoryChartRequest other)) {
      return false;
    }
    return pullRequest.equals(other.pullRequest)
        && Arrays.equals(explicitProvenanceBytes, other.explicitProvenanceBytes)
        && Arrays.equals(publicKeyBytes, other.publicKeyBytes)
        && Objects.equals(publicKeyPath, other.publicKeyPath)
        && Objects.equals(expectedSignerFingerprint, other.expectedSignerFingerprint)
        && Objects.equals(verificationTime, other.verificationTime);
  }

  @Override
  public int hashCode() {
    int h = Objects.hash(pullRequest, publicKeyPath, expectedSignerFingerprint, verificationTime);
    h = 31 * h + Arrays.hashCode(explicitProvenanceBytes);
    h = 31 * h + Arrays.hashCode(publicKeyBytes);
    return h;
  }

  /** Fluent builder for {@link PullAndVerifyRepositoryChartRequest}. */
  public static final class Builder {
    private final PullRepositoryChartRequest pullRequest;
    private byte[] explicitProvenanceBytes;
    private byte[] publicKeyBytes;
    private Path publicKeyPath;
    private String expectedSignerFingerprint;
    private Instant verificationTime;

    private Builder(PullRepositoryChartRequest pullRequest) {
      this.pullRequest = Objects.requireNonNull(pullRequest, "pullRequest");
    }

    /**
     * Supplies explicit {@code .prov} bytes instead of fetching {@code <chartUrl>.prov}.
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
     * @param publicKeyBytes armored or binary OpenPGP public key bytes
     * @return this builder
     */
    public Builder publicKeyBytes(byte[] publicKeyBytes) {
      this.publicKeyBytes = Objects.requireNonNull(publicKeyBytes, "publicKeyBytes").clone();
      return this;
    }

    /**
     * Sets host path to an OpenPGP public key / keyring file.
     *
     * @param publicKeyPath absolute path
     * @return this builder
     */
    public Builder publicKeyPath(Path publicKeyPath) {
      this.publicKeyPath = Objects.requireNonNull(publicKeyPath, "publicKeyPath");
      return this;
    }

    /**
     * Pins expected signer fingerprint (40-char uppercase hex).
     *
     * @param fingerprint signer fingerprint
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
     * @return pull-and-verify request
     */
    public PullAndVerifyRepositoryChartRequest build() {
      return new PullAndVerifyRepositoryChartRequest(this);
    }
  }
}
