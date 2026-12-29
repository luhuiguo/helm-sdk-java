// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Objects;

/**
 * Immutable, SHA-256 verified Helm {@code .tgz} chart archive returned by packaging, repository
 * pull, OCI pull, and offline dependency operations.
 *
 * @param fileName portable Helm archive filename (for example {@code demo-1.0.0.tgz})
 * @param archive compressed {@code .tgz} bytes (defensively copied on construction and read)
 * @param sha256 lower-case 64-character SHA-256 hex digest of {@code archive}
 */
public record PackageResult(String fileName, byte[] archive, String sha256) {
  /** Validates filename, defensive-copies bytes, and verifies exact SHA-256 match. */
  public PackageResult {
    Objects.requireNonNull(fileName, "fileName");
    Objects.requireNonNull(archive, "archive");
    Objects.requireNonNull(sha256, "sha256");
    if (fileName.isBlank() || fileName.contains("/") || fileName.contains("\\")) {
      throw new IllegalArgumentException("fileName must be a portable filename");
    }
    if (archive.length == 0) {
      throw new IllegalArgumentException("archive must not be empty");
    }
    if (!sha256.matches("[0-9a-f]{64}")) {
      throw new IllegalArgumentException("sha256 must be a lower-case 64-character hex string");
    }
    archive = archive.clone();
    if (!sha256Hex(archive).equals(sha256)) {
      throw new IllegalArgumentException("archive bytes do not match sha256 digest");
    }
  }

  /**
   * Returns a fresh defensive copy of the compressed archive bytes.
   *
   * @return copy of compressed {@code .tgz} bytes
   */
  @Override
  public byte[] archive() {
    return archive.clone();
  }

  /**
   * Returns the exact compressed archive length in bytes without copying the underlying array.
   *
   * @return compressed byte length
   */
  public int archiveLength() {
    return archive.length;
  }

  /**
   * Wraps this in-memory package directly as a digest-pinned {@link ChartSource} without writing a
   * temporary file to disk.
   *
   * @return in-memory digest-pinned chart source
   */
  public ChartSource toChartSource() {
    return ChartSource.archive(archive, sha256);
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (!(obj instanceof PackageResult other)) {
      return false;
    }
    return fileName.equals(other.fileName)
        && sha256.equals(other.sha256)
        && Arrays.equals(archive, other.archive);
  }

  @Override
  public int hashCode() {
    int h = Objects.hash(fileName, sha256);
    return 31 * h + Arrays.hashCode(archive);
  }

  @Override
  public String toString() {
    return "PackageResult[fileName="
        + fileName
        + ", bytes="
        + archive.length
        + ", sha256="
        + sha256
        + "]";
  }

  private static String sha256Hex(byte[] data) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
    } catch (NoSuchAlgorithmException e) {
      throw new AssertionError("SHA-256 required by Java platform", e);
    }
  }
}
