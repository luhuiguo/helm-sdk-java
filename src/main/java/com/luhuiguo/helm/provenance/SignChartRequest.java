// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.provenance;

import com.luhuiguo.helm.ChartSource;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;

/**
 * Request to sign a chart archive with an OpenPGP private key (supporting primary signing keys,
 * Certify-only primaries with Signing subkeys, and offline GNU dummy primary key exports).
 *
 * <p>Sensitive key bytes and passphrases are never logged in {@link #toString()}.
 */
public final class SignChartRequest {
  private final ChartSource chart;
  private final String expectedFileName;
  private final byte[] privateKeyBytes;
  private final Path privateKeyPath;
  private final char[] passphrase;
  private final Path passphraseFile;
  private final boolean rawPassphrase;
  private final String expectedSignerFingerprint;

  private SignChartRequest(Builder b) {
    this.chart = Objects.requireNonNull(b.chart, "chart");
    if (chart.kind() == ChartSource.Kind.DIRECTORY) {
      throw new IllegalArgumentException(
          "sign requires an archive ChartSource (ARCHIVE_PATH or ARCHIVE_BYTES)");
    }
    this.expectedFileName = Objects.requireNonNull(b.expectedFileName, "expectedFileName");
    if (expectedFileName.isBlank()) {
      throw new IllegalArgumentException("expectedFileName must not be blank");
    }
    if ((b.privateKeyBytes == null) == (b.privateKeyPath == null)) {
      throw new IllegalArgumentException(
          "Specify either privateKeyBytes or privateKeyPath, not both");
    }
    if (b.passphrase != null && b.passphraseFile != null) {
      throw new IllegalArgumentException("Specify either passphrase or passphraseFile, not both");
    }
    this.privateKeyBytes = b.privateKeyBytes == null ? null : b.privateKeyBytes.clone();
    this.privateKeyPath = b.privateKeyPath;
    this.passphrase = b.passphrase == null ? null : b.passphrase.clone();
    this.passphraseFile = b.passphraseFile;
    this.rawPassphrase = b.rawPassphrase;
    this.expectedSignerFingerprint = b.expectedSignerFingerprint;
  }

  /**
   * Starts a builder to sign a chart archive.
   *
   * @param chart archive chart source
   * @param expectedFileName portable chart filename to record in the provenance file
   * @return sign request builder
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
   * Returns the portable filename recorded inside the provenance payload.
   *
   * @return expected filename
   */
  public String expectedFileName() {
    return expectedFileName;
  }

  /**
   * Returns optional inline private key bytes (defensive copy).
   *
   * @return optional private key bytes
   */
  public Optional<byte[]> privateKeyBytes() {
    return privateKeyBytes == null ? Optional.empty() : Optional.of(privateKeyBytes.clone());
  }

  /**
   * Returns optional local private key path.
   *
   * @return optional private key path
   */
  public Optional<Path> privateKeyPath() {
    return Optional.ofNullable(privateKeyPath);
  }

  /**
   * Returns optional inline passphrase characters (defensive copy).
   *
   * @return optional passphrase chars
   */
  public Optional<char[]> passphrase() {
    return passphrase == null ? Optional.empty() : Optional.of(passphrase.clone());
  }

  /**
   * Returns optional local passphrase file path.
   *
   * @return optional passphrase file path
   */
  public Optional<Path> passphraseFile() {
    return Optional.ofNullable(passphraseFile);
  }

  /**
   * When {@code true}, preserves trailing CR/LF characters when reading {@link #passphraseFile()}.
   * Defaults to {@code false} (strips trailing CR/LF like standard GPG passphrase files).
   *
   * @return raw passphrase flag
   */
  public boolean rawPassphrase() {
    return rawPassphrase;
  }

  /**
   * Returns optional expected signer primary or subkey fingerprint.
   *
   * @return optional signer fingerprint
   */
  public Optional<String> expectedSignerFingerprint() {
    return Optional.ofNullable(expectedSignerFingerprint);
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (!(obj instanceof SignChartRequest other)) {
      return false;
    }
    return rawPassphrase == other.rawPassphrase
        && chart.equals(other.chart)
        && expectedFileName.equals(other.expectedFileName)
        && Arrays.equals(privateKeyBytes, other.privateKeyBytes)
        && Objects.equals(privateKeyPath, other.privateKeyPath)
        && Arrays.equals(passphrase, other.passphrase)
        && Objects.equals(passphraseFile, other.passphraseFile)
        && Objects.equals(expectedSignerFingerprint, other.expectedSignerFingerprint);
  }

  @Override
  public int hashCode() {
    int h =
        Objects.hash(
            chart,
            expectedFileName,
            privateKeyPath,
            passphraseFile,
            rawPassphrase,
            expectedSignerFingerprint);
    h = 31 * h + Arrays.hashCode(privateKeyBytes);
    return 31 * h + Arrays.hashCode(passphrase);
  }

  @Override
  public String toString() {
    return "SignChartRequest[expectedFileName="
        + expectedFileName
        + ", key=<redacted>, passphrase=<redacted>]";
  }

  /** Fluent builder for {@link SignChartRequest}. */
  public static final class Builder {
    private final ChartSource chart;
    private final String expectedFileName;
    private byte[] privateKeyBytes;
    private Path privateKeyPath;
    private char[] passphrase;
    private Path passphraseFile;
    private boolean rawPassphrase;
    private String expectedSignerFingerprint;

    private Builder(ChartSource chart, String expectedFileName) {
      this.chart = Objects.requireNonNull(chart, "chart");
      this.expectedFileName = Objects.requireNonNull(expectedFileName, "expectedFileName");
    }

    /**
     * Supplies inline armored or binary OpenPGP private key bytes.
     *
     * @param bytes private key bytes
     * @return this builder
     */
    public Builder privateKeyBytes(byte[] bytes) {
      this.privateKeyBytes = Objects.requireNonNull(bytes, "bytes").clone();
      this.privateKeyPath = null;
      return this;
    }

    /**
     * Supplies a local path to an OpenPGP private key file.
     *
     * @param path absolute host path
     * @return this builder
     */
    public Builder privateKeyPath(Path path) {
      this.privateKeyPath = Objects.requireNonNull(path, "path");
      this.privateKeyBytes = null;
      return this;
    }

    /**
     * Supplies an inline passphrase to decrypt an encrypted OpenPGP private key.
     *
     * @param passphrase passphrase characters
     * @return this builder
     */
    public Builder passphrase(char[] passphrase) {
      this.passphrase = Objects.requireNonNull(passphrase, "passphrase").clone();
      this.passphraseFile = null;
      return this;
    }

    /**
     * Supplies a local file path containing the key passphrase.
     *
     * @param path absolute host path
     * @return this builder
     */
    public Builder passphraseFile(Path path) {
      this.passphraseFile = Objects.requireNonNull(path, "path");
      this.passphrase = null;
      return this;
    }

    /**
     * Controls whether trailing CR/LF characters are preserved when reading {@code passphraseFile}.
     *
     * @param rawPassphrase {@code true} to keep exact bytes, {@code false} to trim trailing CR/LF
     * @return this builder
     */
    public Builder rawPassphrase(boolean rawPassphrase) {
      this.rawPassphrase = rawPassphrase;
      return this;
    }

    /**
     * Selects and verifies a specific primary or signing subkey fingerprint.
     *
     * @param fingerprint hex OpenPGP fingerprint
     * @return this builder
     */
    public Builder expectedSignerFingerprint(String fingerprint) {
      this.expectedSignerFingerprint = fingerprint;
      return this;
    }

    /**
     * Builds the immutable signing request.
     *
     * @return sign chart request
     */
    public SignChartRequest build() {
      return new SignChartRequest(this);
    }
  }
}
