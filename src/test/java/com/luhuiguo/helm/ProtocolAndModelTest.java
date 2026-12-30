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
import com.luhuiguo.helm.chart.ShowRequest;
import com.luhuiguo.helm.chart.ShowResult;
import com.luhuiguo.helm.chart.ShowSection;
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
import com.luhuiguo.helm.oci.ListOciReferrersRequest;
import com.luhuiguo.helm.oci.OciChartDescriptor;
import com.luhuiguo.helm.oci.OciReferrerListResult;
import com.luhuiguo.helm.oci.OciRegistryConnection;
import com.luhuiguo.helm.oci.PullOciArtifactResult;
import com.luhuiguo.helm.oci.PushOciArtifactRequest;
import com.luhuiguo.helm.oci.PushOciArtifactResult;
import com.luhuiguo.helm.oci.PushOciChartRequest;
import com.luhuiguo.helm.provenance.VerifyProvenanceResult;
import com.luhuiguo.helm.release.DryRunStrategy;
import com.luhuiguo.helm.release.GuardrailPolicy;
import com.luhuiguo.helm.release.InstallPreviewRequest;
import com.luhuiguo.helm.release.InstallRequest;
import com.luhuiguo.helm.release.InstallResult;
import com.luhuiguo.helm.release.ReleaseRef;
import com.luhuiguo.helm.release.ReleaseStatus;
import com.luhuiguo.helm.release.ReleaseSummary;
import com.luhuiguo.helm.release.ReleaseValuesMode;
import com.luhuiguo.helm.release.RollbackRequest;
import com.luhuiguo.helm.release.ServerSideUpgradePreviewRequest;
import com.luhuiguo.helm.release.ServerSideUpgradeRequest;
import com.luhuiguo.helm.release.ServerSideUpgradeResult;
import com.luhuiguo.helm.release.UpgradePreviewRequest;
import com.luhuiguo.helm.release.UpgradeRequest;
import com.luhuiguo.helm.release.UpgradeResult;
import com.luhuiguo.helm.repository.RepositoryAuthentication;
import com.luhuiguo.helm.repository.RepositoryConnection;
import com.luhuiguo.helm.repository.SearchRepositoryChartsRequest;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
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
        assertThrows(HelmException.class, () -> new DefaultHelmClient(mockTransport).version());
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

  @Test
  void validatesV011OciAnnotationsReferrersMtlsGuardrailsValuesAndCancelToken(@TempDir Path tmp)
      throws IOException {
    ChartSource mem = ChartSource.archive(new byte[] {1, 2, 3});
    String subjectDigest =
        "sha256:0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    // WS-1: PushOciChartRequest annotations, creationTime, immutable title/version rejection
    Instant ts = Instant.parse("2026-12-30T00:00:00Z");
    PushOciChartRequest pushChartReq =
        PushOciChartRequest.builder(mem)
            .addAnnotation("org.opencontainers.image.revision", "deadbeef")
            .creationTime(ts)
            .build();
    assertEquals("deadbeef", pushChartReq.annotations().get("org.opencontainers.image.revision"));
    assertEquals(ts, pushChartReq.creationTime().orElseThrow());
    assertThrows(
        IllegalArgumentException.class,
        () ->
            PushOciChartRequest.builder(mem)
                .addAnnotation("org.opencontainers.image.title", "spoofed")
                .build());
    assertThrows(
        IllegalArgumentException.class,
        () ->
            PushOciChartRequest.builder(mem)
                .addAnnotation("org.opencontainers.image.version", "9.9.9")
                .build());

    // Source-compatible 12-arg OciChartDescriptor constructor
    OciChartDescriptor legacyDesc =
        new OciChartDescriptor(
            "1.0.0",
            subjectDigest,
            subjectDigest,
            subjectDigest,
            "a".repeat(64),
            12L,
            "demo",
            "1.0.0",
            Optional.empty(),
            Optional.empty(),
            false,
            Optional.empty());
    assertTrue(legacyDesc.annotations().isEmpty());

    // WS-3: GuardrailPolicy forbidden annotation/label patterns
    GuardrailPolicy gp =
        GuardrailPolicy.builder()
            .addForbiddenAnnotationKey("argocd.argoproj.io/*")
            .addForbiddenLabelKey("fleet.cattle.io/*")
            .build();
    assertEquals(List.of("argocd.argoproj.io/*"), gp.forbiddenAnnotationKeys());
    assertEquals(List.of("fleet.cattle.io/*"), gp.forbiddenLabelKeys());
    assertThrows(
        IllegalArgumentException.class,
        () -> GuardrailPolicy.builder().addForbiddenAnnotationKey("*").build());
    assertThrows(
        IllegalArgumentException.class,
        () -> GuardrailPolicy.builder().addForbiddenLabelKey("a*b").build());

    // WS-5: Tagless referrer push + backward-compat constructors
    PushOciArtifactRequest taglessRef =
        PushOciArtifactRequest.builderForSubject(
                subjectDigest, "application/vnd.spdx+json", "{}".getBytes(StandardCharsets.UTF_8))
            .addAnnotation("tool", "syft")
            .build();
    assertEquals("", taglessRef.tag());
    assertEquals(subjectDigest, taglessRef.subjectDigest().orElseThrow());
    PushOciArtifactResult legacyArtRes =
        new PushOciArtifactResult("PUBLISHED", "v1", subjectDigest, "t", "m", "a".repeat(64), 2L);
    assertTrue(legacyArtRes.subjectDigest().isEmpty());
    PullOciArtifactResult legacyPullRes =
        new PullOciArtifactResult(
            "v1", subjectDigest, "t", "m", new byte[] {1}, "a".repeat(64), 1L, Map.of());
    assertTrue(legacyPullRes.subjectDigest().isEmpty());

    // WS-6: Repo & OCI mTLS + insecureSkipVerify + key redaction
    RepositoryConnection mtlsRepo =
        RepositoryConnection.builder(URI.create("https://repo.example.com"))
            .clientCertificate("CERT-PEM", "PRIVATE-KEY-SECRET")
            .insecureSkipVerify(true)
            .build();
    assertTrue(mtlsRepo.insecureSkipVerify());
    assertEquals("CERT-PEM", mtlsRepo.clientCertificatePem().orElseThrow());
    assertFalse(mtlsRepo.toString().contains("PRIVATE-KEY-SECRET"));

    OciRegistryConnection mtlsOci =
        OciRegistryConnection.builder(URI.create("https://oci.example.com"), "org/app")
            .clientCertificate("CERT-PEM", "OCI-KEY-SECRET")
            .insecureSkipVerify(true)
            .build();
    assertTrue(mtlsOci.insecureSkipVerify());
    assertFalse(mtlsOci.toString().contains("OCI-KEY-SECRET"));

    // WS-7: hideSecret requires dry-run; fieldManager; notes backward-compat constructors
    ReleaseRef ref = ReleaseRef.of("prod", "demo");
    assertThrows(
        IllegalArgumentException.class,
        () -> InstallRequest.builder(ref, mem).hideSecret(true).build());
    assertThrows(
        IllegalArgumentException.class,
        () -> UpgradeRequest.builder(ref, mem).hideSecret(true).build());
    InstallRequest dryInst =
        InstallRequest.builder(ref, mem)
            .fieldManager("my-mgr")
            .dryRunStrategy(DryRunStrategy.SERVER)
            .hideSecret(true)
            .build();
    assertEquals("my-mgr", dryInst.fieldManager().orElseThrow());
    assertTrue(dryInst.hideSecret());
    assertEquals(
        "rb-mgr",
        RollbackRequest.builder(ref, 1)
            .fieldManager("rb-mgr")
            .build()
            .fieldManager()
            .orElseThrow());
    assertTrue(TemplateRequest.builder(mem, "demo", "prod").skipTests(true).build().skipTests());

    ClusterVersionInfo cv =
        new ClusterVersionInfo(
            ClusterCompatibility.WITHIN_SUPPORTED_RANGE,
            Optional.of("v1.35.0"),
            Optional.of("1"),
            Optional.of("35"),
            Optional.empty(),
            List.of());
    ReleaseSummary rs =
        new ReleaseSummary(
            "demo",
            "prod",
            1,
            ReleaseStatus.DEPLOYED,
            "chart",
            "1.0.0",
            Optional.empty(),
            Optional.empty(),
            com.luhuiguo.helm.release.ApplyMethod.SERVER_SIDE,
            Optional.empty(),
            Optional.empty(),
            Optional.empty(),
            Map.of());
    InstallResult instWithNotes =
        new InstallResult(
            cv, rs, Optional.empty(), "a".repeat(64), List.of(), Optional.of("TOP-SECRET-NOTE"));
    assertFalse(instWithNotes.toString().contains("TOP-SECRET-NOTE"));
    assertTrue(instWithNotes.toString().contains("hasNotes=true"));
    InstallResult instNoNotes =
        new InstallResult(cv, rs, Optional.empty(), "a".repeat(64), List.of());
    assertTrue(instNoNotes.notes().isEmpty());
    assertTrue(instNoNotes.toString().contains("hasNotes=false"));

    UpgradeResult upgWithNotes =
        new UpgradeResult(
            cv,
            Optional.empty(),
            rs,
            Optional.empty(),
            "a".repeat(64),
            List.of(),
            Optional.of("TOP-SECRET-UPG-NOTE"));
    assertFalse(upgWithNotes.toString().contains("TOP-SECRET-UPG-NOTE"));
    assertTrue(upgWithNotes.toString().contains("hasNotes=true"));
    assertTrue(
        new UpgradeResult(cv, Optional.empty(), rs, Optional.empty(), "a".repeat(64), List.of())
            .notes()
            .isEmpty());

    ServerSideUpgradeResult ssaWithNotes =
        new ServerSideUpgradeResult(
            cv,
            rs,
            rs,
            "a".repeat(64),
            "b".repeat(64),
            Optional.empty(),
            "helm",
            List.of(),
            Optional.of("TOP-SECRET-SSA-NOTE"));
    assertFalse(ssaWithNotes.toString().contains("TOP-SECRET-SSA-NOTE"));
    assertTrue(ssaWithNotes.toString().contains("hasNotes=true"));
    assertTrue(
        new ServerSideUpgradeResult(
                cv, rs, rs, "a".repeat(64), "b".repeat(64), Optional.empty(), "helm", List.of())
            .notes()
            .isEmpty());
    assertTrue(
        new VerifyProvenanceResult(
                true, "a.tgz", "a", "1.0.0", "a".repeat(64), "b".repeat(64), "P", "S")
            .signerIdentities()
            .isEmpty());

    // WS-2: Preview & SSA builder options
    ServerSideUpgradePreviewRequest ssaPrev =
        ServerSideUpgradePreviewRequest.builder(ref, mem)
            .disableHooks(true)
            .skipCrds(true)
            .skipSchemaValidation(true)
            .subNotes(true)
            .enableDns(true)
            .build();
    assertTrue(ssaPrev.disableHooks() && ssaPrev.skipCrds() && ssaPrev.subNotes());
    ServerSideUpgradeRequest ssaExec =
        ServerSideUpgradeRequest.builder(ssaPrev, "a".repeat(64))
            .rollbackOnFailure(true)
            .cleanupOnFail(true)
            .build();
    assertTrue(ssaExec.rollbackOnFailure() && ssaExec.cleanupOnFail());
    InstallPreviewRequest instPrev =
        InstallPreviewRequest.builder(ref, mem).disableHooks(true).hideSecret(true).build();
    UpgradePreviewRequest upgPrev =
        UpgradePreviewRequest.builder(ref, mem).skipCrds(true).hideSecret(true).build();
    assertTrue(instPrev.hideSecret() && upgPrev.hideSecret());

    // WS-8 + P2-02/P2-03: ValuesInput helpers (addYamlFile, setFile -> fileOverrides, 2-arg
    // escaping vs 1-arg raw)
    Path yamlFile = tmp.resolve("vals.yaml");
    Path certFile = tmp.resolve("cert.txt");
    Files.writeString(yamlFile, "replicas: 4\n", StandardCharsets.UTF_8);
    Files.writeString(certFile, "LINE1\nLINE2", StandardCharsets.UTF_8);
    ValuesInput vi =
        ValuesInput.builder()
            .addYamlFile(yamlFile)
            .setFile("tls.cert", certFile)
            .set("image.tag", 123)
            .set("msg", "hello,extra=world\\{a}")
            .set("rawList={x,y}")
            .setString("code", "007")
            .setString("str", "a,b=c\\{1}")
            .setString("rawStr=p,q")
            .setLiteral("raw", "a,b=c")
            .build();
    assertEquals(List.of("replicas: 4\n"), vi.yamlDocuments());
    assertEquals(
        List.of("image.tag=123", "msg=hello\\,extra=world\\\\\\{a\\}", "rawList={x,y}"),
        vi.overrides());
    assertEquals(List.of("code=007", "str=a\\,b=c\\\\\\{1\\}", "rawStr=p,q"), vi.stringOverrides());
    assertEquals(List.of("raw=a,b=c"), vi.literalOverrides());
    assertEquals(Map.of("tls.cert", "LINE1\nLINE2"), vi.fileOverrides());
    assertFalse(vi.toString().contains("LINE1"));
    assertTrue(vi.toString().contains("overrides=8"));
    assertTrue(vi.toString().contains("content=<redacted>"));
    assertThrows(
        IllegalArgumentException.class, () -> ValuesInput.builder().set("bad=key", 1).build());
    assertThrows(
        IllegalArgumentException.class, () -> ValuesInput.builder().set("bad,key", 1).build());
    assertThrows(
        IllegalArgumentException.class,
        () -> ValuesInput.builder().setString("bad,key", "v").build());
    assertThrows(
        IllegalArgumentException.class,
        () -> ValuesInput.builder().setFile("bad=key", certFile).build());

    // Wire encoding + CancelToken forwarding verification for listOciReferrers, repo search,
    // dependency list, clusterCapabilities, and ShowResult structured metadata!
    AtomicReference<String> lastReqJson = new AtomicReference<>();
    AtomicReference<CancelToken> lastToken = new AtomicReference<>();
    CancelToken tok = new CancelToken();
    HelmClient mockClient =
        new DefaultHelmClient((reqBytes, callId, cancelToken) -> {
          String json = new String(reqBytes, StandardCharsets.UTF_8);
          lastReqJson.set(json);
          lastToken.set(cancelToken);
          if (json.contains("\"operation\":\"listOciReferrers\"")) {
            return ("{\"ok\":true,\"result\":{\"subjectDigest\":\""
                    + subjectDigest
                    + "\",\"referrers\":[{\"mediaType\":\"application/vnd.oci.image.manifest.v1+json\","
                    + "\"digest\":\"sha256:"
                    + "b".repeat(64)
                    + "\",\"size\":128,\"artifactType\":\"application/vnd.spdx+json\","
                    + "\"annotations\":{\"tool\":\"syft\"}}]}}")
                .getBytes(StandardCharsets.UTF_8);
          }
          if (json.contains("\"operation\":\"pushOciArtifact\"")) {
            return ("{\"ok\":true,\"result\":{\"outcome\":\"PUBLISHED\",\"manifestDigest\":\"sha256:"
                    + "c".repeat(64)
                    + "\",\"artifactType\":\"application/vnd.spdx+json\",\"mediaType\":\"application/vnd.spdx+json\","
                    + "\"payloadSha256\":\""
                    + "d".repeat(64)
                    + "\",\"size\":2,\"subjectDigest\":\""
                    + subjectDigest
                    + "\"}}")
                .getBytes(StandardCharsets.UTF_8);
          }
          if (json.contains("\"operation\":\"show\"")) {
            return ("{\"ok\":true,\"result\":{\"section\":\"CHART\",\"chartYaml\":\"name: demo\","
                    + "\"metadata\":{\"apiVersion\":\"v2\",\"name\":\"demo\",\"version\":\"1.0.0\","
                    + "\"maintainers\":[{\"name\":\"Alice\"}],\"dependencies\":[{\"name\":\"redis\",\"enabled\":true}]},"
                    + "\"crds\":[]}}")
                .getBytes(StandardCharsets.UTF_8);
          }
          if (json.contains("\"operation\":\"searchRepositoryCharts\"")) {
            return ("{\"ok\":true,\"result\":{\"indexSha256\":\""
                    + "e".repeat(64)
                    + "\",\"total\":0,\"entries\":[]}}")
                .getBytes(StandardCharsets.UTF_8);
          }
          if (json.contains("\"operation\":\"template\"")) {
            return ("{\"ok\":true,\"result\":{\"releaseName\":\"demo\",\"namespace\":\"prod\","
                    + "\"manifest\":\"\",\"manifestSha256\":\""
                    + "f".repeat(64)
                    + "\",\"hooks\":[],\"hookManifests\":[],\"renderedFiles\":{}}}")
                .getBytes(StandardCharsets.UTF_8);
          }
          return ("{\"ok\":true,\"result\":{\"chartName\":\"demo\",\"chartVersion\":\"1.0.0\",\"hasLock\":false,\"dependencies\":[]}}")
              .getBytes(StandardCharsets.UTF_8);
        });

    mockClient.charts().template(TemplateRequest.builder(mem, "demo", "prod").values(vi).build());
    assertTrue(
        lastReqJson
            .get()
            .contains("\"setFiles\":[{\"key\":\"tls.cert\",\"content\":\"LINE1\\nLINE2\"}]"));

    OciReferrerListResult refs =
        mockClient
            .oci(mtlsOci)
            .listReferrers(
                ListOciReferrersRequest.builder(subjectDigest)
                    .artifactType("application/vnd.spdx+json")
                    .limit(10)
                    .build(),
                tok);
    assertEquals(tok, lastToken.get());
    assertTrue(lastReqJson.get().contains("\"clientCertificatePem\":\"CERT-PEM\""));
    assertTrue(lastReqJson.get().contains("\"insecureSkipVerify\":true"));
    assertEquals(1, refs.referrers().size());
    assertEquals("syft", refs.referrers().get(0).annotations().get("tool"));

    PushOciArtifactResult taglessOut = mockClient.oci(mtlsOci).pushArtifact(taglessRef, tok);
    assertEquals("", taglessOut.tag());
    assertEquals(subjectDigest, taglessOut.subjectDigest().orElseThrow());

    ShowResult shown = mockClient.charts().show(ShowRequest.of(mem, ShowSection.CHART));
    assertTrue(shown.metadata().isPresent());
    assertEquals("demo", shown.metadata().orElseThrow().name());
    assertEquals("Alice", shown.metadata().orElseThrow().maintainers().get(0).name().orElseThrow());
    assertEquals(
        Boolean.TRUE, shown.metadata().orElseThrow().dependencies().get(0).enabled().orElseThrow());

    mockClient.repositories(mtlsRepo).search(SearchRepositoryChartsRequest.builder().build(), tok);
    assertEquals(tok, lastToken.get());
    assertTrue(lastReqJson.get().contains("\"clientCertificatePem\":\"CERT-PEM\""));

    mockClient.dependencies().list(mem, tok);
    assertEquals(tok, lastToken.get());
  }

  @Test
  void enforcesConnectionUriGuardrailDigestPostRendererPrefixAndValuesWireCompatibility() {
    // Reject userinfo, query, fragment, missing host on RepositoryConnection &
    // OciRegistryConnection
    for (String badUri :
        List.of(
            "https://user:secret@charts.example.com/repo",
            "https://charts.example.com/repo?token=1",
            "https://charts.example.com/repo#frag",
            "https:///missing-host")) {
      URI uri = URI.create(badUri);
      assertThrows(IllegalArgumentException.class, () -> RepositoryConnection.builder(uri).build());
      assertThrows(
          IllegalArgumentException.class,
          () -> OciRegistryConnection.builder(uri, "org/app").build());
    }
    assertThrows(
        IllegalArgumentException.class,
        () ->
            RepositoryConnection.builder(URI.create("https://charts.example.com"))
                .addAllowedArtifactOrigin(URI.create("https://u:p@cdn.example.com"))
                .build());
    assertThrows(
        IllegalArgumentException.class,
        () ->
            OciRegistryConnection.builder(URI.create("https://ghcr.io"), "org/app")
                .authRealm(URI.create("https://u:p@auth.example.com/token"))
                .build());

    // GuardrailPolicy validates lowercase 64-char SHA-256 hex strings
    String validSha = "0123456789abcdef".repeat(4);
    GuardrailPolicy validGp =
        GuardrailPolicy.builder()
            .expectedManifestSha256(validSha)
            .expectedTargetManifestSha256(validSha)
            .build();
    assertEquals(validSha, validGp.expectedManifestSha256().orElseThrow());
    assertEquals(validSha, validGp.expectedTargetManifestSha256().orElseThrow());
    for (String badSha : List.of("", "abc", "A".repeat(64), "g".repeat(64))) {
      assertThrows(
          IllegalArgumentException.class,
          () -> GuardrailPolicy.builder().expectedManifestSha256(badSha).build());
      assertThrows(
          IllegalArgumentException.class,
          () -> GuardrailPolicy.builder().expectedTargetManifestSha256(badSha).build());
    }

    // PostRenderer normalizes empty/blank imageRegistryPrefix to empty Optional
    PostRenderer emptyPrefix = PostRenderer.builder().imageRegistryPrefix("").build();
    assertTrue(emptyPrefix.imageRegistryPrefix().isEmpty());
    PostRenderer blankPrefix = PostRenderer.builder().imageRegistryPrefix("   ").build();
    assertTrue(blankPrefix.imageRegistryPrefix().isEmpty());
    PostRenderer trimmedPrefix =
        PostRenderer.builder().imageRegistryPrefix(" mirror.local ").build();
    assertEquals("mirror.local", trimmedPrefix.imageRegistryPrefix().orElseThrow());

    // getValues derives valuesJson on the Java side when native wire response omits duplicate
    // valuesJson
    HelmClient mockClient =
        new DefaultHelmClient((reqBytes, callId, token) ->
            ("{\"ok\":true,\"result\":{\"cluster\":{\"compatibility\":\"WITHIN_SUPPORTED_RANGE\","
                    + "\"serverVersion\":\"v1.35.0\",\"major\":\"1\",\"minor\":\"35\",\"serverWarnings\":[]},"
                    + "\"release\":{\"namespace\":\"prod\",\"name\":\"app\"},"
                    + "\"revision\":2,\"mode\":\"SUPPLIED\","
                    + "\"values\":{\"replicas\":3,\"nested\":{\"flag\":true}}}}")
                .getBytes(StandardCharsets.UTF_8));
    ClusterConnection conn =
        ClusterConnection.builder(URI.create("https://k8s.example.com"))
            .bearerToken("tok")
            .useSystemTrustStore(true)
            .build();
    var valsRes =
        mockClient
            .releases(conn)
            .getValues(ReleaseRef.of("prod", "app"), ReleaseValuesMode.SUPPLIED);
    assertEquals(Integer.valueOf(3), valsRes.values().get("replicas"));
    assertTrue(valsRes.valuesJson().contains("\"replicas\":3"));
    assertTrue(valsRes.valuesJson().contains("\"flag\":true"));
  }

  @Test
  void valuesInputRejectsCyclesAndExcessiveDepthWhileAllowingSharedSubtreesAndLegacyTypes() {
    // Direct self-referential Map
    Map<String, Object> selfMap = new HashMap<>();
    selfMap.put("a", selfMap);
    assertThrows(IllegalArgumentException.class, () -> ValuesInput.ofMap(selfMap));

    // Indirect Map -> List -> Map cycle
    Map<String, Object> outer = new HashMap<>();
    List<Object> innerList = new ArrayList<>();
    innerList.add(outer);
    outer.put("list", innerList);
    assertThrows(IllegalArgumentException.class, () -> ValuesInput.ofMap(outer));

    // Cyclic Set (Iterable) -> Map cycle
    Map<String, Object> setCycle = new HashMap<>();
    Set<Object> set = new LinkedHashSet<>();
    set.add(setCycle);
    setCycle.put("set", set);
    assertThrows(IllegalArgumentException.class, () -> ValuesInput.ofMap(setCycle));

    // Cyclic Object[]
    Object[] arrCycle = new Object[1];
    arrCycle[0] = arrCycle;
    assertThrows(IllegalArgumentException.class, () -> ValuesInput.ofMap(Map.of("arr", arrCycle)));

    // Excessive nesting depth (> 128) throws IllegalArgumentException, never StackOverflowError
    Map<String, Object> deepRoot = new HashMap<>();
    Map<String, Object> cursor = deepRoot;
    for (int i = 0; i < 140; i++) {
      Map<String, Object> next = new HashMap<>();
      cursor.put("n", next);
      cursor = next;
    }
    assertThrows(IllegalArgumentException.class, () -> ValuesInput.ofMap(deepRoot));

    // Reusing the same sub-object across different branches succeeds (DAG, not a cycle)
    Map<String, Object> sharedMap = Map.of("host", "db.internal");
    List<Object> sharedList = List.of("a", "b");
    Map<String, Object> dag = new LinkedHashMap<>();
    dag.put("primary", sharedMap);
    dag.put("replica", sharedMap);
    dag.put("tagsA", sharedList);
    dag.put("tagsB", sharedList);
    ValuesInput dagInput = ValuesInput.ofMap(dag);
    assertEquals(sharedMap, dagInput.values().get("primary"));
    assertEquals(sharedMap, dagInput.values().get("replica"));
    assertEquals(sharedList, dagInput.values().get("tagsA"));
    assertEquals(sharedList, dagInput.values().get("tagsB"));

    // Legacy 0.1.0 Java value encoding parity via ValuesInput.ofMap
    long largeExact = 9007199254740993L;
    assertEquals(
        "{\"n\":9007199254740993}",
        ValuesInput.ofMap(Map.of("n", new AtomicLong(largeExact))).valuesJson().orElseThrow());
    assertEquals(
        "{\"n\":\"AQID\"}",
        ValuesInput.ofMap(Map.of("n", new byte[] {1, 2, 3})).valuesJson().orElseThrow());
    assertEquals(
        "{\"n\":\"ab\"}",
        ValuesInput.ofMap(Map.of("n", new char[] {'a', 'b'})).valuesJson().orElseThrow());
  }
}
