// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.provenance;

import com.luhuiguo.helm.ChartSource;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;

/**
 * Request to cryptographically verify a chart archive against a Helm {@code .prov} file and an
 * OpenPGP public key or keyring (supports both primary signing keys and signing subkeys).
 */
public final class VerifyProvenanceRequest {
  private final ChartSource chart;
  private final String expectedFileName;
  private final byte[] provenanceBytes;
  private final Path provenancePath;
  private final byte[] publicKeyBytes;
  private final Path publicKeyPath;
  private final String expectedSignerFingerprint;
  private final Instant verificationTime;

  private VerifyProvenanceRequest(Builder b) {
    this.chart = Objects.requireNonNull(b.chart, "chart");
    if (chart.kind() == ChartSource.Kind.DIRECTORY) {
      throw new IllegalArgumentException(
          "verify requires an archive ChartSource (ARCHIVE_PATH or ARCHIVE_BYTES)");
    }
    this.expectedFileName = Objects.requireNonNull(b.expectedFileName, "expectedFileName");
    if (expectedFileName.isBlank()) {
      throw new IllegalArgumentException("expectedFileName must not be blank");
    }
    if ((b.provenanceBytes == null) == (b.provenancePath == null)) {
      throw new IllegalArgumentException(
          "Specify either provenanceBytes or provenancePath, not both");
    }
    if ((b.publicKeyBytes == null) == (b.publicKeyPath == null)) {
      throw new IllegalArgumentException(
          "Specify either publicKeyBytes or publicKeyPath, not both");
    }
    this.provenanceBytes = b.provenanceBytes == null ? null : b.provenanceBytes.clone();
    this.provenancePath = b.provenancePath;
    this.publicKeyBytes = b.publicKeyBytes == null ? null : b.publicKeyBytes.clone();
    this.publicKeyPath = b.publicKeyPath;
    this.expectedSignerFingerprint = b.expectedSignerFingerprint;
    this.verificationTime = b.verificationTime;
  }

  /**
   * Starts a builder to verify chart provenance.
   *
   * @param chart archive chart source
   * @param expectedFileName portable chart filename expected in the signed {@code files:} map
   * @return verification request builder
   */
  public static Builder builder(ChartSource chart, String expectedFileName) {
    return new Builder(chart, expectedFileName);
  }

  /**
   * Returns the chart archive source.
   *
   * @return chart source
   */
  public ChartSource chart() {
    return chart;
  }

  /**
   * Returns the expected archive filename recorded inside the provenance file.
   *
   * @return expected filename
   */
  public String expectedFileName() {
    return expectedFileName;
  }

  /**
   * Returns optional inline provenance bytes (defensive copy).
   *
   * @return optional provenance bytes
   */
  public Optional<byte[]> provenanceBytes() {
    return provenanceBytes == null ? Optional.empty() : Optional.of(provenanceBytes.clone());
  }

  /**
   * Returns optional local provenance file path.
   *
   * @return optional provenance path
   */
  public Optional<Path> provenancePath() {
    return Optional.ofNullable(provenancePath);
  }

  /**
   * Returns optional inline OpenPGP public key/keyring bytes (defensive copy).
   *
   * @return optional public key bytes
   */
  public Optional<byte[]> publicKeyBytes() {
    return publicKeyBytes == null ? Optional.empty() : Optional.of(publicKeyBytes.clone());
  }

  /**
   * Returns optional local OpenPGP public key/keyring path.
   *
   * @return optional public key path
   */
  public Optional<Path> publicKeyPath() {
    return Optional.ofNullable(publicKeyPath);
  }

  /**
   * Returns optional expected OpenPGP primary or signing subkey fingerprint.
   *
   * @return optional expected fingerprint
   */
  public Optional<String> expectedSignerFingerprint() {
    return Optional.ofNullable(expectedSignerFingerprint);
  }

  /**
   * Returns optional explicit UTC reference timestamp for historical signature validation.
   *
   * @return optional verification instant
   */
  public Optional<Instant> verificationTime() {
    return Optional.ofNullable(verificationTime);
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (!(obj instanceof VerifyProvenanceRequest other)) {
      return false;
    }
    return chart.equals(other.chart)
        && expectedFileName.equals(other.expectedFileName)
        && Arrays.equals(provenanceBytes, other.provenanceBytes)
        && Objects.equals(provenancePath, other.provenancePath)
        && Arrays.equals(publicKeyBytes, other.publicKeyBytes)
        && Objects.equals(publicKeyPath, other.publicKeyPath)
        && Objects.equals(expectedSignerFingerprint, other.expectedSignerFingerprint)
        && Objects.equals(verificationTime, other.verificationTime);
  }

  @Override
  public int hashCode() {
    int h =
        Objects.hash(
            chart,
            expectedFileName,
            provenancePath,
            publicKeyPath,
            expectedSignerFingerprint,
            verificationTime);
    h = 31 * h + Arrays.hashCode(provenanceBytes);
    return 31 * h + Arrays.hashCode(publicKeyBytes);
  }

  @Override
  public String toString() {
    return "VerifyProvenanceRequest[expectedFileName="
        + expectedFileName
        + ", hasExpectedFingerprint="
        + (expectedSignerFingerprint != null)
        + "]";
  }

  /** Fluent builder for {@link VerifyProvenanceRequest}. */
  public static final class Builder {
    private final ChartSource chart;
    private final String expectedFileName;
    private byte[] provenanceBytes;
    private Path provenancePath;
    private byte[] publicKeyBytes;
    private Path publicKeyPath;
    private String expectedSignerFingerprint;
    private Instant verificationTime;

    private Builder(ChartSource chart, String expectedFileName) {
      this.chart = Objects.requireNonNull(chart, "chart");
      this.expectedFileName = Objects.requireNonNull(expectedFileName, "expectedFileName");
    }

    /**
     * Supplies inline {@code .prov} file bytes.
     *
     * @param bytes clearsigned provenance bytes
     * @return this builder
     */
    public Builder provenanceBytes(byte[] bytes) {
      this.provenanceBytes = Objects.requireNonNull(bytes, "bytes").clone();
      this.provenancePath = null;
      return this;
    }

    /**
     * Supplies a local path to a {@code .prov} file.
     *
     * @param path absolute host path
     * @return this builder
     */
    public Builder provenancePath(Path path) {
      this.provenancePath = Objects.requireNonNull(path, "path");
      this.provenanceBytes = null;
      return this;
    }

    /**
     * Supplies inline armored or binary OpenPGP public key/keyring bytes.
     *
     * @param bytes public key bytes
     * @return this builder
     */
    public Builder publicKeyBytes(byte[] bytes) {
      this.publicKeyBytes = Objects.requireNonNull(bytes, "bytes").clone();
      this.publicKeyPath = null;
      return this;
    }

    /**
     * Supplies a local path to an armored or binary OpenPGP public key/keyring.
     *
     * @param path absolute host path
     * @return this builder
     */
    public Builder publicKeyPath(Path path) {
      this.publicKeyPath = Objects.requireNonNull(path, "path");
      this.publicKeyBytes = null;
      return this;
    }

    /**
     * Requires the verified primary key or signing subkey fingerprint to match.
     *
     * @param fingerprint uppercase/lowercase hex OpenPGP fingerprint
     * @return this builder
     */
    public Builder expectedSignerFingerprint(String fingerprint) {
      this.expectedSignerFingerprint = fingerprint;
      return this;
    }

    /**
     * Sets an explicit reference timestamp for signature verification.
     *
     * @param instant verification instant
     * @return this builder
     */
    public Builder verificationTime(Instant instant) {
      this.verificationTime = instant;
      return this;
    }

    /**
     * Builds the immutable verification request.
     *
     * @return verification request
     */
    public VerifyProvenanceRequest build() {
      return new VerifyProvenanceRequest(this);
    }
  }
}
