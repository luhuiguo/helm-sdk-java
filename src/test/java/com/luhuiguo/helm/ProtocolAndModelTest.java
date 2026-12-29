// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.luhuiguo.helm.chart.ManifestPatchRule;
import com.luhuiguo.helm.chart.ManifestPatchTarget;
import com.luhuiguo.helm.chart.PostRenderStrategy;
import com.luhuiguo.helm.chart.PostRenderer;
import com.luhuiguo.helm.chart.TemplateRequest;
import com.luhuiguo.helm.cluster.ClusterCapabilitiesResult;
import com.luhuiguo.helm.cluster.ClusterCompatibility;
import com.luhuiguo.helm.cluster.ClusterConnection;
import com.luhuiguo.helm.cluster.ClusterImpersonation;
import com.luhuiguo.helm.cluster.ClusterVersionInfo;
import com.luhuiguo.helm.cluster.StorageDriver;
import com.luhuiguo.helm.dependency.DependencyArtifact;
import com.luhuiguo.helm.internal.DefaultHelmClient;
import com.luhuiguo.helm.internal.HostPath;
import com.luhuiguo.helm.internal.NativeTransport;
import com.luhuiguo.helm.internal.Protocol;
import com.luhuiguo.helm.oci.OciRegistryConnection;
import com.luhuiguo.helm.release.GuardrailPolicy;
import com.luhuiguo.helm.release.InstallRequest;
import com.luhuiguo.helm.repository.RepositoryAuthentication;
import com.luhuiguo.helm.repository.RepositoryConnection;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class ProtocolAndModelTest {

  @Test
  void valuesInputIsImmutableAndRedacted() {
    ValuesInput values =
        ValuesInput.builder()
            .addYaml("secretToken: super-secret-value\n")
            .values(Map.of("replicaCount", 3, "nested", Map.of("key", "val")))
            .set("image.tag=1.2.3")
            .setString("version=001")
            .setJson("ports=[80,443]")
            .setLiteral("raw=a,b")
            .build();

    assertFalse(values.isEmpty());
    assertEquals(1, values.yamlDocuments().size());
    assertEquals(3, values.values().get("replicaCount"));
    assertEquals(List.of("image.tag=1.2.3"), values.overrides());
    assertEquals(List.of("version=001"), values.stringOverrides());
    assertEquals(List.of("ports=[80,443]"), values.jsonOverrides());
    assertEquals(List.of("raw=a,b"), values.literalOverrides());
    assertFalse(values.toString().contains("super-secret-value"));
    assertTrue(values.toString().contains("<redacted>"));

    ValuesInput equalCopy =
        ValuesInput.builder()
            .addYaml("secretToken: super-secret-value\n")
            .values(Map.of("replicaCount", 3, "nested", Map.of("key", "val")))
            .set("image.tag=1.2.3")
            .setString("version=001")
            .setJson("ports=[80,443]")
            .setLiteral("raw=a,b")
            .build();
    assertEquals(values, equalCopy);
    assertEquals(values.hashCode(), equalCopy.hashCode());
  }

  @Test
  void connectionValueObjectsSupportEqualityAndRedaction() {
    ClusterConnection c1 =
        ClusterConnection.builder(URI.create("https://api.example.com:6443/k8s/clusters/c-1"))
            .useSystemTrustStore(true)
            .bearerToken("tok-secret-123")
            .storageDriver(StorageDriver.CONFIGMAP)
            .timeout(Duration.ofSeconds(15))
            .build();
    ClusterConnection c2 =
        ClusterConnection.builder(URI.create("https://api.example.com:6443/k8s/clusters/c-1"))
            .useSystemTrustStore(true)
            .bearerToken("tok-secret-123")
            .storageDriver(StorageDriver.CONFIGMAP)
            .timeout(Duration.ofSeconds(15))
            .build();
    assertEquals(c1, c2);
    assertEquals(c1.hashCode(), c2.hashCode());
    assertFalse(c1.toString().contains("tok-secret-123"));

    RepositoryConnection r1 =
        RepositoryConnection.builder(URI.create("https://charts.example.com/repo"))
            .authentication(RepositoryAuthentication.basic("alice", "pw-secret"))
            .addAllowedArtifactOrigin(URI.create("https://cdn.example.com"))
            .build();
    RepositoryConnection r2 =
        RepositoryConnection.builder(URI.create("https://charts.example.com/repo"))
            .authentication(RepositoryAuthentication.basic("alice", "pw-secret"))
            .addAllowedArtifactOrigin(URI.create("https://cdn.example.com"))
            .build();
    assertEquals(r1, r2);
    assertEquals(r1.hashCode(), r2.hashCode());
    assertFalse(r1.toString().contains("pw-secret"));

    OciRegistryConnection o1 =
        OciRegistryConnection.builder(URI.create("https://gcr.io"), "org/charts/app")
            .authRealm(URI.create("https://gcr.io/v2/token"))
            .authentication(RepositoryAuthentication.bearer("oci-secret"))
            .build();
    OciRegistryConnection o2 =
        OciRegistryConnection.builder(URI.create("https://gcr.io"), "org/charts/app")
            .authRealm(URI.create("https://gcr.io/v2/token"))
            .authentication(RepositoryAuthentication.bearer("oci-secret"))
            .build();
    assertEquals(o1, o2);
    assertEquals(o1.hashCode(), o2.hashCode());
    assertFalse(o1.toString().contains("oci-secret"));
  }

  @Test
  void packageResultZeroCopyLengthAndInMemoryChartSource() throws Exception {
    byte[] bytes = new byte[] {1, 2, 3, 4};
    String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    PackageResult pkg = new PackageResult("demo-1.0.0.tgz", bytes, sha);
    bytes[0] = 99;
    assertEquals(4, pkg.archiveLength());
    assertArrayEquals(new byte[] {1, 2, 3, 4}, pkg.archive());

    ChartSource src = ChartSource.fromPackage(pkg);
    assertEquals(ChartSource.Kind.ARCHIVE_BYTES, src.kind());
    assertEquals(sha, src.sha256().orElseThrow());
    assertArrayEquals(new byte[] {1, 2, 3, 4}, src.archiveBytes().orElseThrow());
  }

  @Test
  void protocolZeroesRequestPayloadAndMapsStructuredErrors() {
    AtomicReference<byte[]> capturedRef = new AtomicReference<>();
    NativeTransport mockTransport =
        (reqBytes, callId, token) -> {
          capturedRef.set(reqBytes);
          String json = new String(reqBytes, StandardCharsets.UTF_8);
          assertTrue(json.contains("\"operation\":\"template\""));
          assertTrue(json.contains("\"callId\":" + callId));
          return ("{\"ok\":false,\"error\":{\"code\":\"RENDER_ERROR\",\"message\":\"Template failed\","
                  + "\"mutationOutcome\":\"NOT_ATTEMPTED\",\"httpStatus\":422,\"k8sReason\":\"Invalid\","
                  + "\"details\":{\"template\":\"demo/templates/cm.yaml\",\"line\":\"12\"}}}")
              .getBytes(StandardCharsets.UTF_8);
        };

    HelmClient client = new DefaultHelmClient(mockTransport);
    HelmException ex =
        assertThrows(
            HelmException.class,
            () ->
                client
                    .charts()
                    .template(
                        TemplateRequest.builder(
                                ChartSource.archive(new byte[] {1, 2, 3}), "demo", "default")
                            .valuesYaml("secret: sensitive-token-xyz\n")
                            .build()));

    assertEquals(HelmErrorCode.RENDER_ERROR, ex.errorCode());
    assertEquals("RENDER_ERROR", ex.code());
    assertEquals(MutationOutcome.NOT_ATTEMPTED, ex.mutationOutcome().orElseThrow());
    assertEquals(422, ex.httpStatus().orElseThrow());
    assertEquals("Invalid", ex.k8sReason().orElseThrow());
    assertEquals("demo/templates/cm.yaml", ex.details().get("template"));
    assertEquals("12", ex.details().get("line"));

    // Verify Protocol zeroed the serialized UTF-8 byte array in finally!
    byte[] raw = capturedRef.get();
    for (byte b : raw) {
      assertEquals(0, b, "Protocol must zero serialized request JSON bytes after dispatch");
    }
  }

  @Test
  void protocolMapsUnknownFutureErrorCodeGracefully() {
    NativeTransport mockTransport =
        (reqBytes, callId, token) ->
            "{\"ok\":false,\"error\":{\"code\":\"FUTURE_CODE_V9\",\"message\":\"New error\"}}"
                .getBytes(StandardCharsets.UTF_8);
    HelmException ex =
        assertThrows(
            HelmException.class, () -> Protocol.call(mockTransport, "version", null, null));
    assertEquals(HelmErrorCode.UNKNOWN, ex.errorCode());
    assertEquals("FUTURE_CODE_V9", ex.code());
  }

  @Test
  void cancelTokenTriggersBoundCallbackImmediatelyWhenPreCancelled() {
    CancelToken token = new CancelToken();
    assertFalse(token.isCancelled());
    token.cancel();
    assertTrue(token.isCancelled());
    AtomicBoolean fired = new AtomicBoolean(false);
    token.bind(() -> fired.set(true));
    assertTrue(fired.get());
  }

  @Test
  void guardrailPolicyPresetsAreConfiguredProperly() {
    GuardrailPolicy cm = GuardrailPolicy.namedConfigMapsOnly();
    assertEquals(List.of("v1/ConfigMap"), cm.allowedKinds());
    assertTrue(cm.disallowHooks());
    assertTrue(cm.disallowCrds());
    assertFalse(cm.requireSupportedKubeVersion());

    GuardrailPolicy app = GuardrailPolicy.strictApplicationProfile();
    assertFalse(app.requireSupportedKubeVersion());
    assertTrue(app.disallowExternalServiceExposure());
    assertTrue(app.disallowCrds());
    assertNotEquals(cm, app);

    GuardrailPolicy versionGated =
        GuardrailPolicy.builder().requireSupportedKubeVersion(true).build();
    assertTrue(versionGated.requireSupportedKubeVersion());
  }

  @Test
  void clusterVersionInfoDecodesCompatibilityAndServerWarnings() {
    ClusterConnection conn =
        ClusterConnection.builder(URI.create("https://api.example.com:6443"))
            .useSystemTrustStore(true)
            .bearerToken("tok")
            .build();

    HelmClient warnClient =
        new DefaultHelmClient((reqBytes, callId, token) ->
            ("{\"ok\":true,\"result\":{\"cluster\":{"
                    + "\"compatibility\":\"OUTSIDE_SUPPORTED_RANGE\","
                    + "\"serverVersion\":\"v1.26.15\","
                    + "\"major\":\"1\",\"minor\":\"26\","
                    + "\"compatibilityWarning\":\"Cluster v1.26.15 is older than 1.34-1.37.\","
                    + "\"serverWarnings\":[\"policy/v1beta1 deprecated\",\"unknown field\"]"
                    + "},\"apiVersions\":[\"v1\"]}}")
                .getBytes(StandardCharsets.UTF_8));

    ClusterCapabilitiesResult warnCaps = warnClient.clusterCapabilities(conn);
    ClusterVersionInfo info = warnCaps.cluster();
    assertEquals(ClusterCompatibility.OUTSIDE_SUPPORTED_RANGE, info.compatibility());
    assertFalse(info.isWithinSupportedRange());
    assertEquals(
        "Cluster v1.26.15 is older than 1.34-1.37.", info.compatibilityWarning().orElseThrow());
    assertEquals(List.of("policy/v1beta1 deprecated", "unknown field"), info.serverWarnings());
    assertEquals(
        List.of(
            "Cluster v1.26.15 is older than 1.34-1.37.",
            "policy/v1beta1 deprecated",
            "unknown field"),
        info.allWarnings());

    HelmClient cleanClient =
        new DefaultHelmClient((reqBytes, callId, token) ->
            ("{\"ok\":true,\"result\":{\"cluster\":{"
                    + "\"compatibility\":\"WITHIN_SUPPORTED_RANGE\","
                    + "\"serverVersion\":\"v1.35.0\",\"major\":\"1\",\"minor\":\"35\""
                    + "},\"apiVersions\":[\"v1\"]}}")
                .getBytes(StandardCharsets.UTF_8));
    ClusterVersionInfo clean = cleanClient.clusterCapabilities(conn).cluster();
    assertTrue(clean.isWithinSupportedRange());
    assertTrue(clean.compatibilityWarning().isEmpty());
    assertTrue(clean.serverWarnings().isEmpty());
    assertTrue(clean.allWarnings().isEmpty());
  }

  @Test
  void validatesSqlStorageImpersonationPostRendererGeneratedInstallAndFileDepModels(
      @TempDir Path tempDir) {
    ClusterImpersonation imp =
        ClusterImpersonation.builder("alice")
            .uid("u-1")
            .addGroup("devs")
            .putExtra("tenant", List.of("t1"))
            .build();
    ClusterConnection sqlConn =
        ClusterConnection.builder(URI.create("https://api.example.com:6443"))
            .useSystemTrustStore(true)
            .bearerToken("tok")
            .sqlStorage("postgres://user:super-secret-dsn@db.internal:5432/helm")
            .impersonation(imp)
            .build();
    assertEquals(StorageDriver.SQL, sqlConn.storageDriver());
    assertTrue(sqlConn.sqlConnectionString().isPresent());
    assertEquals(imp, sqlConn.impersonation().orElseThrow());
    assertFalse(sqlConn.toString().contains("super-secret-dsn"));

    // SQL without DSN fails validation cleanly
    assertThrows(
        IllegalArgumentException.class,
        () ->
            ClusterConnection.builder(URI.create("https://api.example.com:6443"))
                .useSystemTrustStore(true)
                .bearerToken("tok")
                .storageDriver(StorageDriver.SQL)
                .build());

    PostRenderer pr =
        PostRenderer.builder()
            .strategy(PostRenderStrategy.NO_HOOKS)
            .addLabel("env", "prod")
            .addAnnotation("a", "b")
            .addPodTemplateLabel("pod", "yes")
            .addPodTemplateAnnotation("pa", "pv")
            .imageRegistryPrefix("mirror.internal")
            .addImageRewrite("docker.io/", "mirror.internal/")
            .addMergePatch(new ManifestPatchRule(ManifestPatchTarget.ofKind("Deployment"), "{}"))
            .addJsonPatch(ManifestPatchRule.forAll("[]"))
            .build();
    assertEquals(PostRenderStrategy.NO_HOOKS, pr.strategy());
    assertEquals(Map.of("env", "prod"), pr.labels());

    ChartSource mem = ChartSource.archive(new byte[] {1, 2, 3});
    InstallRequest genReq =
        InstallRequest.builderWithGeneratedName("sandbox", mem).replace(true).build();
    assertTrue(genReq.generateName());
    assertTrue(genReq.release().isEmpty());
    assertTrue(genReq.replace());

    InstallRequest tplReq =
        InstallRequest.builderWithNameTemplate("sandbox", "app-{{randAlpha 4}}", mem).build();
    assertEquals("app-{{randAlpha 4}}", tplReq.nameTemplate().orElseThrow());

    // DIRECTORY dependency allowed only with file:// URL
    ChartSource dirSource = ChartSource.directory(tempDir);
    assertThrows(IllegalArgumentException.class, () -> DependencyArtifact.of(dirSource));
    DependencyArtifact fileDep = DependencyArtifact.of(dirSource, "file://../sub");
    assertEquals("file://../sub", fileDep.repository().orElseThrow());
  }

  @Test
  void hostPathRejectsRelativeAndZipFileSystem(@TempDir Path tempDir) throws IOException {
    assertThrows(
        IllegalArgumentException.class,
        () -> HostPath.requireAbsoluteHostPath(Path.of("relative/path"), "p"));

    Path zip = tempDir.resolve("test.zip");
    try (ZipOutputStream out = new ZipOutputStream(java.nio.file.Files.newOutputStream(zip))) {
      out.putNextEntry(new ZipEntry("entry.txt"));
      out.write("hi".getBytes(StandardCharsets.UTF_8));
      out.closeEntry();
    }
    try (FileSystem fs = FileSystems.newFileSystem(zip)) {
      Path zipEntry = fs.getPath("/entry.txt");
      assertThrows(
          IllegalArgumentException.class,
          () -> HostPath.requireAbsoluteHostPath(zipEntry, "zipEntry"));
    }
  }
}
