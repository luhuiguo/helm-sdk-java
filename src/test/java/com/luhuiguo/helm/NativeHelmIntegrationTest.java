// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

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
    assertEquals(45, caps.operations().size());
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
    boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    Path candidate =
        Path.of("native", "build", windows ? "mockcluster.exe" : "mockcluster").toAbsolutePath();
    return Files.isRegularFile(candidate) ? candidate : null;
  }

  @Test
  void exercisesFullClusterLifecycleGuardrailsAndSsaAgainstMockCluster(@TempDir Path tmp)
      throws Exception {
    Path mockExe = findMockClusterExecutable();
    if (mockExe == null) {
      return; // Executed whenever native/build/mockcluster[.exe] is built
    }

    Path chartDir = writeRichChart(tmp.resolve("cluster-chart"), "1.0.0");
    PackageResult pkg = client.charts().packageChart(PackageRequest.of(chartDir));
    ChartSource memChart = ChartSource.fromPackage(pkg);

    Process proc = new ProcessBuilder(mockExe.toString()).start();
    try (BufferedReader reader =
        new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
      JsonNode info = JsonMapper.builder().build().readTree(reader.readLine());
      ClusterConnection conn =
          ClusterConnection.fromKubeconfig(info.get("kubeconfigYaml").asString()).build();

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
                  .skipCrds(true)
                  .disableOpenApiValidation(true)
                  .build());
      assertEquals(1, installed.release().revision());
      assertEquals(ReleaseStatus.DEPLOYED, installed.release().status());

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

      // 6. Rollback & Uninstall
      assertFalse(
          releases.previewRollback(RollbackPreviewRequest.of(ref, 1)).resources().isEmpty());
      RollbackResult rolled = releases.rollback(RollbackRequest.builder(ref, 1).build());
      assertEquals(4, rolled.release().revision());

      assertFalse(releases.previewUninstall(UninstallPreviewRequest.of(ref)).resources().isEmpty());
      releases.uninstall(UninstallRequest.builder(ref).build());
    } finally {
      proc.getOutputStream().close();
      proc.destroyForcibly();
    }
  }

  @Test
  void warnsWithoutBlockingAgainstOlderClusterAndCapturesServerWarnings(@TempDir Path tmp)
      throws Exception {
    Path mockExe = findMockClusterExecutable();
    if (mockExe == null) {
      return;
    }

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
      JsonNode info = JsonMapper.builder().build().readTree(reader.readLine());
      ClusterConnection conn =
          ClusterConnection.fromKubeconfig(info.get("kubeconfigYaml").asString()).build();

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

    // 3. Impersonated cluster + online template lookup + nameTemplate + replace via real FFM
    Path mockExe = findMockClusterExecutable();
    if (mockExe != null) {
      Process proc = new ProcessBuilder(mockExe.toString()).start();
      try (BufferedReader reader =
          new BufferedReader(
              new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
        JsonNode info = JsonMapper.builder().build().readTree(reader.readLine());
        ClusterConnection impConn =
            ClusterConnection.fromKubeconfig(info.get("kubeconfigYaml").asString())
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
