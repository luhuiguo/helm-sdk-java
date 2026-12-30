// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.luhuiguo.helm.chart.CoalesceValuesRequest;
import com.luhuiguo.helm.chart.CoalesceValuesResult;
import com.luhuiguo.helm.chart.CreateChartRequest;
import com.luhuiguo.helm.chart.CreateChartResult;
import com.luhuiguo.helm.chart.LintRequest;
import com.luhuiguo.helm.chart.LintResult;
import com.luhuiguo.helm.chart.ManifestPatchRule;
import com.luhuiguo.helm.chart.ManifestPatchTarget;
import com.luhuiguo.helm.chart.PackageRequest;
import com.luhuiguo.helm.chart.PostRenderStrategy;
import com.luhuiguo.helm.chart.PostRenderer;
import com.luhuiguo.helm.chart.ShowRequest;
import com.luhuiguo.helm.chart.ShowResult;
import com.luhuiguo.helm.chart.ShowSection;
import com.luhuiguo.helm.chart.TemplateRequest;
import com.luhuiguo.helm.chart.TemplateResult;
import com.luhuiguo.helm.chart.ValidateValuesRequest;
import com.luhuiguo.helm.chart.ValidateValuesResult;
import com.luhuiguo.helm.cluster.ClusterCapabilitiesResult;
import com.luhuiguo.helm.cluster.ClusterCompatibility;
import com.luhuiguo.helm.cluster.ClusterConnection;
import com.luhuiguo.helm.cluster.ClusterImpersonation;
import com.luhuiguo.helm.dependency.DependencyArtifact;
import com.luhuiguo.helm.dependency.DependencyListResult;
import com.luhuiguo.helm.dependency.DependencyRequest;
import com.luhuiguo.helm.dependency.DependencyResult;
import com.luhuiguo.helm.internal.Protocol;
import com.luhuiguo.helm.release.DiffReleaseRevisionsRequest;
import com.luhuiguo.helm.release.DiffReleaseRevisionsResult;
import com.luhuiguo.helm.release.GetReleaseContentRequest;
import com.luhuiguo.helm.release.GetReleaseRequest;
import com.luhuiguo.helm.release.GetReleaseValuesRequest;
import com.luhuiguo.helm.release.GuardrailPolicy;
import com.luhuiguo.helm.release.HistoryRequest;
import com.luhuiguo.helm.release.InstallPreviewRequest;
import com.luhuiguo.helm.release.InstallRequest;
import com.luhuiguo.helm.release.InstallResult;
import com.luhuiguo.helm.release.ListReleasesRequest;
import com.luhuiguo.helm.release.PreviewAction;
import com.luhuiguo.helm.release.PreviewMode;
import com.luhuiguo.helm.release.PreviewResult;
import com.luhuiguo.helm.release.ReleaseClient;
import com.luhuiguo.helm.release.ReleaseContentSection;
import com.luhuiguo.helm.release.ReleaseMetadataInfo;
import com.luhuiguo.helm.release.ReleasePage;
import com.luhuiguo.helm.release.ReleaseReadinessResult;
import com.luhuiguo.helm.release.ReleaseRef;
import com.luhuiguo.helm.release.ReleaseStatus;
import com.luhuiguo.helm.release.ReleaseStatusResult;
import com.luhuiguo.helm.release.ReleaseValuesMode;
import com.luhuiguo.helm.release.RollbackPreviewRequest;
import com.luhuiguo.helm.release.RollbackRequest;
import com.luhuiguo.helm.release.RollbackResult;
import com.luhuiguo.helm.release.ServerSideUpgradePreviewRequest;
import com.luhuiguo.helm.release.ServerSideUpgradeRequest;
import com.luhuiguo.helm.release.ServerSideUpgradeResult;
import com.luhuiguo.helm.release.UninstallPreviewRequest;
import com.luhuiguo.helm.release.UninstallRequest;
import com.luhuiguo.helm.release.UpgradePreviewRequest;
import com.luhuiguo.helm.release.UpgradeRequest;
import com.luhuiguo.helm.repository.GenerateRepositoryIndexRequest;
import com.luhuiguo.helm.repository.GenerateRepositoryIndexResult;
import com.luhuiguo.helm.repository.PullRepositoryChartRequest;
import com.luhuiguo.helm.repository.PullRepositoryChartResult;
import com.luhuiguo.helm.repository.RepositoryAuthentication;
import com.luhuiguo.helm.repository.RepositoryConnection;
import com.luhuiguo.helm.repository.ResolveRepositoryChartRequest;
import com.luhuiguo.helm.repository.SearchRepositoryChartsRequest;
import com.sun.net.httpserver.HttpServer;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.GZIPOutputStream;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

/**
 * Real Java 22+ FFM integration suite exercising the compiled native Helm Go SDK shared library.
 */
@EnabledIfSystemProperty(named = "helm.sdk.native.library", matches = ".+")
final class NativeHelmIntegrationTest {
  private static HelmClient client;
  private static Path libraryPath;

  @BeforeAll
  static void loadNativeLibrary() {
    libraryPath = Path.of(System.getProperty("helm.sdk.native.library")).toAbsolutePath();
    client = HelmClient.load(libraryPath);
  }

  @Test
  void reportsOfficialHelmVersionAndFullAbiV1Capabilities() {
    assertEquals("v4.3.3", client.version().helmVersion());
    HelmCapabilities caps = client.capabilities();
    assertEquals(1, caps.abiVersion());
    assertEquals("v4.3.3", caps.helmVersion());
    assertEquals(46, caps.operations().size());
    assertTrue(caps.operations().contains("listOciReferrers"));
    assertTrue(caps.supports("coalesceValues"));
    assertTrue(caps.supports("validateValues"));
    assertTrue(caps.supports("createChart"));
    assertTrue(caps.supports("clusterCapabilities"));
    assertTrue(caps.supports("getReleaseMetadata"));
    assertTrue(caps.supports("diffReleaseRevisions"));
    assertTrue(caps.supports("generateRepositoryIndex"));
    assertTrue(caps.supports("listOciTags"));
    assertTrue(caps.supports("pullOciArtifact"));
    assertTrue(caps.supports("pushOciArtifact"));
    assertTrue(caps.supports("listDependencies"));
    assertTrue(caps.storageDrivers().contains("SQL"));
    assertTrue(caps.supportsFeature("IN_MEMORY_CHART_ARCHIVES"));
    assertTrue(caps.supportsFeature("COOPERATIVE_CANCELLATION"));
    assertTrue(caps.supportsFeature("DECLARATIVE_POST_RENDERER"));
    assertTrue(caps.supportsFeature("KSTATUS_FULL_READINESS"));
    assertTrue(caps.supportsFeature("CLUSTER_LOOKUP_TEMPLATE"));
    assertTrue(caps.supportsFeature("KUBERNETES_IMPERSONATION"));
    assertTrue(caps.supportsFeature("CONTROLLED_ONLINE_DEPENDENCIES"));
    assertTrue(caps.supportsFeature("OFFLINE_OCI_DEPENDENCIES"));
  }

  @Test
  void exercisesOfflineChartsInMemoryArchivesLayeredValuesAndSchemaValidation(@TempDir Path tmp)
      throws IOException {
    Path chartDir = writeRichChart(tmp.resolve("中文-chart"), "1.2.3");

    // 1. Show ALL
    ShowResult show =
        client.charts().show(ShowRequest.of(ChartSource.directory(chartDir), ShowSection.ALL));
    assertTrue(show.chartYaml().orElseThrow().contains("name: demo"));
    assertTrue(show.valuesYaml().orElseThrow().contains("message: default-msg"));
    assertEquals("README.md", show.readme().orElseThrow().path());
    assertEquals(1, show.crds().size());

    // 2. Deterministic packaging + zero-disk in-memory ChartSource round-trip
    PackageResult pkg1 =
        client
            .charts()
            .packageChart(
                PackageRequest.builder(chartDir).sourceDateEpochSeconds(1700000000L).build());
    PackageResult pkg2 =
        client
            .charts()
            .packageChart(
                PackageRequest.builder(chartDir).sourceDateEpochSeconds(1700000000L).build());
    assertEquals("demo-1.2.3.tgz", pkg1.fileName());
    assertEquals(pkg1.sha256(), pkg2.sha256());

    ChartSource inMemory = ChartSource.fromPackage(pkg1);

    // 3. Layered ValuesInput (YAML + Map + strvals) + custom KubeVersion + NOTES + CRDs
    ValuesInput layered =
        ValuesInput.builder()
            .addYaml("message: from-yaml\n")
            .values(Map.of("replicaCount", 3))
            .set("message=你好世界")
            .setString("code=007")
            .build();
    TemplateResult rendered =
        client
            .charts()
            .template(
                TemplateRequest.builder(inMemory, "demo-rel", "sandbox")
                    .values(layered)
                    .kubeVersion("v1.36.0")
                    .includeCrds(true)
                    .isUpgrade(true)
                    .revision(4)
                    .build());
    assertTrue(rendered.manifest().contains("你好世界"));
    assertTrue(rendered.manifest().contains("code: \"007\""));
    assertTrue(rendered.manifest().contains("replicas: 3"));
    assertTrue(rendered.notes().contains("Installed demo-rel"));
    assertEquals(1, rendered.crds().size());

    // 4. Coalesce & Schema validation (pass + sanitized fail)
    CoalesceValuesResult coalesced =
        client.charts().coalesceValues(new CoalesceValuesRequest(inMemory, layered));
    assertEquals("你好世界", coalesced.values().get("message"));
    assertEquals(3, coalesced.values().get("replicaCount"));

    ValidateValuesResult valid =
        client.charts().validateValues(new ValidateValuesRequest(inMemory, layered));
    assertTrue(valid.valid());
    assertTrue(valid.hasSchema());

    ValidateValuesResult invalid =
        client
            .charts()
            .validateValues(
                new ValidateValuesRequest(inMemory, ValuesInput.ofMap(Map.of("replicaCount", -5))));
    assertFalse(invalid.valid());
    assertTrue(invalid.hasSchema());
    assertTrue(invalid.detail().isPresent());

    // 5. Real sanitized lint messages
    LintResult lint =
        client.charts().lint(LintRequest.builder(inMemory, "sandbox").strict(true).build());
    assertTrue(lint.passed());
  }

  @Test
  void supportsVirtualThreadExecutorOffloadAndConcurrency(@TempDir Path tmp) throws Exception {
    Path chartDir = writeRichChart(tmp.resolve("vt-chart"), "1.0.0");
    PackageResult pkg = client.charts().packageChart(PackageRequest.of(chartDir));
    ChartSource mem = ChartSource.fromPackage(pkg);

    try (ExecutorService platformExec = Executors.newFixedThreadPool(4);
        ExecutorService virtualExec = Executors.newVirtualThreadPerTaskExecutor()) {
      HelmClient vtClient = HelmClient.load(libraryPath, platformExec);
      List<Callable<String>> tasks = new ArrayList<>();
      for (int i = 0; i < 8; i++) {
        int idx = i;
        tasks.add(() ->
            vtClient
                .charts()
                .template(
                    TemplateRequest.builder(mem, "rel-" + idx, "ns")
                        .valuesYaml("message: worker-" + idx + "\n")
                        .build())
                .manifest());
      }
      List<Future<String>> futures = virtualExec.invokeAll(tasks);
      for (int i = 0; i < futures.size(); i++) {
        assertTrue(futures.get(i).get().contains("worker-" + i));
      }
    }
  }

  @Test
  void exercisesClassicHttpRepositoryWithGzipIndexAndRedirect(@TempDir Path tmp) throws Exception {
    Path chartDir = writeRichChart(tmp.resolve("repo-chart"), "1.0.0");
    PackageResult pkg = client.charts().packageChart(PackageRequest.of(chartDir));

    AtomicReference<String> cdnAuthSeen = new AtomicReference<>("");
    HttpServer cdn = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    cdn.createContext(
        "/blobs/demo-1.0.0.tgz",
        ex -> {
          cdnAuthSeen.set(String.valueOf(ex.getRequestHeaders().getFirst("Authorization")));
          byte[] bytes = pkg.archive();
          ex.sendResponseHeaders(200, bytes.length);
          ex.getResponseBody().write(bytes);
          ex.close();
        });
    cdn.start();

    HttpServer repo = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    String cdnUrl = "http://127.0.0.1:" + cdn.getAddress().getPort() + "/blobs/demo-1.0.0.tgz";
    String indexYaml =
        "apiVersion: v1\nentries:\n  demo:\n  - name: demo\n    version: 1.0.0\n"
            + "    digest: "
            + pkg.sha256()
            + "\n    urls:\n    - ./download/demo-1.0.0.tgz\n";
    repo.createContext(
        "/charts/index.yaml",
        ex -> {
          ByteArrayOutputStream gzOut = new ByteArrayOutputStream();
          try (GZIPOutputStream gz = new GZIPOutputStream(gzOut)) {
            gz.write(indexYaml.getBytes(StandardCharsets.UTF_8));
          }
          byte[] body = gzOut.toByteArray();
          ex.getResponseHeaders().set("Content-Encoding", "gzip");
          ex.sendResponseHeaders(200, body.length);
          ex.getResponseBody().write(body);
          ex.close();
        });
    repo.createContext(
        "/charts/download/demo-1.0.0.tgz",
        ex -> {
          ex.getResponseHeaders().set("Location", cdnUrl);
          ex.sendResponseHeaders(302, -1);
          ex.close();
        });
    repo.start();

    try {
      RepositoryConnection conn =
          RepositoryConnection.builder(
                  URI.create("http://127.0.0.1:" + repo.getAddress().getPort() + "/charts"))
              .allowInsecureHttp(true)
              .authentication(RepositoryAuthentication.bearer("repo-only-secret"))
              .addAllowedArtifactOrigin(
                  URI.create("http://127.0.0.1:" + cdn.getAddress().getPort()))
              .build();
      var repoClient = client.repositories(conn);

      var search = repoClient.search(SearchRepositoryChartsRequest.builder().query("demo").build());
      assertEquals(1, search.total());
      var resolved = repoClient.resolve(ResolveRepositoryChartRequest.builder("demo").build());
      assertEquals("1.0.0", resolved.entry().version());

      PullRepositoryChartResult pulled =
          repoClient.pull(PullRepositoryChartRequest.builder("demo").version("^1.0.0").build());
      assertEquals(pkg.sha256(), pulled.chartArchive().sha256());
      // Cross-origin redirect MUST NOT forward Authorization header!
      assertEquals("null", cdnAuthSeen.get());
    } finally {
      repo.stop(0);
      cdn.stop(0);
    }
  }

  @Test
  void exercisesOfflineOciDependencyAssemblyFromInMemoryArchives(@TempDir Path tmp)
      throws IOException {
    Path childDir = tmp.resolve("child");
    Files.createDirectories(childDir.resolve("templates"));
    Files.writeString(
        childDir.resolve("Chart.yaml"),
        "apiVersion: v2\nname: sub\nversion: 1.0.0\ntype: application\n");
    Files.writeString(
        childDir.resolve("templates/cm.yaml"),
        "apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: {{ .Release.Name }}-sub\ndata:\n  ok: \"true\"\n");
    PackageResult childPkg = client.charts().packageChart(PackageRequest.of(childDir));

    Path parentDir = tmp.resolve("parent");
    Files.createDirectories(parentDir.resolve("templates"));
    Files.writeString(
        parentDir.resolve("Chart.yaml"),
        "apiVersion: v2\nname: umbrella\nversion: 2.0.0\ntype: application\ndependencies:\n"
            + "- name: sub\n  version: \"^1.0.0\"\n  repository: \"oci://registry.example.com/charts\"\n");
    Files.writeString(
        parentDir.resolve("templates/cm.yaml"),
        "apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: {{ .Release.Name }}-root\ndata:\n  ok: \"true\"\n");

    DependencyListResult listed = client.dependencies().list(ChartSource.directory(parentDir));
    assertEquals(1, listed.dependencies().size());
    assertEquals("MISSING", listed.dependencies().get(0).status());

    DependencyResult updated =
        client
            .dependencies()
            .update(
                DependencyRequest.builder(ChartSource.directory(parentDir))
                    .addArtifact(
                        DependencyArtifact.of(
                            ChartSource.fromPackage(childPkg), "oci://registry.example.com/charts"))
                    .sourceDateEpochSeconds(1700000000L)
                    .build());
    assertTrue(updated.lockYaml().orElseThrow().contains("oci://registry.example.com/charts"));

    // BuildLocked directly from the in-memory updated archive!
    DependencyResult rebuilt =
        client
            .dependencies()
            .buildLocked(
                DependencyRequest.builder(updated.toChartSource())
                    .addArtifact(
                        DependencyArtifact.of(
                            ChartSource.fromPackage(childPkg), "oci://registry.example.com/charts"))
                    .expectedLockSha256(updated.lockSha256().orElseThrow())
                    .build());
    TemplateResult rendered =
        client
            .charts()
            .template(TemplateRequest.builder(rebuilt.toChartSource(), "rel", "default").build());
    assertTrue(rendered.manifest().contains("rel-sub"));
    assertTrue(rendered.manifest().contains("rel-root"));
  }

  private static Path findMockClusterExecutable() {
    String explicit = System.getProperty("helm.sdk.mockcluster");
    if (explicit != null && !explicit.isBlank()) {
      Path path = Path.of(explicit).toAbsolutePath();
      if (!Files.isRegularFile(path)) {
        fail("Configured -Dhelm.sdk.mockcluster does not exist: " + path);
      }
      return path;
    }
    boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    List<String> names =
        windows
            ? List.of("mockcluster.exe", "mockcluster")
            : List.of("mockcluster", "mockcluster.exe");
    for (String name : names) {
      Path candidate = Path.of("native", "build", name).toAbsolutePath();
      if (Files.isRegularFile(candidate)) {
        return candidate;
      }
    }
    return null;
  }

  @Test
  void exercisesFullClusterLifecycleGuardrailsAndSsaAgainstMockCluster(@TempDir Path tmp)
      throws Exception {
    Path mockExe = requireOrAssumeMockCluster();

    Path chartDir = writeRichChart(tmp.resolve("cluster-chart"), "1.0.0");
    PackageResult pkg = client.charts().packageChart(PackageRequest.of(chartDir));
    ChartSource memChart = ChartSource.fromPackage(pkg);

    Process proc = new ProcessBuilder(mockExe.toString()).start();
    try (BufferedReader reader =
        new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
      Map<String, Object> info = Protocol.decodeValuesMap(reader.readLine());
      ClusterConnection conn =
          ClusterConnection.fromKubeconfig((String) info.get("kubeconfigYaml")).build();

      // 1. Cluster capabilities accepts EKS suffix v1.35.0-eks-smoke1
      ClusterCapabilitiesResult caps = client.clusterCapabilities(conn);
      assertEquals(ClusterCompatibility.WITHIN_SUPPORTED_RANGE, caps.cluster().compatibility());
      assertTrue(caps.cluster().isWithinSupportedRange());
      assertTrue(caps.cluster().compatibilityWarning().isEmpty());
      assertTrue(caps.cluster().allWarnings().isEmpty());

      ReleaseClient releases = client.releases(conn);
      ReleaseRef ref = ReleaseRef.of("sandbox", "demo-app");

      // 2. Optional GuardrailPolicy rejects Ingress when restricted to ConfigMaps
      HelmException policyEx =
          assertThrows(
              HelmException.class,
              () ->
                  releases.install(
                      InstallRequest.builder(ref, memChart)
                          .guardrails(GuardrailPolicy.namedConfigMapsOnly())
                          .build()));
      assertEquals(HelmErrorCode.POLICY_VIOLATION, policyEx.errorCode());
      assertEquals(MutationOutcome.NOT_ATTEMPTED, policyEx.mutationOutcome().orElseThrow());

      // 3. General-purpose install succeeds with ConfigMap + Deployment + Ingress
      PreviewResult offlinePrev =
          releases.previewInstall(
              InstallPreviewRequest.builder(ref, memChart)
                  .mode(PreviewMode.OFFLINE_RENDER)
                  .build());
      assertFalse(offlinePrev.resources().isEmpty());

      InstallResult installed =
          releases.install(
              InstallRequest.builder(ref, memChart)
                  .valuesYaml("message: v1\n")
                  .fieldManager("helm-sdk-java-install")
                  .skipCrds(true)
                  .disableOpenApiValidation(true)
                  .build());
      assertEquals(1, installed.release().revision());
      assertEquals(ReleaseStatus.DEPLOYED, installed.release().status());
      assertTrue(installed.notes().orElse("").contains("Installed demo-app in sandbox"));
      assertFalse(installed.toString().contains("Installed demo-app in sandbox"));
      assertTrue(installed.toString().contains("hasNotes=true"));

      // 4. Reads: list, history, get, values, content, status, readiness
      ReleasePage listed = releases.list(ListReleasesRequest.inNamespace("sandbox").build());
      assertEquals(1, listed.total());
      assertEquals(1, releases.history(HistoryRequest.of(ref)).total());
      assertEquals(1, releases.get(GetReleaseRequest.latest(ref)).release().revision());
      assertEquals(
          "v1", releases.getValues(GetReleaseValuesRequest.supplied(ref)).values().get("message"));
      assertTrue(
          releases
              .getContent(GetReleaseContentRequest.latest(ref, ReleaseContentSection.MANIFEST))
              .text()
              .orElseThrow()
              .contains("Ingress"));
      ReleaseStatusResult status = releases.status(GetReleaseRequest.latest(ref));
      assertEquals("COMPLETE", status.completion());
      ReleaseReadinessResult readiness = releases.readiness(GetReleaseRequest.latest(ref));
      assertEquals(1, readiness.deployments().size());
      assertEquals(
          "AVAILABLE", readiness.deployments().get(0).readiness().orElseThrow().assessment());
      assertTrue(readiness.allReady());
      assertEquals(3, readiness.resources().size());

      ReleaseMetadataInfo metadata = releases.getMetadata(GetReleaseRequest.latest(ref));
      assertEquals("demo", metadata.chartName());
      assertEquals(1, metadata.revision());

      // 5. Upgrade + Revision Diff + SSA preview & generation-pinned upgradeServerSide
      PreviewResult upgPreview =
          releases.previewUpgrade(
              UpgradePreviewRequest.builder(ref, memChart)
                  .values(ValuesInput.ofYaml("message: v2\n"))
                  .disableOpenApiValidation(true)
                  .build());
      assertEquals(2, upgPreview.plannedRevision().orElseThrow());

      releases.upgrade(
          UpgradeRequest.builder(ref, memChart)
              .valuesYaml("message: v2\n")
              .skipCrds(true)
              .disableOpenApiValidation(true)
              .build());

      DiffReleaseRevisionsResult diff =
          releases.diffRevisions(new DiffReleaseRevisionsRequest(ref, 1, 2, true));
      assertTrue(diff.valuesChanged());
      assertTrue(
          diff.resources().stream()
              .anyMatch(e ->
                  "ConfigMap".equals(e.kind())
                      && e.action() == PreviewAction.UPDATE
                      && e.toYaml().orElse("").contains("v2")));

      ServerSideUpgradePreviewRequest ssaPrevReq =
          ServerSideUpgradePreviewRequest.builder(ref, memChart)
              .values(ValuesInput.ofYaml("message: v3\n"))
              .fieldManager("helm-sdk-java-test")
              .disableOpenApiValidation(true)
              .build();
      PreviewResult ssaPrev = releases.previewServerSideUpgrade(ssaPrevReq);
      String planSha = ssaPrev.planSha256().orElseThrow();
      ServerSideUpgradeResult ssaRes =
          releases.upgradeServerSide(ServerSideUpgradeRequest.builder(ssaPrevReq, planSha).build());
      assertEquals(3, ssaRes.release().revision());
      assertEquals(planSha, ssaRes.planSha256());
      assertTrue(ssaRes.notes().orElse("").contains("Installed demo-app in sandbox"));
      assertFalse(ssaRes.toString().contains("Installed demo-app in sandbox"));

      // 6. Rollback & Uninstall
      assertFalse(
          releases.previewRollback(RollbackPreviewRequest.of(ref, 1)).resources().isEmpty());
      RollbackResult rolled = releases.rollback(RollbackRequest.builder(ref, 1).build());
      assertEquals(4, rolled.release().revision());

      ShowResult shown = client.charts().show(ShowRequest.of(memChart, ShowSection.CHART));
      assertTrue(shown.metadata().isPresent());
      assertEquals("demo", shown.metadata().orElseThrow().name());

      // Forbidden metadata guardrail blocks rendered annotation with NOT_ATTEMPTED
      HelmException forbiddenEx =
          assertThrows(
              HelmException.class,
              () ->
                  releases.install(
                      InstallRequest.builder(ReleaseRef.of("sandbox", "blocked-meta"), memChart)
                          .postRenderer(
                              PostRenderer.builder()
                                  .addAnnotation("argocd.argoproj.io/tracking-id", "blocked")
                                  .build())
                          .guardrails(
                              GuardrailPolicy.builder()
                                  .addForbiddenAnnotationKey("argocd.argoproj.io/*")
                                  .build())
                          .skipCrds(true)
                          .disableOpenApiValidation(true)
                          .build()));
      assertEquals(HelmErrorCode.POLICY_VIOLATION, forbiddenEx.errorCode());
      assertEquals(MutationOutcome.NOT_ATTEMPTED, forbiddenEx.mutationOutcome().orElseThrow());

      assertFalse(releases.previewUninstall(UninstallPreviewRequest.of(ref)).resources().isEmpty());
      releases.uninstall(UninstallRequest.builder(ref).keepHistory(true).build());
      // WS-4: upgrade(installIfMissing=true) reinstalls keepHistory UNINSTALLED release via Replace
      var reinstalled =
          releases.upgrade(
              UpgradeRequest.builder(ref, memChart)
                  .installIfMissing(true)
                  .skipCrds(true)
                  .disableOpenApiValidation(true)
                  .build());
      assertEquals(ReleaseStatus.DEPLOYED, reinstalled.release().status());
      releases.uninstall(UninstallRequest.builder(ref).build());
    } finally {
      proc.getOutputStream().close();
      proc.destroyForcibly();
    }
  }

  @Test
  void warnsWithoutBlockingAgainstOlderClusterAndCapturesServerWarnings(@TempDir Path tmp)
      throws Exception {
    Path mockExe = requireOrAssumeMockCluster();

    // Chart containing only ConfigMap + Deployment (no CRDs, no Ingress) for
    // strictApplicationProfile check.
    Path chartDir = tmp.resolve("legacy-cluster-chart");
    Files.createDirectories(chartDir.resolve("templates"));
    Files.writeString(
        chartDir.resolve("Chart.yaml"),
        "apiVersion: v2\nname: legacy-app\nversion: 1.0.0\ntype: application\n");
    Files.writeString(
        chartDir.resolve("templates/cm.yaml"),
        "apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: {{ .Release.Name }}-cm\ndata:\n  ok: \"true\"\n");
    PackageResult pkg = client.charts().packageChart(PackageRequest.of(chartDir));
    ChartSource memChart = ChartSource.fromPackage(pkg);

    String deprecationNotice =
        "policy/v1beta1 PodDisruptionBudget is deprecated in v1.21+, unavailable in v1.25+";
    Process proc =
        new ProcessBuilder(
                mockExe.toString(),
                "-version",
                "v1.26.15-eks-legacy",
                "-major",
                "1",
                "-minor",
                "26",
                "-warning",
                deprecationNotice)
            .start();
    try (BufferedReader reader =
        new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
      Map<String, Object> info = Protocol.decodeValuesMap(reader.readLine());
      ClusterConnection conn =
          ClusterConnection.fromKubeconfig((String) info.get("kubeconfigYaml")).build();

      ClusterCapabilitiesResult caps = client.clusterCapabilities(conn);
      assertEquals(ClusterCompatibility.OUTSIDE_SUPPORTED_RANGE, caps.cluster().compatibility());
      assertFalse(caps.cluster().isWithinSupportedRange());
      assertTrue(
          caps.cluster()
              .compatibilityWarning()
              .orElseThrow()
              .contains("disableOpenApiValidation=true"));
      assertEquals(List.of(deprecationNotice), caps.cluster().serverWarnings());
      assertEquals(2, caps.cluster().allWarnings().size());

      ReleaseClient releases = client.releases(conn);
      ReleaseRef ref = ReleaseRef.of("sandbox", "legacy-demo");

      // strictApplicationProfile() does NOT block older clusters; it returns warnings instead.
      InstallResult installed =
          releases.install(
              InstallRequest.builder(ref, memChart)
                  .guardrails(GuardrailPolicy.strictApplicationProfile())
                  .disableOpenApiValidation(true)
                  .build());
      assertEquals(1, installed.release().revision());
      assertFalse(installed.cluster().isWithinSupportedRange());
      assertTrue(installed.cluster().compatibilityWarning().isPresent());
      assertEquals(List.of(deprecationNotice), installed.cluster().serverWarnings());

      // Explicit opt-in requireSupportedKubeVersion(true) still blocks cleanly with NOT_ATTEMPTED.
      HelmException gated =
          assertThrows(
              HelmException.class,
              () ->
                  releases.install(
                      InstallRequest.builder(ReleaseRef.of("sandbox", "gated-demo"), memChart)
                          .guardrails(
                              GuardrailPolicy.builder().requireSupportedKubeVersion(true).build())
                          .build()));
      assertEquals(HelmErrorCode.INCOMPATIBLE_KUBERNETES_VERSION, gated.errorCode());
      assertEquals(MutationOutcome.NOT_ATTEMPTED, gated.mutationOutcome().orElseThrow());
    } finally {
      proc.getOutputStream().close();
      proc.destroyForcibly();
    }
  }

  @Test
  void exercisesCreateChartPostRendererRepoIndexAndControlledOnlineDependencies(@TempDir Path tmp)
      throws Exception {
    // 1. helm create scaffold + PostRenderer + strict + generateRepositoryIndex
    CreateChartResult created =
        client
            .charts()
            .createChart(
                CreateChartRequest.builder("scaffold-svc")
                    .version("1.0.0")
                    .appVersion("2.0.0")
                    .sourceDateEpochSeconds(1700000000L)
                    .build());
    assertEquals("scaffold-svc-1.0.0.tgz", created.archive().fileName());
    assertFalse(created.files().isEmpty());

    PostRenderer pr =
        PostRenderer.builder()
            .strategy(PostRenderStrategy.COMBINED)
            .addLabel("platform.io/owner", "sdk-test")
            .addPodTemplateLabel("platform.io/pod-owner", "sdk-test")
            .imageRegistryPrefix("mirror.local")
            .addJsonPatch(
                new ManifestPatchRule(
                    ManifestPatchTarget.ofKind("Service"),
                    "[{\"op\":\"add\",\"path\":\"/metadata/annotations\",\"value\":{\"patched\":\"yes\"}}]"))
            .build();
    TemplateResult rendered =
        client
            .charts()
            .template(
                TemplateRequest.builder(created.toChartSource(), "myrel", "default")
                    .postRenderer(pr)
                    .build());
    assertTrue(rendered.manifest().contains("platform.io/owner: sdk-test"));
    assertTrue(rendered.manifest().contains("platform.io/pod-owner: sdk-test"));
    assertTrue(rendered.manifest().contains("mirror.local/nginx"));
    assertTrue(rendered.manifest().contains("patched: \"yes\""));

    GenerateRepositoryIndexResult generatedIndex =
        client.generateRepositoryIndex(
            GenerateRepositoryIndexRequest.builder()
                .addChart(created.archive())
                .baseUrl(URI.create("https://charts.example.com/public"))
                .generatedAtEpochSeconds(1700000000L)
                .addAnnotation("maintainer", "helm-sdk-java")
                .build());
    assertEquals(1, generatedIndex.chartCount());
    assertEquals(1, generatedIndex.versionCount());
    assertTrue(
        generatedIndex
            .indexYaml()
            .contains("https://charts.example.com/public/scaffold-svc-1.0.0.tgz"));

    // 2. Controlled online repository + file:// local directory dependency update via real FFM
    HttpServer repo = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    String baseUrl = "http://127.0.0.1:" + repo.getAddress().getPort() + "/charts";
    GenerateRepositoryIndexResult servedIndex =
        client.generateRepositoryIndex(
            GenerateRepositoryIndexRequest.builder()
                .addChart(created.archive())
                .baseUrl(URI.create(baseUrl))
                .build());
    repo.createContext(
        "/charts/index.yaml",
        ex -> {
          byte[] bytes = servedIndex.indexYaml().getBytes(StandardCharsets.UTF_8);
          ex.sendResponseHeaders(200, bytes.length);
          ex.getResponseBody().write(bytes);
          ex.close();
        });
    repo.createContext(
        "/charts/scaffold-svc-1.0.0.tgz",
        ex -> {
          byte[] bytes = created.archive().archive();
          ex.sendResponseHeaders(200, bytes.length);
          ex.getResponseBody().write(bytes);
          ex.close();
        });
    repo.start();

    try {
      Path localSub = tmp.resolve("local-sub");
      Files.createDirectories(localSub.resolve("templates"));
      Files.writeString(
          localSub.resolve("Chart.yaml"),
          "apiVersion: v2\nname: localsub\nversion: 0.1.0\ntype: application\n");
      Files.writeString(
          localSub.resolve("templates/cm.yaml"),
          "apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: {{ .Release.Name }}-local\ndata:\n  ok: \"1\"\n");

      Path umbrella = tmp.resolve("umbrella");
      Files.createDirectories(umbrella.resolve("templates"));
      Files.writeString(
          umbrella.resolve("Chart.yaml"),
          "apiVersion: v2\nname: umbrella\nversion: 1.0.0\ntype: application\ndependencies:\n"
              + "- name: scaffold-svc\n  version: \"^1.0.0\"\n  repository: \""
              + baseUrl
              + "\"\n"
              + "- name: localsub\n  version: \"0.1.0\"\n  repository: \"file://../localsub\"\n");
      Files.writeString(
          umbrella.resolve("templates/cm.yaml"),
          "apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: {{ .Release.Name }}-root\ndata:\n  ok: \"1\"\n");

      RepositoryConnection repoConn =
          RepositoryConnection.builder(URI.create(baseUrl)).allowInsecureHttp(true).build();
      DependencyResult updated =
          client
              .dependencies()
              .update(
                  DependencyRequest.builder(ChartSource.directory(umbrella))
                      .addArtifact(
                          DependencyArtifact.of(
                              ChartSource.directory(localSub), "file://../localsub"))
                      .addRepository(repoConn)
                      .build());
      assertTrue(updated.lockYaml().orElseThrow().contains("file://../localsub"));
      TemplateResult umbrellaOut =
          client
              .charts()
              .template(TemplateRequest.builder(updated.toChartSource(), "umb", "default").build());
      assertTrue(umbrellaOut.manifest().contains("umb-local"));
      assertTrue(umbrellaOut.manifest().contains("umb-root"));
      assertTrue(umbrellaOut.manifest().contains("scaffold-svc"));
    } finally {
      repo.stop(0);
    }
  }

  @Test
  void exercisesImpersonationOnlineLookupNameTemplateAndReplaceAgainstMockCluster()
      throws Exception {
    Path mockExe = requireOrAssumeMockCluster();
    CreateChartResult created =
        client
            .charts()
            .createChart(
                CreateChartRequest.builder("scaffold-svc")
                    .version("1.0.0")
                    .appVersion("2.0.0")
                    .sourceDateEpochSeconds(1700000000L)
                    .build());
    PostRenderer pr = PostRenderer.builder().addLabel("platform.io/owner", "sdk-test").build();

    Process proc = new ProcessBuilder(mockExe.toString()).start();
    try (BufferedReader reader =
        new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
      Map<String, Object> info = Protocol.decodeValuesMap(reader.readLine());
      ClusterConnection impConn =
          ClusterConnection.fromKubeconfig((String) info.get("kubeconfigYaml"))
              .impersonation(
                  ClusterImpersonation.builder("deployer@corp.example")
                      .addGroup("release-admins")
                      .build())
              .build();
      ReleaseClient releases = client.releases(impConn);
      ValuesInput noSaValues = ValuesInput.builder().set("serviceAccount.create=false").build();
      InstallResult autoInstalled =
          releases.install(
              InstallRequest.builderWithNameTemplate(
                      "sandbox", "gen-rel-ffm", created.toChartSource())
                  .values(noSaValues)
                  .postRenderer(pr)
                  .disableOpenApiValidation(true)
                  .build());
      assertEquals("gen-rel-ffm", autoInstalled.release().name());
      ReleaseRef genRef = ReleaseRef.of("sandbox", "gen-rel-ffm");
      ReleaseMetadataInfo meta = releases.getMetadata(GetReleaseRequest.latest(genRef));
      assertEquals("scaffold-svc", meta.chartName());
      assertEquals(1, meta.revision());
      TemplateResult onlineRendered =
          client
              .charts()
              .template(
                  TemplateRequest.builder(created.toChartSource(), "gen-rel-ffm", "sandbox")
                      .values(noSaValues)
                      .clusterConnection(impConn)
                      .postRenderer(pr)
                      .build());
      assertTrue(onlineRendered.cluster().isPresent());
      assertTrue(onlineRendered.manifest().contains("platform.io/owner: sdk-test"));
      releases.uninstall(UninstallRequest.builder(genRef).keepHistory(true).build());
      InstallResult replaced =
          releases.install(
              InstallRequest.builder(genRef, created.toChartSource())
                  .values(noSaValues)
                  .replace(true)
                  .disableOpenApiValidation(true)
                  .build());
      assertEquals("gen-rel-ffm", replaced.release().name());
    } finally {
      proc.getOutputStream().close();
      proc.destroyForcibly();
    }
  }

  @Test
  void exercisesTwoArgStrvalsEscapingAndTwoMibSetFileOverRealFfm(@TempDir Path tmp)
      throws Exception {
    Path chartDir = writeRichChart(tmp.resolve("values-ffm"), "1.0.0");
    ChartSource src = ChartSource.directory(chartDir);

    // P2-02: two-argument set/setString must preserve commas, backslashes, braces, empty string
    // without creating extra keys!
    ValuesInput escapedVals =
        ValuesInput.builder()
            .setString("message", "hello,extra=world")
            .setString("braces", "{a,b}\\end\\")
            .setString("emptyStr", "")
            .set("scalarComma", "x,injected=y")
            .build();
    CoalesceValuesResult escapedCoalesced =
        client.charts().coalesceValues(new CoalesceValuesRequest(src, escapedVals));
    assertEquals("hello,extra=world", escapedCoalesced.values().get("message"));
    assertEquals("{a,b}\\end\\", escapedCoalesced.values().get("braces"));
    assertEquals("", escapedCoalesced.values().get("emptyStr"));
    assertEquals("x,injected=y", escapedCoalesced.values().get("scalarComma"));
    assertFalse(escapedCoalesced.values().containsKey("extra"));
    assertFalse(escapedCoalesced.values().containsKey("injected"));

    // P2-03: setFile must honor the documented 2 MiB UTF-8 limit end-to-end (64 KiB, 2 MiB,
    // multi-byte UTF-8), while rejecting 2 MiB + 1 byte!
    String content64k = "A".repeat(65_536);
    String content2m = "B".repeat(2 * 1024 * 1024);
    String contentUtf8 = "中文测试🚀,key=val\\{1}\n".repeat(4096);
    Path f64k = tmp.resolve("f64k.txt");
    Path f2m = tmp.resolve("f2m.txt");
    Path fUtf8 = tmp.resolve("futf8.txt");
    Path fTooBig = tmp.resolve("ftoobig.txt");
    Files.writeString(f64k, content64k, StandardCharsets.UTF_8);
    Files.writeString(f2m, content2m, StandardCharsets.UTF_8);
    Files.writeString(fUtf8, contentUtf8, StandardCharsets.UTF_8);
    Files.writeString(fTooBig, "C".repeat(2 * 1024 * 1024 + 1), StandardCharsets.UTF_8);

    assertThrows(
        IllegalArgumentException.class,
        () -> ValuesInput.builder().setFile("tooBig", fTooBig).build());

    CoalesceValuesResult fileRes =
        client
            .charts()
            .coalesceValues(
                new CoalesceValuesRequest(
                    src,
                    ValuesInput.builder()
                        .setFile("blob64k", f64k)
                        .setFile("blob2m", f2m)
                        .setFile("blobUtf8", fUtf8)
                        .build()));
    assertEquals(content64k, fileRes.values().get("blob64k"));
    assertEquals(content2m, fileRes.values().get("blob2m"));
    assertEquals(contentUtf8, fileRes.values().get("blobUtf8"));
  }

  @Test
  void exercisesLayeredNullDeletionHelmPrecedenceAndLegacyValuesOverRealFfm(@TempDir Path tmp)
      throws Exception {
    Path chartDir = tmp.resolve("values-parity-chart");
    Files.createDirectories(chartDir.resolve("templates"));
    Files.writeString(
        chartDir.resolve("Chart.yaml"),
        "apiVersion: v2\nname: demo\nversion: 1.0.0\ntype: application\n");
    Files.writeString(
        chartDir.resolve("values.yaml"),
        "greeting: hello\nnested:\n  keep: default-keep\n  drop: default-drop\n");
    Files.writeString(
        chartDir.resolve("templates/cm.yaml"),
        "apiVersion: v1\nkind: ConfigMap\nmetadata:\n  name: {{ .Release.Name }}\ndata:\n  ok: \"1\"\n");
    ChartSource src = ChartSource.directory(chartDir);

    // 1. Multi-layer explicit null deletes chart defaults across JSON, YAML, Map, and nested keys
    for (ValuesInput input :
        List.of(
            ValuesInput.builder()
                .setJson("{\"greeting\":\"abc\"}")
                .setJson("{\"greeting\":null}")
                .build(),
            ValuesInput.builder().addYaml("greeting: abc\n").addYaml("greeting: null\n").build(),
            ValuesInput.builder().addYaml("greeting: null\n").build(),
            ValuesInput.builder()
                .addYaml("greeting: abc\n")
                .values(java.util.Collections.singletonMap("greeting", null))
                .build())) {
      Map<String, Object> coalesced = client.charts().coalesceValues(src, input).values();
      assertFalse(
          coalesced.containsKey("greeting"),
          "Expected explicit null to delete chart default greeting, got: " + coalesced);
    }

    Map<String, Object> nestedCoalesced =
        client
            .charts()
            .coalesceValues(
                src,
                ValuesInput.builder()
                    .addYaml("nested:\n  keep: kept\n  drop: temp\n")
                    .setJson("{\"nested\":{\"drop\":null}}")
                    .build())
            .values();
    @SuppressWarnings("unchecked")
    Map<String, Object> nested = (Map<String, Object>) nestedCoalesced.get("nested");
    assertEquals("kept", nested.get("keep"));
    assertFalse(nested.containsKey("drop"));

    // 2. Official Helm override precedence independent of Builder call order:
    //    --set-json -> --set -> --set-string -> --set-file -> --set-literal
    Path valFile = tmp.resolve("override.txt");
    Files.writeString(valFile, "file", StandardCharsets.UTF_8);

    assertEquals(
        "string",
        client
            .charts()
            .coalesceValues(
                src,
                ValuesInput.builder().setJson("{\"n\":\"json\"}").setString("n", "string").build())
            .values()
            .get("n"));
    assertEquals(
        "string",
        client
            .charts()
            .coalesceValues(
                src,
                ValuesInput.builder().setString("n", "string").setJson("{\"n\":\"json\"}").build())
            .values()
            .get("n"));
    assertEquals(
        "set",
        client
            .charts()
            .coalesceValues(
                src, ValuesInput.builder().set("n", "set").setJson("{\"n\":\"json\"}").build())
            .values()
            .get("n"));
    assertEquals(
        "file",
        client
            .charts()
            .coalesceValues(
                src,
                ValuesInput.builder()
                    .setFile("n", valFile)
                    .setString("n", "string")
                    .set("n", "set")
                    .setJson("{\"n\":\"json\"}")
                    .build())
            .values()
            .get("n"));
    assertEquals(
        "literal",
        client
            .charts()
            .coalesceValues(
                src,
                ValuesInput.builder()
                    .setLiteral("n", "literal")
                    .setFile("n", valFile)
                    .setString("n", "string")
                    .set("n", "set")
                    .setJson("{\"n\":\"json\"}")
                    .build())
            .values()
            .get("n"));
    // Within same category, later call wins
    assertEquals(
        "second",
        client
            .charts()
            .coalesceValues(
                src,
                ValuesInput.builder()
                    .setJson("{\"n\":\"first\"}")
                    .setJson("{\"n\":\"second\"}")
                    .build())
            .values()
            .get("n"));

    // 3. Legacy 0.1.0 Java types round-trip accurately through real FFM coalesceValues
    long exactLarge = 9007199254740993L;
    assertEquals(
        Long.valueOf(exactLarge),
        client
            .charts()
            .coalesceValues(src, ValuesInput.ofMap(Map.of("n", new AtomicLong(exactLarge))))
            .values()
            .get("n"));
    assertEquals(
        "AQID",
        client
            .charts()
            .coalesceValues(src, ValuesInput.ofMap(Map.of("n", new byte[] {1, 2, 3})))
            .values()
            .get("n"));
    assertEquals(
        "ab",
        client
            .charts()
            .coalesceValues(src, ValuesInput.ofMap(Map.of("n", new char[] {'a', 'b'})))
            .values()
            .get("n"));
  }

  private static Path requireOrAssumeMockCluster() {
    Path mockExe = findMockClusterExecutable();
    if (mockExe == null) {
      if (Boolean.getBoolean("helm.sdk.require.mockcluster")) {
        fail("mockcluster fixture is required when -Dhelm.sdk.require.mockcluster=true");
      }
      Assumptions.assumeTrue(
          false,
          "mockcluster fixture binary not built under native/build; skipping cluster fixture test");
    }
    return mockExe;
  }

  private static long readMockClusterWriteRequests(
      String serverUrl, String caCertificatePem, String bearerToken) throws Exception {
    CertificateFactory cf = CertificateFactory.getInstance("X.509");
    Certificate cert =
        cf.generateCertificate(
            new ByteArrayInputStream(caCertificatePem.getBytes(StandardCharsets.UTF_8)));
    KeyStore ks = KeyStore.getInstance(KeyStore.getDefaultType());
    ks.load(null, null);
    ks.setCertificateEntry("mockcluster-ca", cert);
    TrustManagerFactory tmf =
        TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
    tmf.init(ks);
    SSLContext ssl = SSLContext.getInstance("TLS");
    ssl.init(null, tmf.getTrustManagers(), null);

    HttpClient http = HttpClient.newBuilder().sslContext(ssl).build();
    HttpRequest req =
        HttpRequest.newBuilder(URI.create(serverUrl + "/_test/stats"))
            .header("Authorization", "Bearer " + bearerToken)
            .GET()
            .build();
    HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
    assertEquals(
        200, resp.statusCode(), "Expected mockcluster /_test/stats endpoint to return 200");
    Map<String, Object> stats = Protocol.decodeValuesMap(resp.body());
    return ((Number) stats.get("writeRequests")).longValue();
  }

  @Test
  void exercisesOfflineErgonomicChartOverloads(@TempDir Path tmp) throws Exception {
    Path chartDir = writeRichChart(tmp.resolve("ergo-chart"), "1.0.0");
    PackageResult pkg =
        client.charts().packageChart(chartDir, req -> req.sourceDateEpochSeconds(1700000000L));
    ChartSource memChart = pkg.toChartSource();

    assertEquals(
        "demo", client.charts().show(memChart, ShowSection.CHART).metadata().orElseThrow().name());
    assertTrue(client.charts().lint(memChart, "sandbox", req -> req.strict(false)).passed());

    TemplateResult rendered =
        client
            .charts()
            .template(
                memChart,
                "ergo-rel",
                "sandbox",
                req ->
                    req.valuesYaml("message: from-yaml\n")
                        .configureValues(v -> v.set("replicaCount", 3))
                        .configurePostRenderer(p -> p.addLabel("ergo.example.com/layer", "kept")));
    assertTrue(rendered.manifest().contains("message: from-yaml"));
    assertTrue(rendered.manifest().contains("replicas: 3"));
    assertTrue(rendered.manifest().contains("ergo.example.com/layer: kept"));
  }

  @Test
  void exercisesMockClusterErgonomicAndGuardrailZeroWrite(@TempDir Path tmp) throws Exception {
    Path mockExe = requireOrAssumeMockCluster();
    Path chartDir = writeRichChart(tmp.resolve("ergo-cluster-chart"), "1.0.0");
    PackageResult pkg =
        client.charts().packageChart(chartDir, req -> req.sourceDateEpochSeconds(1700000000L));
    ChartSource memChart = pkg.toChartSource();

    Process proc = new ProcessBuilder(mockExe.toString()).start();
    try (BufferedReader reader =
        new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
      Map<String, Object> info = Protocol.decodeValuesMap(reader.readLine());
      String serverUrl = (String) info.get("serverUrl");
      String caPem = (String) info.get("caCertificatePem");
      String bearerToken = (String) info.get("bearerToken");
      ReleaseClient releases =
          client.releases(ClusterConnection.ofKubeconfig((String) info.get("kubeconfigYaml")));
      ReleaseRef ref = ReleaseRef.of("sandbox", "ergo-app");

      // F1 real FFM proof: strictApplicationProfile + configureGuardrails(maxResources(10))
      // rejects the chart's Ingress and produces ZERO HTTP write requests against the cluster API.
      HelmException rejected =
          assertThrows(
              HelmException.class,
              () ->
                  releases.install(
                      ref,
                      memChart,
                      req ->
                          req.guardrails(GuardrailPolicy.strictApplicationProfile())
                              .configureGuardrails(g -> g.maxResources(10))
                              .skipCrds(true)
                              .disableOpenApiValidation(true)));
      assertEquals(HelmErrorCode.POLICY_VIOLATION, rejected.errorCode());
      assertEquals(MutationOutcome.NOT_ATTEMPTED, rejected.mutationOutcome().orElseThrow());
      assertEquals(0L, readMockClusterWriteRequests(serverUrl, caPem, bearerToken));
      assertEquals(0, releases.listInNamespace("sandbox").total());

      // Positive control: installing without Ingress-blocking guardrails performs real writes and
      // preserves layered YAML + --set-string values.
      InstallResult installed =
          releases.install(
              ref,
              memChart,
              req ->
                  req.valuesYaml("message: v1-yaml\n")
                      .configureValues(v -> v.setString("code", "007"))
                      .skipCrds(true)
                      .disableOpenApiValidation(true));
      assertEquals(1, installed.release().revision());
      assertTrue(readMockClusterWriteRequests(serverUrl, caPem, bearerToken) > 0L);
      assertEquals(1, releases.listInNamespace("sandbox").total());
      assertEquals(1, releases.get(ref).release().revision());
      assertEquals("demo", releases.getMetadata(ref).chartName());
      Map<String, Object> supplied = releases.getValues(ref, ReleaseValuesMode.SUPPLIED).values();
      assertEquals("v1-yaml", supplied.get("message"));
      assertEquals("007", supplied.get("code"));
      assertEquals("COMPLETE", releases.status(ref).completion());
      assertTrue(releases.readiness(ref).allReady());

      releases.upgrade(
          ref,
          memChart,
          req ->
              req.valuesYaml("message: v2-yaml\n")
                  .configureValues(v -> v.setString("code", "008"))
                  .skipCrds(true)
                  .disableOpenApiValidation(true));
      assertEquals(2, releases.get(ref).release().revision());
      releases.uninstall(ref);
      assertEquals(0, releases.listInNamespace("sandbox").total());
    } finally {
      proc.getOutputStream().close();
      proc.destroyForcibly();
    }
  }

  static Path writeRichChart(Path dir, String version) throws IOException {
    Files.createDirectories(dir.resolve("templates"));
    Files.createDirectories(dir.resolve("crds"));
    Files.writeString(
        dir.resolve("Chart.yaml"),
        "apiVersion: v2\nname: demo\nversion: "
            + version
            + "\ntype: application\ndescription: demo chart\n");
    Files.writeString(
        dir.resolve("values.yaml"), "message: default-msg\nreplicaCount: 1\ncode: \"000\"\n");
    Files.writeString(dir.resolve("README.md"), "# Demo Chart\n");
    Files.writeString(
        dir.resolve("values.schema.json"),
        "{\"type\":\"object\",\"properties\":{\"replicaCount\":{\"type\":\"integer\",\"minimum\":0}}}\n");
    Files.writeString(
        dir.resolve("crds/example-crd.yaml"),
        "apiVersion: apiextensions.k8s.io/v1\nkind: CustomResourceDefinition\nmetadata:\n  name: demos.example.com\n");
    Files.writeString(
        dir.resolve("templates/NOTES.txt"),
        "Installed {{ .Release.Name }} in {{ .Release.Namespace }}\n");
    Files.writeString(
        dir.resolve("templates/resources.yaml"),
        """
        apiVersion: v1
        kind: ConfigMap
        metadata:
          name: {{ .Release.Name }}-cm
        data:
          message: {{ .Values.message | quote }}
          code: {{ .Values.code | quote }}
        ---
        apiVersion: apps/v1
        kind: Deployment
        metadata:
          name: {{ .Release.Name }}-web
        spec:
          replicas: {{ .Values.replicaCount }}
          selector:
            matchLabels:
              app: demo
          template:
            metadata:
              labels:
                app: demo
            spec:
              containers:
              - name: web
                image: busybox:1.36
        ---
        apiVersion: networking.k8s.io/v1
        kind: Ingress
        metadata:
          name: {{ .Release.Name }}-ing
        spec:
          rules:
          - host: demo.local
        """);
    return dir;
  }
}
