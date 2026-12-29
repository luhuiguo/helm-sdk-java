// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.internal;

import com.luhuiguo.helm.HelmErrorCode;
import com.luhuiguo.helm.HelmException;
import com.luhuiguo.helm.HelmLoadOptions;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryFlag;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.nio.file.attribute.UserPrincipal;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/**
 * Resolves host platform, verifies companion native binaries via SHA-256, and loads them securely.
 *
 * <p>On Windows, uses a content-addressed persistent cache directory ({@code
 * <cacheRoot>/<version>/<sha256>/helm_sdk.dll}) secured via exact NTFS owner SID ({@link
 * Files#getOwner}) so repeated JVM startups reuse the verified DLL instead of leaking ~94 MB temp
 * files on every run. On Linux/macOS, extracts into a private {@code 0700} directory under the
 * configured extract directory (or {@code java.io.tmpdir}) and immediately unlinks after {@code
 * dlopen}.
 */
public final class BundledNativeLibrary {
  /** System property allowing deployment-level extraction directory configuration. */
  public static final String EXTRACT_DIR_PROPERTY = "helm.sdk.native.extractDir";

  private static final int COPY_BUFFER_BYTES = 64 * 1024;

  private BundledNativeLibrary() {}

  /**
   * Detects the canonical target platform identifier ({@code <goos>-<goarch>}) and library
   * filename.
   *
   * @param osName JVM {@code os.name} property
   * @param osArch JVM {@code os.arch} property
   * @return resolved platform descriptor
   */
  public static Platform detectPlatform(String osName, String osArch) {
    String os = normalizeOs(osName);
    String arch = normalizeArch(osArch);
    String libName =
        switch (os) {
          case "linux" -> "libhelm_sdk.so";
          case "windows" -> "helm_sdk.dll";
          case "darwin" -> "libhelm_sdk.dylib";
          default -> throw new HelmException(HelmErrorCode.UNSUPPORTED_PLATFORM, "Unsupported OS.");
        };
    return new Platform(os, arch, os + "-" + arch, libName);
  }

  /**
   * Locates, verifies, extracts/caches, and opens the bundled native bridge for the current host.
   *
   * @param classLoader class loader for classpath discovery
   * @param options load options
   * @return verified native bridge
   */
  public static NativeBridge loadBundled(ClassLoader classLoader, HelmLoadOptions options) {
    Objects.requireNonNull(classLoader, "classLoader");
    Objects.requireNonNull(options, "options");
    Platform platform =
        detectPlatform(System.getProperty("os.name", ""), System.getProperty("os.arch", ""));
    CompanionNativeArtifact artifact =
        CompanionNativeArtifact.locate(
            classLoader, platform.id(), platform.libraryFileName(), options.allowEmbeddedLibrary());
    Path baseDir = resolveExtractBaseDirectory(options, platform.isWindows());
    if (platform.isWindows()) {
      return loadWindowsCached(artifact, baseDir, options);
    }
    return loadUnixEphemeral(artifact, baseDir, options);
  }

  static Path resolveExtractBaseDirectory(HelmLoadOptions options, boolean windows) {
    if (options.extractDirectory().isPresent()) {
      Path configured = options.extractDirectory().get();
      HostPath.requireAbsoluteHostPath(configured, "extractDirectory");
      return configured;
    }
    String sysProp = System.getProperty(EXTRACT_DIR_PROPERTY);
    if (sysProp != null && !sysProp.isBlank()) {
      Path configured = Path.of(sysProp.trim());
      HostPath.requireAbsoluteHostPath(configured, EXTRACT_DIR_PROPERTY);
      return configured;
    }
    if (windows) {
      String localAppData = System.getenv("LOCALAPPDATA");
      if (localAppData != null && !localAppData.isBlank()) {
        return Path.of(localAppData, "helm-sdk-java", "cache");
      }
      return Path.of(System.getProperty("java.io.tmpdir"), "helm-sdk-java-cache");
    }
    return Path.of(System.getProperty("java.io.tmpdir"));
  }

  /**
   * Content-addressed Windows cache: reuses an existing verified DLL with matching SHA-256 or
   * atomically populates a private owner-only cached copy.
   */
  static Path materializeWindowsCached(CompanionNativeArtifact artifact, Path cacheRoot) {
    Path targetDir =
        cacheRoot
            .resolve(sanitizePathSegment(artifact.version()))
            .resolve(artifact.expectedSha256());
    Path targetFile = targetDir.resolve(artifact.libraryFileName());
    try {
      Files.createDirectories(targetDir);
      restrictWindowsOwnerAcl(targetDir, true);
      if (Files.isRegularFile(targetFile)
          && !Files.isSymbolicLink(targetFile)
          && artifact.expectedSha256().equals(sha256File(targetFile))) {
        return targetFile;
      }
      Path staging = targetDir.resolve(artifact.libraryFileName() + ".tmp-" + UUID.randomUUID());
      try {
        extractAndVerify(artifact, staging);
        restrictWindowsOwnerAcl(staging, false);
        try {
          Files.move(
              staging,
              targetFile,
              StandardCopyOption.ATOMIC_MOVE,
              StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException moveEx) {
          // Another JVM process may already hold the identical verified DLL open; verify & reuse!
          if (Files.isRegularFile(targetFile)
              && !Files.isSymbolicLink(targetFile)
              && artifact.expectedSha256().equals(sha256File(targetFile))) {
            Files.deleteIfExists(staging);
            return targetFile;
          }
          Files.move(staging, targetFile, StandardCopyOption.REPLACE_EXISTING);
        }
        return targetFile;
      } finally {
        Files.deleteIfExists(staging);
      }
    } catch (HelmException ex) {
      throw ex;
    } catch (IOException ex) {
      throw new HelmException(
          HelmErrorCode.NATIVE_LOAD_ERROR,
          "Failed to prepare verified Windows native library cache.",
          ex);
    }
  }

  private static NativeBridge loadWindowsCached(
      CompanionNativeArtifact artifact, Path cacheRoot, HelmLoadOptions options) {
    Path cachedDll = materializeWindowsCached(artifact, cacheRoot);
    return NativeBridge.open(cachedDll, options.nativeCallExecutor().orElse(null));
  }

  private static NativeBridge loadUnixEphemeral(
      CompanionNativeArtifact artifact, Path extractRoot, HelmLoadOptions options) {
    Path tempDir = null;
    Path tempFile = null;
    try {
      Files.createDirectories(extractRoot);
      tempDir =
          Files.createTempDirectory(
              extractRoot,
              "helm-sdk-",
              PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
      tempFile = tempDir.resolve(artifact.libraryFileName());
      extractAndVerify(artifact, tempFile);
      Files.setPosixFilePermissions(tempFile, PosixFilePermissions.fromString("rwx------"));
      return NativeBridge.open(tempFile, options.nativeCallExecutor().orElse(null));
    } catch (HelmException ex) {
      throw ex;
    } catch (IOException ex) {
      throw new HelmException(
          HelmErrorCode.NATIVE_LOAD_ERROR,
          "Failed to extract native Helm library (check if extraction directory is mounted noexec).",
          ex);
    } finally {
      deleteQuietly(tempFile);
      deleteQuietly(tempDir);
    }
  }

  private static void extractAndVerify(CompanionNativeArtifact artifact, Path destination)
      throws IOException {
    MessageDigest md = sha256Digest();
    try (InputStream rawIn = artifact.openLibraryStream();
        DigestInputStream digestIn = new DigestInputStream(rawIn, md);
        OutputStream out =
            Files.newOutputStream(
                destination, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
      byte[] buffer = new byte[COPY_BUFFER_BYTES];
      int read;
      while ((read = digestIn.read(buffer)) >= 0) {
        out.write(buffer, 0, read);
      }
    }
    String actual = HexFormat.of().formatHex(md.digest());
    if (!artifact.expectedSha256().equals(actual)) {
      deleteQuietly(destination);
      throw new HelmException(
          HelmErrorCode.NATIVE_INTEGRITY_ERROR,
          "Extracted native library SHA-256 verification failed.");
    }
  }

  private static void restrictWindowsOwnerAcl(Path path, boolean isDirectory) {
    try {
      AclFileAttributeView aclView = Files.getFileAttributeView(path, AclFileAttributeView.class);
      if (aclView == null) {
        return;
      }
      // Always use Files.getOwner() (exact owner SID) instead of brittle user.name string lookup!
      UserPrincipal owner = Files.getOwner(path);
      AclEntry.Builder entry =
          AclEntry.newBuilder()
              .setType(AclEntryType.ALLOW)
              .setPrincipal(owner)
              .setPermissions(EnumSet.allOf(AclEntryPermission.class));
      if (isDirectory) {
        entry.setFlags(AclEntryFlag.FILE_INHERIT, AclEntryFlag.DIRECTORY_INHERIT);
      }
      aclView.setAcl(List.of(entry.build()));
    } catch (IOException | UnsupportedOperationException ignored) {
      // Non-NTFS or restricted filesystems gracefully fall back to directory default ACLs.
    }
  }

  static String sha256File(Path file) throws IOException {
    MessageDigest md = sha256Digest();
    try (InputStream in = Files.newInputStream(file)) {
      byte[] buf = new byte[COPY_BUFFER_BYTES];
      int n;
      while ((n = in.read(buf)) >= 0) {
        md.update(buf, 0, n);
      }
    }
    return HexFormat.of().formatHex(md.digest());
  }

  private static MessageDigest sha256Digest() {
    try {
      return MessageDigest.getInstance("SHA-256");
    } catch (NoSuchAlgorithmException ex) {
      throw new IllegalStateException("SHA-256 unavailable", ex);
    }
  }

  private static String sanitizePathSegment(String raw) {
    return raw.replaceAll("[^A-Za-z0-9._-]", "_");
  }

  private static void deleteQuietly(Path path) {
    if (path != null) {
      try {
        Files.deleteIfExists(path);
      } catch (IOException ignored) {
        // Best-effort cleanup on unlink.
      }
    }
  }

  private static String normalizeOs(String raw) {
    String lower = raw.toLowerCase(Locale.ROOT);
    if (lower.contains("linux")) {
      return "linux";
    }
    if (lower.contains("windows")) {
      return "windows";
    }
    if (lower.contains("mac") || lower.contains("darwin")) {
      return "darwin";
    }
    throw new HelmException(
        HelmErrorCode.UNSUPPORTED_PLATFORM, "Unsupported operating system: " + raw);
  }

  private static String normalizeArch(String raw) {
    String lower = raw.toLowerCase(Locale.ROOT);
    return switch (lower) {
      case "amd64", "x86_64", "x64" -> "amd64";
      case "aarch64", "arm64" -> "arm64";
      default ->
          throw new HelmException(
              HelmErrorCode.UNSUPPORTED_PLATFORM, "Unsupported CPU architecture: " + raw);
    };
  }

  /**
   * Canonical target platform descriptor.
   *
   * @param os normalized GOOS ({@code linux}, {@code windows}, {@code darwin})
   * @param arch normalized GOARCH ({@code amd64}, {@code arm64})
   * @param id combined identifier ({@code <os>-<arch>})
   * @param libraryFileName canonical shared library filename
   */
  public record Platform(String os, String arch, String id, String libraryFileName) {
    /**
     * Returns whether this platform is Windows.
     *
     * @return {@code true} on Windows
     */
    public boolean isWindows() {
      return "windows".equals(os);
    }
  }
}
