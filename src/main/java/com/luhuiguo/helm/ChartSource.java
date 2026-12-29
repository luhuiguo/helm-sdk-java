// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;

/**
 * Unified chart input supporting unpacked local directories, local {@code .tgz} archive paths, and
 * in-memory {@code .tgz} archive byte arrays (eliminating unnecessary temp-file disk round-trips).
 */
public final class ChartSource {
  /** Supported chart input representations. */
  public enum Kind {
    /** Unpacked local chart directory on the default host filesystem. */
    DIRECTORY,
    /** Local {@code .tgz} chart archive path on the default host filesystem. */
    ARCHIVE_PATH,
    /** In-memory {@code .tgz} chart archive bytes (up to 8 MiB). */
    ARCHIVE_BYTES
  }

  private static final int MAX_ARCHIVE_BYTES = 8 * 1024 * 1024;

  private final Kind kind;
  private final Path path;
  private final byte[] archiveBytes;
  private final String sha256;

  private ChartSource(Kind kind, Path path, byte[] archiveBytes, String sha256) {
    this.kind = Objects.requireNonNull(kind, "kind");
    this.path = path;
    this.archiveBytes = archiveBytes == null ? null : archiveBytes.clone();
    if (sha256 != null && !sha256.matches("[0-9a-f]{64}")) {
      throw new IllegalArgumentException("sha256 must be a lower-case 64-character hex string");
    }
    this.sha256 = sha256;
  }

  /**
   * Creates a chart source pointing to an unpacked local chart directory.
   *
   * @param directory absolute local directory path
   * @return directory chart source
   */
  public static ChartSource directory(Path directory) {
    Objects.requireNonNull(directory, "directory");
    return new ChartSource(Kind.DIRECTORY, directory, null, null);
  }

  /**
   * Creates a chart source pointing to a local {@code .tgz} chart archive file.
   *
   * @param archivePath absolute local path to a {@code .tgz} archive
   * @return archive path chart source
   */
  public static ChartSource archive(Path archivePath) {
    Objects.requireNonNull(archivePath, "archivePath");
    return new ChartSource(Kind.ARCHIVE_PATH, archivePath, null, null);
  }

  /**
   * Creates a digest-pinned chart source pointing to a local {@code .tgz} chart archive file.
   *
   * @param archivePath absolute local path to a {@code .tgz} archive
   * @param expectedSha256 required lower-case 64-char SHA-256 hex digest
   * @return digest-pinned archive path chart source
   */
  public static ChartSource archive(Path archivePath, String expectedSha256) {
    Objects.requireNonNull(archivePath, "archivePath");
    Objects.requireNonNull(expectedSha256, "expectedSha256");
    return new ChartSource(Kind.ARCHIVE_PATH, archivePath, null, expectedSha256);
  }

  /**
   * Creates an in-memory chart source from compressed {@code .tgz} archive bytes.
   *
   * @param archiveBytes compressed {@code .tgz} bytes (1 byte through 8 MiB)
   * @return in-memory archive chart source
   */
  public static ChartSource archive(byte[] archiveBytes) {
    Objects.requireNonNull(archiveBytes, "archiveBytes");
    if (archiveBytes.length == 0 || archiveBytes.length > MAX_ARCHIVE_BYTES) {
      throw new IllegalArgumentException("archiveBytes must be 1..8388608 bytes");
    }
    return new ChartSource(Kind.ARCHIVE_BYTES, null, archiveBytes, null);
  }

  /**
   * Creates a digest-pinned in-memory chart source from compressed {@code .tgz} archive bytes.
   *
   * @param archiveBytes compressed {@code .tgz} bytes (1 byte through 8 MiB)
   * @param expectedSha256 required lower-case 64-char SHA-256 hex digest
   * @return digest-pinned in-memory archive chart source
   */
  public static ChartSource archive(byte[] archiveBytes, String expectedSha256) {
    Objects.requireNonNull(archiveBytes, "archiveBytes");
    Objects.requireNonNull(expectedSha256, "expectedSha256");
    if (archiveBytes.length == 0 || archiveBytes.length > MAX_ARCHIVE_BYTES) {
      throw new IllegalArgumentException("archiveBytes must be 1..8388608 bytes");
    }
    return new ChartSource(Kind.ARCHIVE_BYTES, null, archiveBytes, expectedSha256);
  }

  /**
   * Creates a digest-pinned in-memory chart source directly from a {@link PackageResult}.
   *
   * @param pkg verified chart package result
   * @return in-memory chart source
   */
  public static ChartSource fromPackage(PackageResult pkg) {
    Objects.requireNonNull(pkg, "pkg");
    return pkg.toChartSource();
  }

  /**
   * Returns the chart source kind.
   *
   * @return source kind
   */
  public Kind kind() {
    return kind;
  }

  /**
   * Returns the local path for {@link Kind#DIRECTORY} and {@link Kind#ARCHIVE_PATH} sources.
   *
   * @return optional local path
   */
  public Optional<Path> path() {
    return Optional.ofNullable(path);
  }

  /**
   * Returns a defensive copy of in-memory archive bytes for {@link Kind#ARCHIVE_BYTES} sources.
   *
   * @return optional copy of archive bytes
   */
  public Optional<byte[]> archiveBytes() {
    return archiveBytes == null ? Optional.empty() : Optional.of(archiveBytes.clone());
  }

  /**
   * Returns the optional expected SHA-256 digest pin.
   *
   * @return optional lower-case SHA-256 hex string
   */
  public Optional<String> sha256() {
    return Optional.ofNullable(sha256);
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (!(obj instanceof ChartSource other)) {
      return false;
    }
    return kind == other.kind
        && Objects.equals(path, other.path)
        && Objects.equals(sha256, other.sha256)
        && Arrays.equals(archiveBytes, other.archiveBytes);
  }

  @Override
  public int hashCode() {
    int h = Objects.hash(kind, path, sha256);
    return 31 * h + Arrays.hashCode(archiveBytes);
  }

  @Override
  public String toString() {
    return "ChartSource[kind="
        + kind
        + ", path="
        + (path == null ? "<none>" : "<redacted>")
        + ", bytes="
        + (archiveBytes == null ? 0 : archiveBytes.length)
        + ", sha256="
        + (sha256 == null ? "<none>" : sha256)
        + "]";
  }
}
