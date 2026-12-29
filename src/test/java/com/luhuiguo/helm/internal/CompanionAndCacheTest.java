// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.luhuiguo.helm.HelmErrorCode;
import com.luhuiguo.helm.HelmException;
import com.luhuiguo.helm.HelmLoadOptions;
import java.io.IOException;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Verifies companion JAR origin checks (ordinary JAR, Spring Boot nested JARs, shaded uber JARs,
 * duplicate/mixed/version/tamper rejection) and Windows content-addressed DLL caching.
 */
final class CompanionAndCacheTest {

  private static String sha256(byte[] data) throws Exception {
    return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
  }

  private static Path writeCoreJar(Path path, String version) throws IOException {
    try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(path))) {
      out.putNextEntry(new ZipEntry("META-INF/helm-sdk/sdk.properties"));
      out.write(
          ("groupId=com.luhuiguo.helm\nartifactId=helm-sdk-java\nversion=" + version + "\n")
              .getBytes(StandardCharsets.US_ASCII));
      out.closeEntry();
    }
    return path;
  }

  private static Path writeCompanionJar(
      Path path,
      String platform,
      String libName,
      String version,
      byte[] payload,
      String shaOverride)
      throws Exception {
    String prefix = "META-INF/helm-sdk/native/" + platform + "/";
    String sha = shaOverride != null ? shaOverride : sha256(payload);
    try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(path))) {
      out.putNextEntry(new ZipEntry(prefix + libName));
      out.write(payload);
      out.closeEntry();
      out.putNextEntry(new ZipEntry(prefix + libName + ".sha256"));
      out.write((sha + "\n").getBytes(StandardCharsets.US_ASCII));
      out.closeEntry();
      out.putNextEntry(new ZipEntry(prefix + "sdk.properties"));
      out.write(
          ("groupId=com.luhuiguo.helm\nartifactId=helm-sdk-java\nversion="
                  + version
                  + "\nclassifier=native-"
                  + platform
                  + "\n")
              .getBytes(StandardCharsets.US_ASCII));
      out.closeEntry();
    }
    return path;
  }

  @Test
  void locatesValidCompanionAndReusesWindowsContentAddressedCache(@TempDir Path tempDir)
      throws Exception {
    byte[] payload = "synthetic-dll-bytes-v1".getBytes(StandardCharsets.UTF_8);
    Path coreJar = writeCoreJar(tempDir.resolve("core.jar"), "0.1.0-SNAPSHOT");
    Path compJar =
        writeCompanionJar(
            tempDir.resolve("native-windows-amd64.jar"),
            "windows-amd64",
            "helm_sdk.dll",
            "0.1.0-SNAPSHOT",
            payload,
            null);

    try (URLClassLoader loader =
        new URLClassLoader(new URL[] {coreJar.toUri().toURL(), compJar.toUri().toURL()}, null)) {
      CompanionNativeArtifact artifact =
          CompanionNativeArtifact.locate(loader, "windows-amd64", "helm_sdk.dll", true);
      assertEquals(sha256(payload), artifact.expectedSha256());

      Path cacheRoot = tempDir.resolve("win-cache");
      Path first = BundledNativeLibrary.materializeWindowsCached(artifact, cacheRoot);
      assertTrue(Files.isRegularFile(first));
      assertEquals(sha256(payload), BundledNativeLibrary.sha256File(first));

      // Second materialization reuses the exact same content-addressed file (zero leak!).
      Path second = BundledNativeLibrary.materializeWindowsCached(artifact, cacheRoot);
      assertEquals(first, second);
      try (var stream = Files.list(first.getParent())) {
        assertEquals(1L, stream.count());
      }

      // Tampering with the cached file triggers verified re-extraction.
      Files.writeString(first, "corrupted");
      Path repaired = BundledNativeLibrary.materializeWindowsCached(artifact, cacheRoot);
      assertEquals(first, repaired);
      assertEquals(sha256(payload), BundledNativeLibrary.sha256File(repaired));
    }
  }

  @Test
  void rejectsDuplicatesVersionMismatchAndTamperedSha(@TempDir Path tempDir) throws Exception {
    byte[] payload = "lib-bytes".getBytes(StandardCharsets.UTF_8);
    Path coreJar = writeCoreJar(tempDir.resolve("core.jar"), "0.1.0");
    Path good =
        writeCompanionJar(
            tempDir.resolve("c1.jar"), "linux-amd64", "libhelm_sdk.so", "0.1.0", payload, null);
    Path dup =
        writeCompanionJar(
            tempDir.resolve("c2.jar"), "linux-amd64", "libhelm_sdk.so", "0.1.0", payload, null);

    try (URLClassLoader loader =
        new URLClassLoader(
            new URL[] {coreJar.toUri().toURL(), good.toUri().toURL(), dup.toUri().toURL()}, null)) {
      HelmException ex =
          assertThrows(
              HelmException.class,
              () -> CompanionNativeArtifact.locate(loader, "linux-amd64", "libhelm_sdk.so", true));
      assertEquals(HelmErrorCode.NATIVE_ARTIFACT_CONFLICT, ex.errorCode());
    }

    Path wrongVer =
        writeCompanionJar(
            tempDir.resolve("wrong-ver.jar"),
            "linux-amd64",
            "libhelm_sdk.so",
            "0.2.0",
            payload,
            null);
    try (URLClassLoader loader =
        new URLClassLoader(new URL[] {coreJar.toUri().toURL(), wrongVer.toUri().toURL()}, null)) {
      HelmException ex =
          assertThrows(
              HelmException.class,
              () -> CompanionNativeArtifact.locate(loader, "linux-amd64", "libhelm_sdk.so", true));
      assertEquals(HelmErrorCode.NATIVE_ARTIFACT_CONFLICT, ex.errorCode());
    }

    Path badSha =
        writeCompanionJar(
            tempDir.resolve("bad-sha.jar"),
            "windows-amd64",
            "helm_sdk.dll",
            "0.1.0",
            payload,
            "0".repeat(64));
    try (URLClassLoader loader =
        new URLClassLoader(new URL[] {coreJar.toUri().toURL(), badSha.toUri().toURL()}, null)) {
      CompanionNativeArtifact artifact =
          CompanionNativeArtifact.locate(loader, "windows-amd64", "helm_sdk.dll", true);
      HelmException ex =
          assertThrows(
              HelmException.class,
              () ->
                  BundledNativeLibrary.materializeWindowsCached(
                      artifact, tempDir.resolve("cache2")));
      assertEquals(HelmErrorCode.NATIVE_INTEGRITY_ERROR, ex.errorCode());
    }
  }

  @Test
  void supportsSpringBootNestedJarOriginsWhenAllowedAndRejectsRemoteUrls() throws Exception {
    URL boot2 =
        URI.create(
                "jar:file:/opt/app/service.jar!/BOOT-INF/lib/helm-sdk-java-0.1.0-native-linux-amd64.jar!/META-INF/helm-sdk/native/linux-amd64/libhelm_sdk.so")
            .toURL();
    String origin2 = CompanionNativeArtifact.validateLocalJarOrigin(boot2, true);
    assertTrue(origin2.contains("BOOT-INF/lib/"));
    assertThrows(
        HelmException.class, () -> CompanionNativeArtifact.validateLocalJarOrigin(boot2, false));

    URL remote =
        URI.create(
                "jar:https://evil.example.com/lib.jar!/META-INF/helm-sdk/native/linux-amd64/libhelm_sdk.so")
            .toURL();
    assertThrows(
        HelmException.class, () -> CompanionNativeArtifact.validateLocalJarOrigin(remote, true));

    URL looseFile = URI.create("file:/tmp/libhelm_sdk.so").toURL();
    assertThrows(
        HelmException.class, () -> CompanionNativeArtifact.validateLocalJarOrigin(looseFile, true));
  }

  @Test
  void detectsAllSixPlatformsAndResolvesExtractDirectory(@TempDir Path tempDir) {
    assertEquals("linux-amd64", BundledNativeLibrary.detectPlatform("Linux", "amd64").id());
    assertEquals("linux-arm64", BundledNativeLibrary.detectPlatform("Linux", "aarch64").id());
    assertEquals("windows-amd64", BundledNativeLibrary.detectPlatform("Windows 11", "x86_64").id());
    assertEquals("windows-arm64", BundledNativeLibrary.detectPlatform("Windows 11", "arm64").id());
    assertEquals("darwin-amd64", BundledNativeLibrary.detectPlatform("Mac OS X", "x86_64").id());
    assertEquals("darwin-arm64", BundledNativeLibrary.detectPlatform("Mac OS X", "aarch64").id());

    HelmException badOs =
        assertThrows(
            HelmException.class, () -> BundledNativeLibrary.detectPlatform("Solaris", "amd64"));
    assertEquals(HelmErrorCode.UNSUPPORTED_PLATFORM, badOs.errorCode());

    Path customDir = tempDir.resolve("custom-exec");
    HelmLoadOptions opts = HelmLoadOptions.builder().extractDirectory(customDir).build();
    assertEquals(customDir, BundledNativeLibrary.resolveExtractBaseDirectory(opts, false));
  }
}
