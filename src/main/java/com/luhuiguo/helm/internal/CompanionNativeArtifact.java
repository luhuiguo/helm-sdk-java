// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.internal;

import com.luhuiguo.helm.HelmErrorCode;
import com.luhuiguo.helm.HelmException;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.security.CodeSource;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Objects;
import java.util.Properties;

/**
 * Discovers and strictly verifies the platform companion native artifact on the classpath.
 *
 * <p>Supports ordinary separate classifier JARs, Spring Boot nested JARs ({@code jar:nested:} and
 * {@code jar:file:...!BOOT-INF/lib/}), and verified shaded/uber JARs when enabled. Always enforces
 * exact single local JAR origin across binary, SHA-256 sidecar, and {@code sdk.properties} marker,
 * exact core version and classifier match, and zero duplicate classpath candidates.
 */
public final class CompanionNativeArtifact {
  private static final String CORE_PROPS = "META-INF/helm-sdk/sdk.properties";
  private static final String EXPECTED_GROUP_ID = "com.luhuiguo.helm";
  private static final String EXPECTED_ARTIFACT_ID = "helm-sdk-java";

  private final String platform;
  private final String libraryFileName;
  private final String version;
  private final URL libraryUrl;
  private final String expectedSha256;

  private CompanionNativeArtifact(
      String platform,
      String libraryFileName,
      String version,
      URL libraryUrl,
      String expectedSha256) {
    this.platform = platform;
    this.libraryFileName = libraryFileName;
    this.version = version;
    this.libraryUrl = libraryUrl;
    this.expectedSha256 = expectedSha256;
  }

  /**
   * Locates and verifies the companion native artifact for {@code platform} and {@code
   * libraryFileName}.
   *
   * @param classLoader class loader used to resolve resources
   * @param platform canonical platform key (e.g. {@code linux-amd64})
   * @param libraryFileName canonical native library filename
   * @param allowEmbeddedLibrary whether Spring Boot nested JARs and shaded uber JARs are permitted
   * @return verified companion artifact descriptor
   */
  public static CompanionNativeArtifact locate(
      ClassLoader classLoader,
      String platform,
      String libraryFileName,
      boolean allowEmbeddedLibrary) {
    Objects.requireNonNull(classLoader, "classLoader");
    Objects.requireNonNull(platform, "platform");
    Objects.requireNonNull(libraryFileName, "libraryFileName");

    String coreVersion = readCoreVersion(classLoader);
    String prefix = "META-INF/helm-sdk/native/" + platform + "/";
    URL libUrl = singleResource(classLoader, prefix + libraryFileName, "native library");
    URL shaUrl = singleResource(classLoader, prefix + libraryFileName + ".sha256", "SHA-256");
    URL markerUrl = singleResource(classLoader, prefix + "sdk.properties", "companion metadata");

    String libOrigin = validateLocalJarOrigin(libUrl, allowEmbeddedLibrary);
    String shaOrigin = validateLocalJarOrigin(shaUrl, allowEmbeddedLibrary);
    String markerOrigin = validateLocalJarOrigin(markerUrl, allowEmbeddedLibrary);
    if (!libOrigin.equals(shaOrigin) || !libOrigin.equals(markerOrigin)) {
      throw new HelmException(
          HelmErrorCode.NATIVE_ARTIFACT_CONFLICT,
          "Native library, SHA-256 sidecar, and sdk.properties must originate from the same JAR.");
    }
    if (!allowEmbeddedLibrary && isCoreOrigin(libOrigin)) {
      throw new HelmException(
          HelmErrorCode.NATIVE_ARTIFACT_CONFLICT,
          "Embedded/shaded native library is disabled by HelmLoadOptions.");
    }

    verifyCompanionMarker(markerUrl, coreVersion, platform);
    String sha256 = readExpectedSha256(shaUrl);
    return new CompanionNativeArtifact(platform, libraryFileName, coreVersion, libUrl, sha256);
  }

  /**
   * Returns the canonical platform identifier.
   *
   * @return platform
   */
  public String platform() {
    return platform;
  }

  /**
   * Returns the library filename.
   *
   * @return filename
   */
  public String libraryFileName() {
    return libraryFileName;
  }

  /**
   * Returns the verified SDK version.
   *
   * @return version
   */
  public String version() {
    return version;
  }

  /**
   * Returns the expected lower-case 64-character SHA-256 digest.
   *
   * @return SHA-256 hex string
   */
  public String expectedSha256() {
    return expectedSha256;
  }

  /**
   * Opens a fresh stream to read the native library bytes.
   *
   * @return input stream
   * @throws IOException on I/O failure
   */
  public InputStream openLibraryStream() throws IOException {
    return openUncachedStream(libraryUrl);
  }

  private static InputStream openUncachedStream(URL url) throws IOException {
    URLConnection conn = url.openConnection();
    conn.setUseCaches(false);
    return conn.getInputStream();
  }

  static String validateLocalJarOrigin(URL resourceUrl, boolean allowEmbeddedLibrary) {
    String spec = resourceUrl.toExternalForm();
    if (!"jar".equalsIgnoreCase(resourceUrl.getProtocol())) {
      throw new HelmException(
          HelmErrorCode.NATIVE_ARTIFACT_CONFLICT,
          "Companion native artifacts must be packaged inside a local JAR (refused protocol: "
              + resourceUrl.getProtocol()
              + ").");
    }
    int bang = spec.lastIndexOf("!/");
    if (bang < 0) {
      throw new HelmException(
          HelmErrorCode.NATIVE_ARTIFACT_CONFLICT,
          "Malformed JAR resource URL for companion artifact.");
    }
    String container = spec.substring("jar:".length(), bang);
    if (container.startsWith("file:")) {
      boolean isNested = container.contains("!/");
      if (isNested && !allowEmbeddedLibrary) {
        throw new HelmException(
            HelmErrorCode.NATIVE_ARTIFACT_CONFLICT,
            "Nested JAR native loading is disabled by HelmLoadOptions.");
      }
      verifyLocalFileUri(isNested ? container.substring(0, container.indexOf("!/")) : container);
      return container;
    }
    if (container.startsWith("nested:")) {
      if (!allowEmbeddedLibrary) {
        throw new HelmException(
            HelmErrorCode.NATIVE_ARTIFACT_CONFLICT,
            "Spring Boot nested JAR native loading is disabled by HelmLoadOptions.");
      }
      int nestedSep = container.indexOf("/!");
      if (nestedSep < 0) {
        throw new HelmException(
            HelmErrorCode.NATIVE_ARTIFACT_CONFLICT,
            "Malformed nested JAR URL for companion artifact.");
      }
      String outerPath = container.substring("nested:".length(), nestedSep);
      if (outerPath.isBlank() || outerPath.contains("://")) {
        throw new HelmException(
            HelmErrorCode.NATIVE_ARTIFACT_CONFLICT, "Refused non-local nested JAR origin.");
      }
      return container;
    }
    throw new HelmException(
        HelmErrorCode.NATIVE_ARTIFACT_CONFLICT,
        "Refused non-local companion JAR container protocol.");
  }

  private static void verifyLocalFileUri(String fileUri) {
    try {
      URI uri = new URI(fileUri);
      if (!"file".equalsIgnoreCase(uri.getScheme())) {
        throw new HelmException(
            HelmErrorCode.NATIVE_ARTIFACT_CONFLICT, "Refused non-file companion JAR URI.");
      }
      if (uri.getAuthority() != null && !uri.getAuthority().isEmpty()) {
        throw new HelmException(
            HelmErrorCode.NATIVE_ARTIFACT_CONFLICT, "Refused remote/UNC companion JAR URI.");
      }
    } catch (URISyntaxException ex) {
      throw new HelmException(
          HelmErrorCode.NATIVE_ARTIFACT_CONFLICT, "Invalid local companion JAR URI.", ex);
    }
  }

  private static boolean isCoreOrigin(String jarOrigin) {
    CodeSource cs = CompanionNativeArtifact.class.getProtectionDomain().getCodeSource();
    if (cs == null || cs.getLocation() == null) {
      return false;
    }
    return jarOrigin.equals(cs.getLocation().toExternalForm());
  }

  private static URL singleResource(ClassLoader loader, String resourcePath, String label) {
    List<URL> found = new ArrayList<>();
    try {
      Enumeration<URL> urls = loader.getResources(resourcePath);
      while (urls.hasMoreElements()) {
        found.add(urls.nextElement());
      }
    } catch (IOException ex) {
      throw new HelmException(
          HelmErrorCode.NATIVE_LOAD_ERROR, "Failed to search classpath for " + label + ".", ex);
    }
    if (found.isEmpty()) {
      throw new HelmException(
          HelmErrorCode.NATIVE_ARTIFACT_MISSING,
          "Missing companion native artifact resource on classpath: " + resourcePath);
    }
    if (found.size() > 1) {
      throw new HelmException(
          HelmErrorCode.NATIVE_ARTIFACT_CONFLICT,
          "Ambiguous duplicate companion native artifact entries found for: " + resourcePath);
    }
    return found.get(0);
  }

  private static String readCoreVersion(ClassLoader loader) {
    URL propsUrl = singleResource(loader, CORE_PROPS, "core sdk.properties");
    Properties props = readProperties(propsUrl, "core sdk.properties");
    String groupId = props.getProperty("groupId", "").trim();
    String artifactId = props.getProperty("artifactId", "").trim();
    String version = props.getProperty("version", "").trim();
    if (!EXPECTED_GROUP_ID.equals(groupId)
        || !EXPECTED_ARTIFACT_ID.equals(artifactId)
        || version.isEmpty()
        || version.contains("${")) {
      throw new HelmException(
          HelmErrorCode.NATIVE_ARTIFACT_CONFLICT, "Invalid core META-INF/helm-sdk/sdk.properties.");
    }
    return version;
  }

  private static void verifyCompanionMarker(URL markerUrl, String coreVersion, String platform) {
    Properties props = readProperties(markerUrl, "companion sdk.properties");
    String groupId = props.getProperty("groupId", "").trim();
    String artifactId = props.getProperty("artifactId", "").trim();
    String version = props.getProperty("version", "").trim();
    String classifier = props.getProperty("classifier", "").trim();
    String expectedClassifier = "native-" + platform;
    if (!EXPECTED_GROUP_ID.equals(groupId)
        || !EXPECTED_ARTIFACT_ID.equals(artifactId)
        || !coreVersion.equals(version)
        || !expectedClassifier.equals(classifier)) {
      throw new HelmException(
          HelmErrorCode.NATIVE_ARTIFACT_CONFLICT,
          "Companion artifact metadata mismatch: expected "
              + coreVersion
              + " ("
              + expectedClassifier
              + "), got "
              + version
              + " ("
              + classifier
              + ").");
    }
  }

  private static Properties readProperties(URL url, String label) {
    Properties props = new Properties();
    try (InputStream in = openUncachedStream(url)) {
      props.load(in);
    } catch (IOException ex) {
      throw new HelmException(HelmErrorCode.NATIVE_LOAD_ERROR, "Could not read " + label + ".", ex);
    }
    return props;
  }

  private static String readExpectedSha256(URL shaUrl) {
    try (InputStream in = openUncachedStream(shaUrl)) {
      byte[] raw = in.readNBytes(128);
      if (in.read() != -1) {
        throw new HelmException(
            HelmErrorCode.NATIVE_INTEGRITY_ERROR, "Native SHA-256 sidecar is unexpectedly large.");
      }
      String text = new String(raw, StandardCharsets.US_ASCII).trim();
      if (!text.matches("[0-9a-f]{64}")) {
        throw new HelmException(
            HelmErrorCode.NATIVE_INTEGRITY_ERROR, "Malformed native SHA-256 sidecar digest.");
      }
      return text;
    } catch (IOException ex) {
      throw new HelmException(
          HelmErrorCode.NATIVE_LOAD_ERROR, "Could not read native SHA-256 sidecar.", ex);
    }
  }
}
