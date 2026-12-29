// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.provenance;

import com.luhuiguo.helm.chart.PackageRequest;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;

/**
 * Convenience request combining {@link com.luhuiguo.helm.chart.ChartClient#packageChart} and {@link
 * ProvenanceClient#sign} directly in memory without writing intermediate archives to disk.
 */
public final class PackageAndSignRequest {
  private final PackageRequest packageRequest;
  private final byte[] privateKeyBytes;
  private final Path privateKeyPath;
  private final char[] passphrase;
  private final Path passphraseFile;
  private final boolean rawPassphrase;
  private final String expectedSignerFingerprint;

  private PackageAndSignRequest(Builder b) {
    this.packageRequest = Objects.requireNonNull(b.packageRequest, "packageRequest");
    this.privateKeyBytes = b.privateKeyBytes == null ? null : b.privateKeyBytes.clone();
    this.privateKeyPath = b.privateKeyPath;
    this.passphrase = b.passphrase == null ? null : b.passphrase.clone();
    this.passphraseFile = b.passphraseFile;
    this.rawPassphrase = b.rawPassphrase;
    this.expectedSignerFingerprint = b.expectedSignerFingerprint;
    if ((privateKeyBytes == null) == (privateKeyPath == null)) {
      throw new IllegalArgumentException(
          "Provide exactly one of privateKeyBytes or privateKeyPath");
    }
    if (passphrase != null && passphraseFile != null) {
      throw new IllegalArgumentException("Specify either passphrase or passphraseFile, not both");
    }
  }

  /**
   * Starts a builder to package and sign a chart directory in one step.
   *
   * @param packageRequest chart packaging parameters
   * @return builder
   */
  public static Builder builder(PackageRequest packageRequest) {
    return new Builder(packageRequest);
  }

  /**
   * Underlying chart packaging request.
   *
   * @return package request
   */
  public PackageRequest packageRequest() {
    return packageRequest;
  }

  /**
   * Optional inline OpenPGP private key bytes.
   *
   * @return optional private key bytes copy
   */
  public Optional<byte[]> privateKeyBytes() {
    return privateKeyBytes == null ? Optional.empty() : Optional.of(privateKeyBytes.clone());
  }

  /**
   * Optional host path to an OpenPGP private key file.
   *
   * @return optional private key path
   */
  public Optional<Path> privateKeyPath() {
    return Optional.ofNullable(privateKeyPath);
  }

  /**
   * Optional inline passphrase characters.
   *
   * @return optional passphrase copy
   */
  public Optional<char[]> passphrase() {
    return passphrase == null ? Optional.empty() : Optional.of(passphrase.clone());
  }

  /**
   * Optional host path to a passphrase file.
   *
   * @return optional passphrase file path
   */
  public Optional<Path> passphraseFile() {
    return Optional.ofNullable(passphraseFile);
  }

  /**
   * Whether passphrase whitespace is preserved verbatim.
   *
   * @return raw passphrase flag
   */
  public boolean rawPassphrase() {
    return rawPassphrase;
  }

  /**
   * Optional expected signer fingerprint.
   *
   * @return optional fingerprint
   */
  public Optional<String> expectedSignerFingerprint() {
    return Optional.ofNullable(expectedSignerFingerprint);
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (!(obj instanceof PackageAndSignRequest other)) {
      return false;
    }
    return rawPassphrase == other.rawPassphrase
        && packageRequest.equals(other.packageRequest)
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
            packageRequest,
            privateKeyPath,
            passphraseFile,
            rawPassphrase,
            expectedSignerFingerprint);
    h = 31 * h + Arrays.hashCode(privateKeyBytes);
    h = 31 * h + Arrays.hashCode(passphrase);
    return h;
  }

  @Override
  public String toString() {
    return "PackageAndSignRequest[packageRequest=" + packageRequest + ", keyMaterial=<redacted>]";
  }

  /** Fluent builder for {@link PackageAndSignRequest}. */
  public static final class Builder {
    private final PackageRequest packageRequest;
    private byte[] privateKeyBytes;
    private Path privateKeyPath;
    private char[] passphrase;
    private Path passphraseFile;
    private boolean rawPassphrase;
    private String expectedSignerFingerprint;

    private Builder(PackageRequest packageRequest) {
      this.packageRequest = Objects.requireNonNull(packageRequest, "packageRequest");
    }

    /**
     * Sets inline OpenPGP private key bytes.
     *
     * @param privateKeyBytes private key bytes
     * @return this builder
     */
    public Builder privateKeyBytes(byte[] privateKeyBytes) {
      this.privateKeyBytes = Objects.requireNonNull(privateKeyBytes, "privateKeyBytes").clone();
      return this;
    }

    /**
     * Sets host path to an OpenPGP private key file.
     *
     * @param privateKeyPath absolute path
     * @return this builder
     */
    public Builder privateKeyPath(Path privateKeyPath) {
      this.privateKeyPath = Objects.requireNonNull(privateKeyPath, "privateKeyPath");
      return this;
    }

    /**
     * Sets inline passphrase characters.
     *
     * @param passphrase passphrase chars
     * @return this builder
     */
    public Builder passphrase(char[] passphrase) {
      this.passphrase = Objects.requireNonNull(passphrase, "passphrase").clone();
      return this;
    }

    /**
     * Sets host path to a passphrase file.
     *
     * @param passphraseFile absolute path
     * @return this builder
     */
    public Builder passphraseFile(Path passphraseFile) {
      this.passphraseFile = Objects.requireNonNull(passphraseFile, "passphraseFile");
      return this;
    }

    /**
     * Preserves trailing whitespace/newlines in passphrase when {@code true}.
     *
     * @param rawPassphrase flag
     * @return this builder
     */
    public Builder rawPassphrase(boolean rawPassphrase) {
      this.rawPassphrase = rawPassphrase;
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
     * Builds the immutable request.
     *
     * @return package-and-sign request
     */
    public PackageAndSignRequest build() {
      return new PackageAndSignRequest(this);
    }
  }
}
