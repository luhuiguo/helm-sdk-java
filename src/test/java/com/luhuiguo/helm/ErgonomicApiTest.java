// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.luhuiguo.helm.chart.ChartClient;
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
import com.luhuiguo.helm.cluster.ClusterVersionInfo;
import com.luhuiguo.helm.dependency.DependencyClient;
import com.luhuiguo.helm.dependency.DependencyListResult;
import com.luhuiguo.helm.dependency.DependencyRequest;
import com.luhuiguo.helm.dependency.DependencyResult;
import com.luhuiguo.helm.internal.DefaultHelmClient;
import com.luhuiguo.helm.oci.ListOciReferrersRequest;
import com.luhuiguo.helm.oci.OciChartDescriptor;
import com.luhuiguo.helm.oci.OciChartRequest;
import com.luhuiguo.helm.oci.OciChartSelector;
import com.luhuiguo.helm.oci.OciClient;
import com.luhuiguo.helm.oci.OciReferrerListResult;
import com.luhuiguo.helm.oci.OciRegistryConnection;
import com.luhuiguo.helm.oci.OciTagListResult;
import com.luhuiguo.helm.oci.PullAndVerifyOciChartRequest;
import com.luhuiguo.helm.oci.PullOciArtifactRequest;
import com.luhuiguo.helm.oci.PullOciArtifactResult;
import com.luhuiguo.helm.oci.PullOciChartResult;
import com.luhuiguo.helm.oci.PushOciArtifactRequest;
import com.luhuiguo.helm.oci.PushOciArtifactResult;
import com.luhuiguo.helm.oci.PushOciChartRequest;
import com.luhuiguo.helm.oci.PushOciChartResult;
import com.luhuiguo.helm.oci.VerifiedOciChartResult;
import com.luhuiguo.helm.provenance.PackageAndSignRequest;
import com.luhuiguo.helm.provenance.PackageAndSignResult;
import com.luhuiguo.helm.provenance.ProvenanceClient;
import com.luhuiguo.helm.provenance.SignChartRequest;
import com.luhuiguo.helm.provenance.SignChartResult;
import com.luhuiguo.helm.provenance.VerifyProvenanceRequest;
import com.luhuiguo.helm.provenance.VerifyProvenanceResult;
import com.luhuiguo.helm.release.ApplyMethod;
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
import com.luhuiguo.helm.release.PreviewMode;
import com.luhuiguo.helm.release.PreviewResult;
import com.luhuiguo.helm.release.ReleaseClient;
import com.luhuiguo.helm.release.ReleaseContentResult;
import com.luhuiguo.helm.release.ReleaseContentSection;
import com.luhuiguo.helm.release.ReleaseMetadataInfo;
import com.luhuiguo.helm.release.ReleaseMetadataResult;
import com.luhuiguo.helm.release.ReleasePage;
import com.luhuiguo.helm.release.ReleaseReadinessResult;
import com.luhuiguo.helm.release.ReleaseRef;
import com.luhuiguo.helm.release.ReleaseStatus;
import com.luhuiguo.helm.release.ReleaseStatusResult;
import com.luhuiguo.helm.release.ReleaseSummary;
import com.luhuiguo.helm.release.ReleaseTestHookPolicy;
import com.luhuiguo.helm.release.ReleaseTestOutcome;
import com.luhuiguo.helm.release.ReleaseTestRequest;
import com.luhuiguo.helm.release.ReleaseTestResult;
import com.luhuiguo.helm.release.ReleaseValuesMode;
import com.luhuiguo.helm.release.ReleaseValuesResult;
import com.luhuiguo.helm.release.RollbackPreviewRequest;
import com.luhuiguo.helm.release.RollbackRequest;
import com.luhuiguo.helm.release.RollbackResult;
import com.luhuiguo.helm.release.ServerSideUpgradePreviewRequest;
import com.luhuiguo.helm.release.ServerSideUpgradeRequest;
import com.luhuiguo.helm.release.ServerSideUpgradeResult;
import com.luhuiguo.helm.release.UninstallPreviewRequest;
import com.luhuiguo.helm.release.UninstallRequest;
import com.luhuiguo.helm.release.UninstallResult;
import com.luhuiguo.helm.release.UpgradePreviewRequest;
import com.luhuiguo.helm.release.UpgradeRequest;
import com.luhuiguo.helm.release.UpgradeResult;
import com.luhuiguo.helm.release.WaitStrategy;
import com.luhuiguo.helm.repository.GenerateRepositoryIndexRequest;
import com.luhuiguo.helm.repository.GenerateRepositoryIndexResult;
import com.luhuiguo.helm.repository.PullAndVerifyRepositoryChartRequest;
import com.luhuiguo.helm.repository.PullRepositoryChartRequest;
import com.luhuiguo.helm.repository.PullRepositoryChartResult;
import com.luhuiguo.helm.repository.RepositoryChartEntry;
import com.luhuiguo.helm.repository.RepositoryClient;
import com.luhuiguo.helm.repository.RepositoryConnection;
import com.luhuiguo.helm.repository.ResolveRepositoryChartRequest;
import com.luhuiguo.helm.repository.ResolveRepositoryChartResult;
import com.luhuiguo.helm.repository.SearchRepositoryChartsRequest;
import com.luhuiguo.helm.repository.SearchRepositoryChartsResult;
import com.luhuiguo.helm.repository.VerifiedRepositoryChartResult;
import java.io.IOException;
import java.io.StringWriter;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class ErgonomicApiTest {
  private static final String SHA_A = "a".repeat(64);
  private static final String SHA_B = "b".repeat(64);
  private static final String DIGEST_A = "sha256:" + SHA_A;
  private static final byte[] ARCHIVE_BYTES = "tgz-bytes".getBytes(StandardCharsets.UTF_8);
  private static final String ARCHIVE_SHA = sha256Hex(ARCHIVE_BYTES);
  private static final ChartSource ARCHIVE_SOURCE = ChartSource.archive(ARCHIVE_BYTES);
  private static final PackageResult SAMPLE_PACKAGE =
      new PackageResult("orders-1.0.0.tgz", ARCHIVE_BYTES, ARCHIVE_SHA);
  private static final ReleaseRef DEMO_REF = ReleaseRef.of("prod", "orders");
  private static final ClusterVersionInfo SAMPLE_CLUSTER =
      new ClusterVersionInfo(
          ClusterCompatibility.WITHIN_SUPPORTED_RANGE,
          Optional.of("v1.36.0"),
          Optional.of("1"),
          Optional.of("36"),
          Optional.empty(),
          List.of());
  private static final ReleaseSummary SAMPLE_SUMMARY =
      new ReleaseSummary(
          "orders",
          "prod",
          1,
          ReleaseStatus.DEPLOYED,
          "orders",
          "1.0.0",
          Optional.empty(),
          Optional.empty(),
          ApplyMethod.SERVER_SIDE,
          Optional.empty(),
          Optional.empty(),
          Optional.empty(),
          Map.of());

  private static String sha256Hex(byte[] data) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
    } catch (NoSuchAlgorithmException e) {
      throw new AssertionError(e);
    }
  }

  private record Call(String method, Object request) {}

  private static void assertSingleCall(
      List<Call> calls, String expectedMethod, Object expectedRequest) {
    assertEquals(1, calls.size(), "expected exactly one delegation call");
    assertEquals(expectedMethod, calls.get(0).method());
    assertEquals(expectedRequest, calls.get(0).request());
    calls.clear();
  }

  @Test
  void chartClientDefaultOverloadsVerifyMethodCountRequestReturnAndErrors() {
    List<Call> calls = new ArrayList<>();
    RecordingChartClient charts = new RecordingChartClient(calls);
    Path chartPath = Path.of("demo-chart").toAbsolutePath();

    assertSame(charts.showResult, charts.show(ARCHIVE_SOURCE, ShowSection.ALL));
    assertSingleCall(calls, "show", ShowRequest.of(ARCHIVE_SOURCE, ShowSection.ALL));

    assertSame(charts.templateResult, charts.template(ARCHIVE_SOURCE, "orders", "prod"));
    assertSingleCall(
        calls, "template", TemplateRequest.builder(ARCHIVE_SOURCE, "orders", "prod").build());

    assertSame(
        charts.templateResult,
        charts.template(
            ARCHIVE_SOURCE,
            "orders",
            "prod",
            req ->
                req.configureValues(v -> v.addYaml("replicaCount: 2\n").set("service.port", 8080))
                    .configurePostRenderer(p ->
                        p.strategy(PostRenderStrategy.NO_HOOKS)
                            .addLabel("managed-by", "helm-sdk-java"))
                    .strict(true)));
    assertSingleCall(
        calls,
        "template",
        TemplateRequest.builder(ARCHIVE_SOURCE, "orders", "prod")
            .values(
                ValuesInput.builder()
                    .addYaml("replicaCount: 2\n")
                    .set("service.port", 8080)
                    .build())
            .postRenderer(
                PostRenderer.builder()
                    .strategy(PostRenderStrategy.NO_HOOKS)
                    .addLabel("managed-by", "helm-sdk-java")
                    .build())
            .strict(true)
            .build());

    assertSame(charts.packageResult, charts.packageChart(chartPath));
    assertSingleCall(calls, "packageChart", PackageRequest.of(chartPath));

    assertSame(
        charts.packageResult,
        charts.packageChart(
            chartPath, req -> req.sourceDateEpochSeconds(1700000000L).version("1.2.3")));
    assertSingleCall(
        calls,
        "packageChart",
        PackageRequest.builder(chartPath)
            .sourceDateEpochSeconds(1700000000L)
            .version("1.2.3")
            .build());

    assertSame(charts.lintResult, charts.lint(ARCHIVE_SOURCE, "prod"));
    assertSingleCall(calls, "lint", LintRequest.builder(ARCHIVE_SOURCE, "prod").build());

    assertSame(
        charts.lintResult,
        charts.lint(
            ARCHIVE_SOURCE,
            "prod",
            req ->
                req.configureValues(v -> v.set("replicaCount", 3))
                    .strict(true)
                    .withSubcharts(true)));
    assertSingleCall(
        calls,
        "lint",
        LintRequest.builder(ARCHIVE_SOURCE, "prod")
            .values(ValuesInput.builder().set("replicaCount", 3).build())
            .strict(true)
            .withSubcharts(true)
            .build());

    assertSame(
        charts.lintResult,
        charts.lint(ARCHIVE_SOURCE, "prod", req -> req.valuesYaml("replicaCount: 4\n")));
    assertSingleCall(
        calls,
        "lint",
        LintRequest.builder(ARCHIVE_SOURCE, "prod")
            .values(ValuesInput.ofYaml("replicaCount: 4\n"))
            .build());

    ValuesInput vals = ValuesInput.ofYaml("a: 1\n");
    assertSame(charts.coalesceResult, charts.coalesceValues(ARCHIVE_SOURCE, vals));
    assertSingleCall(calls, "coalesceValues", CoalesceValuesRequest.of(ARCHIVE_SOURCE, vals));

    assertSame(charts.coalesceResult, charts.coalesceValues(ARCHIVE_SOURCE, v -> v.set("a", 1)));
    assertSingleCall(
        calls,
        "coalesceValues",
        CoalesceValuesRequest.of(ARCHIVE_SOURCE, ValuesInput.builder().set("a", 1).build()));

    assertSame(charts.validateResult, charts.validateValues(ARCHIVE_SOURCE, vals));
    assertSingleCall(calls, "validateValues", ValidateValuesRequest.of(ARCHIVE_SOURCE, vals));

    assertSame(charts.validateResult, charts.validateValues(ARCHIVE_SOURCE, v -> v.set("a", 1)));
    assertSingleCall(
        calls,
        "validateValues",
        ValidateValuesRequest.of(ARCHIVE_SOURCE, ValuesInput.builder().set("a", 1).build()));

    assertSame(charts.createResult, charts.createChart("orders"));
    assertSingleCall(calls, "createChart", CreateChartRequest.of("orders"));

    assertSame(
        charts.createResult,
        charts.createChart("orders", req -> req.version("0.2.0").appVersion("2.0.0")));
    assertSingleCall(
        calls,
        "createChart",
        CreateChartRequest.builder("orders").version("0.2.0").appVersion("2.0.0").build());

    // Invalid operator returns and callback exceptions must NOT invoke underlying client
    assertThrows(
        NullPointerException.class, () -> charts.coalesceValues(ARCHIVE_SOURCE, v -> null));
    assertThrows(
        IllegalArgumentException.class,
        () -> charts.coalesceValues(ARCHIVE_SOURCE, v -> ValuesInput.builder().set("x", 1)));
    assertThrows(
        NullPointerException.class, () -> charts.validateValues(ARCHIVE_SOURCE, v -> null));
    assertThrows(
        IllegalArgumentException.class,
        () -> charts.validateValues(ARCHIVE_SOURCE, v -> ValuesInput.builder().set("x", 1)));
    assertThrows(
        IllegalStateException.class,
        () ->
            charts.lint(
                ARCHIVE_SOURCE,
                "prod",
                req -> {
                  throw new IllegalStateException("boom");
                }));
    assertTrue(calls.isEmpty());

    // Underlying exception propagates verbatim after exactly one call
    HelmException expectedFailure = new HelmException(HelmErrorCode.INVALID_REQUEST, "bad chart");
    charts.nextFailure = expectedFailure;
    HelmException thrown =
        assertThrows(HelmException.class, () -> charts.show(ARCHIVE_SOURCE, ShowSection.CHART));
    assertSame(expectedFailure, thrown);
    assertSingleCall(calls, "show", ShowRequest.of(ARCHIVE_SOURCE, ShowSection.CHART));
  }

  @Test
  void releaseClientDefaultOverloadsVerifyMethodCountRequestReturnAndErrors() {
    List<Call> calls = new ArrayList<>();
    RecordingReleaseClient releases = new RecordingReleaseClient(calls);

    assertSame(releases.listResult, releases.listInNamespace("prod"));
    assertSingleCall(calls, "list", ListReleasesRequest.inNamespace("prod").build());

    assertSame(
        releases.listResult,
        releases.listInNamespace(
            "prod", req -> req.statuses(EnumSet.of(ReleaseStatus.DEPLOYED)).limit(25)));
    assertSingleCall(
        calls,
        "list",
        ListReleasesRequest.inNamespace("prod")
            .statuses(EnumSet.of(ReleaseStatus.DEPLOYED))
            .limit(25)
            .build());

    assertSame(releases.listResult, releases.listAllNamespaces());
    assertSingleCall(calls, "list", ListReleasesRequest.allNamespaces().build());

    assertSame(releases.listResult, releases.listAllNamespaces(req -> req.filter("^orders")));
    assertSingleCall(calls, "list", ListReleasesRequest.allNamespaces().filter("^orders").build());

    assertSame(releases.historyResult, releases.history(DEMO_REF));
    assertSingleCall(calls, "history", HistoryRequest.of(DEMO_REF));

    assertSame(releases.getResult, releases.get(DEMO_REF));
    assertSingleCall(calls, "get", GetReleaseRequest.latest(DEMO_REF));

    assertSame(releases.getMetadataResult, releases.getMetadata(DEMO_REF));
    assertSingleCall(calls, "getMetadata", GetReleaseRequest.latest(DEMO_REF));

    assertSame(releases.getValuesResult, releases.getValues(DEMO_REF, ReleaseValuesMode.COMPUTED));
    assertSingleCall(
        calls, "getValues", GetReleaseValuesRequest.latest(DEMO_REF, ReleaseValuesMode.COMPUTED));

    assertSame(
        releases.getContentResult, releases.getContent(DEMO_REF, ReleaseContentSection.MANIFEST));
    assertSingleCall(
        calls,
        "getContent",
        GetReleaseContentRequest.latest(DEMO_REF, ReleaseContentSection.MANIFEST));

    assertSame(releases.statusResult, releases.status(DEMO_REF));
    assertSingleCall(calls, "status", GetReleaseRequest.latest(DEMO_REF));

    assertSame(releases.readinessResult, releases.readiness(DEMO_REF));
    assertSingleCall(calls, "readiness", GetReleaseRequest.latest(DEMO_REF));

    assertSame(releases.diffResult, releases.diffRevisions(DEMO_REF, 1, 2));
    assertSingleCall(calls, "diffRevisions", DiffReleaseRevisionsRequest.of(DEMO_REF, 1, 2));

    assertSame(releases.installResult, releases.install(DEMO_REF, ARCHIVE_SOURCE));
    assertSingleCall(calls, "install", InstallRequest.builder(DEMO_REF, ARCHIVE_SOURCE).build());

    assertSame(
        releases.installResult,
        releases.install(
            DEMO_REF,
            ARCHIVE_SOURCE,
            req ->
                req.configureValues(v -> v.set("replicaCount", 2))
                    .configurePostRenderer(p -> p.addLabel("env", "prod"))
                    .configureGuardrails(g -> g.maxResources(10).disallowCrds(true))
                    .createNamespace(true)
                    .waitStrategy(WaitStrategy.WATCHER)));
    assertSingleCall(
        calls,
        "install",
        InstallRequest.builder(DEMO_REF, ARCHIVE_SOURCE)
            .values(ValuesInput.builder().set("replicaCount", 2).build())
            .postRenderer(PostRenderer.builder().addLabel("env", "prod").build())
            .guardrails(GuardrailPolicy.builder().maxResources(10).disallowCrds(true).build())
            .createNamespace(true)
            .waitStrategy(WaitStrategy.WATCHER)
            .build());

    assertSame(releases.upgradeResult, releases.upgrade(DEMO_REF, ARCHIVE_SOURCE));
    assertSingleCall(calls, "upgrade", UpgradeRequest.builder(DEMO_REF, ARCHIVE_SOURCE).build());

    assertSame(
        releases.upgradeResult,
        releases.upgrade(
            DEMO_REF,
            ARCHIVE_SOURCE,
            req ->
                req.configureValues(v -> v.addYaml("replicaCount: 3\n"))
                    .configurePostRenderer(p -> p.addAnnotation("team", "core"))
                    .configureGuardrails(g -> g.disallowExternalServiceExposure(true))
                    .installIfMissing(true)));
    assertSingleCall(
        calls,
        "upgrade",
        UpgradeRequest.builder(DEMO_REF, ARCHIVE_SOURCE)
            .values(ValuesInput.ofYaml("replicaCount: 3\n"))
            .postRenderer(PostRenderer.builder().addAnnotation("team", "core").build())
            .guardrails(GuardrailPolicy.builder().disallowExternalServiceExposure(true).build())
            .installIfMissing(true)
            .build());

    assertSame(releases.rollbackResult, releases.rollback(DEMO_REF, 1));
    assertSingleCall(calls, "rollback", RollbackRequest.builder(DEMO_REF, 1).build());

    assertSame(
        releases.rollbackResult,
        releases.rollback(
            DEMO_REF,
            1,
            req ->
                req.fieldManager("platform")
                    .configureGuardrails(g -> g.requireHelmOwnership(true))));
    assertSingleCall(
        calls,
        "rollback",
        RollbackRequest.builder(DEMO_REF, 1)
            .fieldManager("platform")
            .guardrails(GuardrailPolicy.builder().requireHelmOwnership(true).build())
            .build());

    assertSame(releases.uninstallResult, releases.uninstall(DEMO_REF));
    assertSingleCall(calls, "uninstall", UninstallRequest.builder(DEMO_REF).build());

    assertSame(
        releases.uninstallResult,
        releases.uninstall(
            DEMO_REF,
            req -> req.keepHistory(true).configureGuardrails(g -> g.expectedLatestRevision(2))));
    assertSingleCall(
        calls,
        "uninstall",
        UninstallRequest.builder(DEMO_REF)
            .keepHistory(true)
            .guardrails(GuardrailPolicy.builder().expectedLatestRevision(2).build())
            .build());

    assertSame(releases.testResult, releases.test(DEMO_REF));
    assertSingleCall(calls, "test", ReleaseTestRequest.builder(DEMO_REF).build());

    assertSame(
        releases.testResult,
        releases.test(
            DEMO_REF,
            req -> req.captureLogs(true).configureGuardrails(g -> g.requireHelmOwnership(true))));
    assertSingleCall(
        calls,
        "test",
        ReleaseTestRequest.builder(DEMO_REF)
            .captureLogs(true)
            .guardrails(GuardrailPolicy.builder().requireHelmOwnership(true).build())
            .build());

    assertSame(releases.previewInstallResult, releases.previewInstall(DEMO_REF, ARCHIVE_SOURCE));
    assertSingleCall(
        calls, "previewInstall", InstallPreviewRequest.builder(DEMO_REF, ARCHIVE_SOURCE).build());

    assertSame(
        releases.previewInstallResult,
        releases.previewInstall(
            DEMO_REF,
            ARCHIVE_SOURCE,
            req ->
                req.mode(PreviewMode.SERVER_DRY_RUN)
                    .configureValues(v -> v.set("k", "v"))
                    .configurePostRenderer(p -> p.addLabel("a", "b"))
                    .configureGuardrails(g -> g.maxResources(5))));
    assertSingleCall(
        calls,
        "previewInstall",
        InstallPreviewRequest.builder(DEMO_REF, ARCHIVE_SOURCE)
            .mode(PreviewMode.SERVER_DRY_RUN)
            .values(ValuesInput.builder().set("k", "v").build())
            .postRenderer(PostRenderer.builder().addLabel("a", "b").build())
            .guardrails(GuardrailPolicy.builder().maxResources(5).build())
            .build());

    assertSame(releases.previewUpgradeResult, releases.previewUpgrade(DEMO_REF, ARCHIVE_SOURCE));
    assertSingleCall(
        calls, "previewUpgrade", UpgradePreviewRequest.builder(DEMO_REF, ARCHIVE_SOURCE).build());

    assertSame(
        releases.previewUpgradeResult,
        releases.previewUpgrade(
            DEMO_REF,
            ARCHIVE_SOURCE,
            req ->
                req.configureValues(v -> v.set("k", "v2"))
                    .configurePostRenderer(p -> p.addAnnotation("x", "y"))
                    .configureGuardrails(g -> g.disallowCrds(true))));
    assertSingleCall(
        calls,
        "previewUpgrade",
        UpgradePreviewRequest.builder(DEMO_REF, ARCHIVE_SOURCE)
            .values(ValuesInput.builder().set("k", "v2").build())
            .postRenderer(PostRenderer.builder().addAnnotation("x", "y").build())
            .guardrails(GuardrailPolicy.builder().disallowCrds(true).build())
            .build());

    assertSame(releases.previewRollbackResult, releases.previewRollback(DEMO_REF, 1));
    assertSingleCall(calls, "previewRollback", RollbackPreviewRequest.of(DEMO_REF, 1));

    assertSame(releases.previewUninstallResult, releases.previewUninstall(DEMO_REF));
    assertSingleCall(calls, "previewUninstall", UninstallPreviewRequest.of(DEMO_REF));

    ServerSideUpgradePreviewRequest ssaSpec =
        ServerSideUpgradePreviewRequest.builder(DEMO_REF, ARCHIVE_SOURCE)
            .fieldManager("my-platform")
            .configureValues(v -> v.set("replicas", 2))
            .build();
    assertSame(releases.ssaUpgradeResult, releases.upgradeServerSide(ssaSpec, SHA_A));
    assertSingleCall(
        calls, "upgradeServerSide", ServerSideUpgradeRequest.builder(ssaSpec, SHA_A).build());

    assertSame(
        releases.ssaUpgradeResult,
        releases.upgradeServerSide(
            ssaSpec, SHA_A, req -> req.rollbackOnFailure(true).cleanupOnFail(true)));
    assertSingleCall(
        calls,
        "upgradeServerSide",
        ServerSideUpgradeRequest.builder(ssaSpec, SHA_A)
            .rollbackOnFailure(true)
            .cleanupOnFail(true)
            .build());

    // Callback validation error triggers zero calls; underlying error propagates cleanly
    assertThrows(
        IllegalArgumentException.class,
        () -> releases.install(DEMO_REF, ARCHIVE_SOURCE, req -> req.hideSecret(true)));
    assertTrue(calls.isEmpty());

    HelmException expectedFailure = new HelmException(HelmErrorCode.POLICY_VIOLATION, "blocked");
    releases.nextFailure = expectedFailure;
    HelmException thrown =
        assertThrows(HelmException.class, () -> releases.install(DEMO_REF, ARCHIVE_SOURCE));
    assertSame(expectedFailure, thrown);
    assertSingleCall(calls, "install", InstallRequest.builder(DEMO_REF, ARCHIVE_SOURCE).build());
  }

  @Test
  void repositoryOciDependencyProvenanceAndRootOverloadsVerifyMethodCountReturnAndErrors() {
    List<Call> calls = new ArrayList<>();

    RecordingHelmClient helm = new RecordingHelmClient(calls);
    URI baseUrl = URI.create("https://charts.example.com/repo");
    assertSame(
        helm.indexResult,
        helm.generateRepositoryIndex(
            req -> req.baseUrl(baseUrl).generatedAtEpochSeconds(1700000000L)));
    assertSingleCall(
        calls,
        "generateRepositoryIndex",
        GenerateRepositoryIndexRequest.builder()
            .baseUrl(baseUrl)
            .generatedAtEpochSeconds(1700000000L)
            .build());

    RecordingRepositoryClient repo = new RecordingRepositoryClient(calls);
    assertSame(repo.searchResult, repo.search());
    assertSingleCall(calls, "search", SearchRepositoryChartsRequest.builder().build());
    assertSame(repo.searchResult, repo.search("orders"));
    assertSingleCall(
        calls, "search", SearchRepositoryChartsRequest.builder().query("orders").build());
    assertSame(repo.searchResult, repo.search(req -> req.query("orders").limit(10)));
    assertSingleCall(
        calls, "search", SearchRepositoryChartsRequest.builder().query("orders").limit(10).build());

    assertSame(repo.resolveResult, repo.resolve("orders"));
    assertSingleCall(calls, "resolve", ResolveRepositoryChartRequest.builder("orders").build());
    assertSame(
        repo.resolveResult,
        repo.resolve("orders", req -> req.version("^1.0.0").includeDevel(true)));
    assertSingleCall(
        calls,
        "resolve",
        ResolveRepositoryChartRequest.builder("orders")
            .version("^1.0.0")
            .includeDevel(true)
            .build());

    assertSame(repo.pullResult, repo.pull("orders"));
    assertSingleCall(calls, "pull", PullRepositoryChartRequest.builder("orders").build());
    assertSame(
        repo.pullResult, repo.pull("orders", req -> req.version("1.2.3").fetchProvenance(true)));
    assertSingleCall(
        calls,
        "pull",
        PullRepositoryChartRequest.builder("orders")
            .version("1.2.3")
            .fetchProvenance(true)
            .build());

    byte[] pubKey = "pub-key".getBytes(StandardCharsets.UTF_8);
    PullRepositoryChartRequest pullReq =
        PullRepositoryChartRequest.builder("orders").version("1.2.3").build();
    assertSame(
        repo.pullAndVerifyResult, repo.pullAndVerify(pullReq, req -> req.publicKeyBytes(pubKey)));
    assertSingleCall(
        calls,
        "pullAndVerify",
        PullAndVerifyRepositoryChartRequest.builder(pullReq).publicKeyBytes(pubKey).build());

    RecordingOciClient oci = new RecordingOciClient(calls);
    assertSame(oci.listTagsResult, oci.listTags());
    assertSingleCall(calls, "listTags", 0);

    OciChartSelector tagSel = OciChartSelector.tag("1.2.3");
    assertSame(oci.resolveResult, oci.resolve(tagSel));
    assertSingleCall(calls, "resolve", OciChartRequest.of(tagSel));
    assertSame(oci.resolveResult, oci.resolve(tagSel, req -> req.expectedManifestSha256(SHA_A)));
    assertSingleCall(
        calls, "resolve", OciChartRequest.builder(tagSel).expectedManifestSha256(SHA_A).build());

    assertSame(oci.pullResult, oci.pull(tagSel));
    assertSingleCall(calls, "pull", OciChartRequest.of(tagSel));
    assertSame(oci.pullResult, oci.pull(tagSel, req -> req.expectedArchiveSha256(SHA_A)));
    assertSingleCall(
        calls, "pull", OciChartRequest.builder(tagSel).expectedArchiveSha256(SHA_A).build());

    assertSame(oci.pushResult, oci.push(ARCHIVE_SOURCE));
    assertSingleCall(calls, "push", PushOciChartRequest.builder(ARCHIVE_SOURCE).build());
    Instant created = Instant.ofEpochSecond(1700000000L);
    assertSame(
        oci.pushResult, oci.push(ARCHIVE_SOURCE, req -> req.tag("1.2.3").creationTime(created)));
    assertSingleCall(
        calls,
        "push",
        PushOciChartRequest.builder(ARCHIVE_SOURCE).tag("1.2.3").creationTime(created).build());

    OciChartRequest ociChartReq = OciChartRequest.of(tagSel);
    assertSame(
        oci.pullAndVerifyResult, oci.pullAndVerify(ociChartReq, req -> req.publicKeyBytes(pubKey)));
    assertSingleCall(
        calls,
        "pullAndVerify",
        PullAndVerifyOciChartRequest.builder(ociChartReq).publicKeyBytes(pubKey).build());

    assertSame(oci.pullArtifactResult, oci.pullArtifact("1.2.3"));
    assertSingleCall(calls, "pullArtifact", PullOciArtifactRequest.of("1.2.3"));
    assertSame(
        oci.pullArtifactResult, oci.pullArtifact("1.2.3", req -> req.expectedDigest(DIGEST_A)));
    assertSingleCall(
        calls,
        "pullArtifact",
        PullOciArtifactRequest.builder("1.2.3").expectedDigest(DIGEST_A).build());

    byte[] payload = "{\"sbom\":true}".getBytes(StandardCharsets.UTF_8);
    assertSame(
        oci.pushArtifactResult,
        oci.pushArtifact("1.2.3-sbom", "application/vnd.spdx+json", payload));
    assertSingleCall(
        calls,
        "pushArtifact",
        PushOciArtifactRequest.builder("1.2.3-sbom", "application/vnd.spdx+json", payload).build());
    assertSame(
        oci.pushArtifactResult,
        oci.pushArtifact(
            "1.2.3-sbom",
            "application/vnd.spdx+json",
            payload,
            req -> req.subjectDigest(DIGEST_A).allowTagOverwrite(true)));
    assertSingleCall(
        calls,
        "pushArtifact",
        PushOciArtifactRequest.builder("1.2.3-sbom", "application/vnd.spdx+json", payload)
            .subjectDigest(DIGEST_A)
            .allowTagOverwrite(true)
            .build());

    assertSame(oci.referrersResult, oci.listReferrers(DIGEST_A));
    assertSingleCall(calls, "listReferrers", ListOciReferrersRequest.of(DIGEST_A));
    assertSame(
        oci.referrersResult,
        oci.listReferrers(DIGEST_A, req -> req.artifactType("application/vnd.spdx+json").limit(5)));
    assertSingleCall(
        calls,
        "listReferrers",
        ListOciReferrersRequest.builder(DIGEST_A)
            .artifactType("application/vnd.spdx+json")
            .limit(5)
            .build());

    RecordingDependencyClient deps = new RecordingDependencyClient(calls);
    assertSame(deps.buildLockedResult, deps.buildLocked(ARCHIVE_SOURCE));
    assertSingleCall(calls, "buildLocked", DependencyRequest.builder(ARCHIVE_SOURCE).build());
    assertSame(
        deps.buildLockedResult, deps.buildLocked(ARCHIVE_SOURCE, req -> req.strictPins(true)));
    assertSingleCall(
        calls, "buildLocked", DependencyRequest.builder(ARCHIVE_SOURCE).strictPins(true).build());
    assertSame(deps.updateResult, deps.update(ARCHIVE_SOURCE));
    assertSingleCall(calls, "update", DependencyRequest.builder(ARCHIVE_SOURCE).build());
    assertSame(
        deps.updateResult,
        deps.update(ARCHIVE_SOURCE, req -> req.sourceDateEpochSeconds(1700000000L)));
    assertSingleCall(
        calls,
        "update",
        DependencyRequest.builder(ARCHIVE_SOURCE).sourceDateEpochSeconds(1700000000L).build());

    RecordingProvenanceClient prov = new RecordingProvenanceClient(calls);
    byte[] provBytes = "prov".getBytes(StandardCharsets.UTF_8);
    byte[] privKey = "priv".getBytes(StandardCharsets.UTF_8);
    Path chartDir = Path.of("demo-chart").toAbsolutePath();

    assertSame(
        prov.verifyResult,
        prov.verify(
            ARCHIVE_SOURCE,
            "orders-1.0.0.tgz",
            req -> req.provenanceBytes(provBytes).publicKeyBytes(pubKey)));
    assertSingleCall(
        calls,
        "verify",
        VerifyProvenanceRequest.builder(ARCHIVE_SOURCE, "orders-1.0.0.tgz")
            .provenanceBytes(provBytes)
            .publicKeyBytes(pubKey)
            .build());

    assertSame(
        prov.signResult,
        prov.sign(ARCHIVE_SOURCE, "orders-1.0.0.tgz", req -> req.privateKeyBytes(privKey)));
    assertSingleCall(
        calls,
        "sign",
        SignChartRequest.builder(ARCHIVE_SOURCE, "orders-1.0.0.tgz")
            .privateKeyBytes(privKey)
            .build());

    PackageRequest pkgReq = PackageRequest.builder(chartDir).version("1.0.0").build();
    assertSame(
        prov.packageAndSignResult,
        prov.packageAndSign(pkgReq, req -> req.privateKeyBytes(privKey)));
    assertSingleCall(
        calls,
        "packageAndSign",
        PackageAndSignRequest.builder(pkgReq).privateKeyBytes(privKey).build());

    assertSame(
        prov.packageAndSignResult,
        prov.packageAndSign(chartDir, req -> req.privateKeyBytes(privKey)));
    assertSingleCall(
        calls,
        "packageAndSign",
        PackageAndSignRequest.builder(PackageRequest.of(chartDir))
            .privateKeyBytes(privKey)
            .build());
  }

  @Test
  void toBuilderPreservesAllFieldsOrderAndImmutability(@TempDir Path tmp) throws IOException {
    // 1. GuardrailPolicy.toBuilder()
    GuardrailPolicy originalPolicy =
        GuardrailPolicy.builder()
            .requireSupportedKubeVersion(true)
            .allowedKinds(List.of("v1/ConfigMap", "apps/v1/Deployment", "v1/Service"))
            .maxResources(25)
            .requireSameResourceSet(true)
            .disallowExternalServiceExposure(true)
            .disallowHooks(true)
            .testHookPolicy(ReleaseTestHookPolicy.STORE_ONLY_TEST_HOOKS)
            .disallowCrds(true)
            .expectedLatestRevision(4)
            .expectedManifestSha256(SHA_A)
            .expectedTargetManifestSha256(SHA_B)
            .requireHelmOwnership(true)
            .addForbiddenAnnotationKey("argocd.argoproj.io/*")
            .addForbiddenAnnotationKey("fluxcd.io/sync")
            .addForbiddenLabelKey("fleet.cattle.io/*")
            .addForbiddenLabelKey("custom/deny")
            .build();
    GuardrailPolicy copiedPolicy = originalPolicy.toBuilder().build();
    assertEquals(originalPolicy, copiedPolicy);
    assertEquals(originalPolicy.allowedKinds(), copiedPolicy.allowedKinds());
    assertEquals(originalPolicy.forbiddenAnnotationKeys(), copiedPolicy.forbiddenAnnotationKeys());
    assertEquals(originalPolicy.forbiddenLabelKeys(), copiedPolicy.forbiddenLabelKeys());

    GuardrailPolicy mutatedPolicy =
        originalPolicy.toBuilder().maxResources(10).addForbiddenAnnotationKey("extra/*").build();
    assertEquals(25, originalPolicy.maxResources().orElseThrow());
    assertEquals(2, originalPolicy.forbiddenAnnotationKeys().size());
    assertEquals(10, mutatedPolicy.maxResources().orElseThrow());
    assertEquals(
        List.of("argocd.argoproj.io/*", "fluxcd.io/sync", "extra/*"),
        mutatedPolicy.forbiddenAnnotationKeys());

    // 2. PostRenderer.toBuilder()
    ManifestPatchRule mergeRule1 =
        new ManifestPatchRule(ManifestPatchTarget.ofKind("ConfigMap"), "{\"data\":{\"a\":\"1\"}}");
    ManifestPatchRule mergeRule2 =
        new ManifestPatchRule(ManifestPatchTarget.ofKind("Service"), "{\"metadata\":{}}");
    ManifestPatchRule jsonRule1 =
        new ManifestPatchRule(
            ManifestPatchTarget.ofKind("Deployment"),
            "[{\"op\":\"add\",\"path\":\"/spec/revisionHistoryLimit\",\"value\":3}]");
    PostRenderer originalRenderer =
        PostRenderer.builder()
            .strategy(PostRenderStrategy.NO_HOOKS)
            .addLabel("l1", "v1")
            .addLabel("l2", "v2")
            .addAnnotation("a1", "v1")
            .addAnnotation("a2", "v2")
            .addPodTemplateLabel("pl1", "pv1")
            .addPodTemplateAnnotation("pa1", "pv1")
            .imageRegistryPrefix("mirror.internal")
            .addImageRewrite("docker.io/", "mirror.internal/docker/")
            .addImageRewrite("ghcr.io/", "mirror.internal/ghcr/")
            .addMergePatch(mergeRule1)
            .addMergePatch(mergeRule2)
            .addJsonPatch(jsonRule1)
            .build();
    PostRenderer copiedRenderer = originalRenderer.toBuilder().build();
    assertEquals(originalRenderer, copiedRenderer);
    assertEquals(
        List.copyOf(originalRenderer.labels().keySet()),
        List.copyOf(copiedRenderer.labels().keySet()));
    assertEquals(originalRenderer.imageRewrites(), copiedRenderer.imageRewrites());
    assertEquals(originalRenderer.mergePatches(), copiedRenderer.mergePatches());
    assertEquals(originalRenderer.jsonPatches(), copiedRenderer.jsonPatches());

    PostRenderer mutatedRenderer =
        originalRenderer.toBuilder()
            .strategy(PostRenderStrategy.SEPARATE)
            .addLabel("l3", "v3")
            .build();
    assertEquals(PostRenderStrategy.NO_HOOKS, originalRenderer.strategy());
    assertFalse(originalRenderer.labels().containsKey("l3"));
    assertEquals(PostRenderStrategy.SEPARATE, mutatedRenderer.strategy());
    assertEquals(List.of("l1", "l2", "l3"), List.copyOf(mutatedRenderer.labels().keySet()));

    // 3. ValuesInput.toBuilder() including setFile without re-reading disk
    Path yamlFile = tmp.resolve("extra.yaml");
    Path certFile = tmp.resolve("ca.crt");
    Files.writeString(yamlFile, "tier: prod\n", StandardCharsets.UTF_8);
    Files.writeString(certFile, "CERT-DATA-1", StandardCharsets.UTF_8);
    ValuesInput originalValues =
        ValuesInput.builder()
            .addYaml("replicaCount: 2\n")
            .addYamlFile(yamlFile)
            .values(Map.of("image", Map.of("tag", "1.0.0")))
            .set("service.port", 8080)
            .set("other=foo")
            .setString("code", "0042")
            .setJson("{\"flags\":[true,false]}")
            .setFile("tls.ca", certFile)
            .setLiteral("raw.key", "a,b=c")
            .build();
    Files.delete(yamlFile);
    Files.delete(certFile);

    ValuesInput copiedValues = originalValues.toBuilder().build();
    assertEquals(originalValues, copiedValues);
    assertEquals(List.of("replicaCount: 2\n", "tier: prod\n"), copiedValues.yamlDocuments());
    assertEquals(Map.of("tls.ca", "CERT-DATA-1"), copiedValues.fileOverrides());

    ValuesInput mutatedValues =
        originalValues.toBuilder().addYaml("region: us\n").set("extra", 1).build();
    assertEquals(2, originalValues.yamlDocuments().size());
    assertEquals(2, originalValues.overrides().size());
    assertEquals(
        List.of("replicaCount: 2\n", "tier: prod\n", "region: us\n"),
        mutatedValues.yamlDocuments());
    assertEquals(List.of("service.port=8080", "other=foo", "extra=1"), mutatedValues.overrides());
  }

  @Test
  void incrementalConfigurePreservesStateSupportsReplaceAtomicityAndWireSerialization() {
    // F1 + F4: strictApplicationProfile + configureGuardrails preserves all 3 strict rules;
    // valuesYaml + configureValues preserves YAML layer and appends --set layer.
    InstallRequest installReq =
        InstallRequest.builder(DEMO_REF, ARCHIVE_SOURCE)
            .guardrails(GuardrailPolicy.strictApplicationProfile())
            .configureGuardrails(g -> g.maxResources(10))
            .valuesYaml("replicaCount: 2\n")
            .configureValues(v -> v.set("service.port", 8080))
            .configureValues(v -> v.addYaml("env: prod\n"))
            .postRenderer(PostRenderer.builder().addLabel("k1", "v1").build())
            .configurePostRenderer(p -> p.addLabel("k2", "v2"))
            .build();

    GuardrailPolicy policy = installReq.guardrails().orElseThrow();
    assertEquals(
        List.of("v1/ConfigMap", "v1/Service", "apps/v1/Deployment"), policy.allowedKinds());
    assertTrue(policy.disallowCrds());
    assertTrue(policy.disallowExternalServiceExposure());
    assertEquals(10, policy.maxResources().orElseThrow());
    assertEquals(List.of("replicaCount: 2\n", "env: prod\n"), installReq.values().yamlDocuments());
    assertEquals(List.of("service.port=8080"), installReq.values().overrides());
    assertEquals(
        List.of("k1", "k2"),
        List.copyOf(installReq.postRenderer().orElseThrow().labels().keySet()));

    // Verify wire JSON serialization retains all merged guardrail and values fields
    AtomicReference<String> serializedJson = new AtomicReference<>();
    HelmClient mockClient =
        new DefaultHelmClient((reqBytes, callId, token) -> {
          serializedJson.set(new String(reqBytes, StandardCharsets.UTF_8));
          return ("{\"ok\":true,\"result\":{\"cluster\":{\"compatibility\":"
                  + "\"WITHIN_SUPPORTED_RANGE\"},\"release\":{\"name\":\"orders\","
                  + "\"namespace\":\"prod\",\"revision\":1,\"status\":\"DEPLOYED\","
                  + "\"chartName\":\"orders\",\"chartVersion\":\"1.0.0\","
                  + "\"applyMethod\":\"SERVER_SIDE\"},\"manifestSha256\":\""
                  + SHA_A
                  + "\",\"resources\":[]}}")
              .getBytes(StandardCharsets.UTF_8);
        });
    ClusterConnection conn = ClusterConnection.ofKubeconfig("apiVersion: v1\nkind: Config\n");
    mockClient.releases(conn).install(installReq);
    String wire = serializedJson.get();
    assertTrue(
        wire.contains("\"allowedKinds\":[\"v1/ConfigMap\",\"v1/Service\",\"apps/v1/Deployment\"]"));
    assertTrue(wire.contains("\"disallowCrds\":true"));
    assertTrue(wire.contains("\"disallowExternalServiceExposure\":true"));
    assertTrue(wire.contains("\"maxResources\":10"));
    assertTrue(wire.contains("\"replicaCount: 2\\n\""));
    assertTrue(wire.contains("\"service.port=8080\""));

    // Explicit replacement & null clearing
    InstallRequest.Builder builder =
        InstallRequest.builder(DEMO_REF, ARCHIVE_SOURCE)
            .guardrails(GuardrailPolicy.strictApplicationProfile())
            .postRenderer(PostRenderer.builder().addLabel("k1", "v1").build())
            .valuesYaml("replicaCount: 2\n")
            .configureValues(v -> v.set("service.port", 8080));

    // Invalid returns / exceptions must leave parent builder completely untouched
    assertThrows(NullPointerException.class, () -> builder.configureGuardrails(null));
    assertThrows(NullPointerException.class, () -> builder.configureGuardrails(g -> null));
    assertThrows(
        IllegalArgumentException.class,
        () -> builder.configureGuardrails(g -> GuardrailPolicy.builder().maxResources(1)));
    assertThrows(
        IllegalArgumentException.class, () -> builder.configureGuardrails(g -> g.maxResources(-1)));
    assertThrows(NullPointerException.class, () -> builder.configureValues(null));
    assertThrows(NullPointerException.class, () -> builder.configureValues(v -> null));
    assertThrows(
        IllegalArgumentException.class,
        () -> builder.configureValues(v -> ValuesInput.builder().set("a", 1)));
    assertThrows(NullPointerException.class, () -> builder.configurePostRenderer(null));
    assertThrows(NullPointerException.class, () -> builder.configurePostRenderer(p -> null));
    assertThrows(
        IllegalArgumentException.class,
        () -> builder.configurePostRenderer(p -> PostRenderer.builder().addLabel("x", "y")));

    InstallRequest untouched = builder.build();
    assertEquals(GuardrailPolicy.strictApplicationProfile(), untouched.guardrails().orElseThrow());
    assertEquals(Map.of("k1", "v1"), untouched.postRenderer().orElseThrow().labels());
    assertEquals(List.of("replicaCount: 2\n"), untouched.values().yamlDocuments());
    assertEquals(List.of("service.port=8080"), untouched.values().overrides());

    // Now clear optional fields and replace values
    InstallRequest cleared =
        builder.guardrails(null).postRenderer(null).valuesYaml("only: true\n").build();
    assertTrue(cleared.guardrails().isEmpty());
    assertTrue(cleared.postRenderer().isEmpty());
    assertEquals(List.of("only: true\n"), cleared.values().yamlDocuments());
    assertTrue(cleared.values().overrides().isEmpty());

    // Parity across install, upgrade, previewInstall, previewUpgrade, previewServerSideUpgrade
    UpgradeRequest upg =
        UpgradeRequest.builder(DEMO_REF, ARCHIVE_SOURCE)
            .guardrails(GuardrailPolicy.strictApplicationProfile())
            .configureGuardrails(g -> g.maxResources(10))
            .valuesYaml("replicaCount: 2\n")
            .configureValues(v -> v.set("service.port", 8080))
            .configureValues(v -> v.addYaml("env: prod\n"))
            .postRenderer(PostRenderer.builder().addLabel("k1", "v1").build())
            .configurePostRenderer(p -> p.addLabel("k2", "v2"))
            .build();
    InstallPreviewRequest instPrev =
        InstallPreviewRequest.builder(DEMO_REF, ARCHIVE_SOURCE)
            .guardrails(GuardrailPolicy.strictApplicationProfile())
            .configureGuardrails(g -> g.maxResources(10))
            .valuesYaml("replicaCount: 2\n")
            .configureValues(v -> v.set("service.port", 8080))
            .configureValues(v -> v.addYaml("env: prod\n"))
            .postRenderer(PostRenderer.builder().addLabel("k1", "v1").build())
            .configurePostRenderer(p -> p.addLabel("k2", "v2"))
            .build();
    UpgradePreviewRequest upgPrev =
        UpgradePreviewRequest.builder(DEMO_REF, ARCHIVE_SOURCE)
            .guardrails(GuardrailPolicy.strictApplicationProfile())
            .configureGuardrails(g -> g.maxResources(10))
            .valuesYaml("replicaCount: 2\n")
            .configureValues(v -> v.set("service.port", 8080))
            .configureValues(v -> v.addYaml("env: prod\n"))
            .postRenderer(PostRenderer.builder().addLabel("k1", "v1").build())
            .configurePostRenderer(p -> p.addLabel("k2", "v2"))
            .build();
    ServerSideUpgradePreviewRequest ssaPrev =
        ServerSideUpgradePreviewRequest.builder(DEMO_REF, ARCHIVE_SOURCE)
            .guardrails(GuardrailPolicy.strictApplicationProfile())
            .configureGuardrails(g -> g.maxResources(10))
            .valuesYaml("replicaCount: 2\n")
            .configureValues(v -> v.set("service.port", 8080))
            .configureValues(v -> v.addYaml("env: prod\n"))
            .postRenderer(PostRenderer.builder().addLabel("k1", "v1").build())
            .configurePostRenderer(p -> p.addLabel("k2", "v2"))
            .build();

    assertEquals(installReq.guardrails(), upg.guardrails());
    assertEquals(installReq.guardrails(), instPrev.guardrails());
    assertEquals(installReq.guardrails(), upgPrev.guardrails());
    assertEquals(installReq.guardrails(), ssaPrev.guardrails());
    assertEquals(installReq.values(), upg.values());
    assertEquals(installReq.values(), instPrev.values());
    assertEquals(installReq.values(), upgPrev.values());
    assertEquals(installReq.values(), ssaPrev.values());
    assertEquals(installReq.postRenderer(), upg.postRenderer());
    assertEquals(installReq.postRenderer(), instPrev.postRenderer());
    assertEquals(installReq.postRenderer(), upgPrev.postRenderer());
    assertEquals(installReq.postRenderer(), ssaPrev.postRenderer());
  }

  @Test
  void staticFactoriesAndConnectionImpersonationValidateInputs() {
    String kubeYaml = "apiVersion: v1\nkind: Config\n";
    Path kubePath = Path.of("kubeconfig.yaml").toAbsolutePath();
    assertEquals(
        ClusterConnection.fromKubeconfig(kubeYaml).build(),
        ClusterConnection.ofKubeconfig(kubeYaml));
    assertEquals(
        ClusterConnection.fromKubeconfigFile(kubePath).build(),
        ClusterConnection.ofKubeconfigFile(kubePath));

    URI api = URI.create("https://k8s.example.com:6443");
    ClusterConnection.Builder connBuilder =
        ClusterConnection.builder(api)
            .useSystemTrustStore(true)
            .bearerToken("tok")
            .impersonation(
                "deployer@example.com",
                imp -> imp.uid("u-1").addGroup("admins").putExtra("tenant", List.of("a")));
    ClusterConnection withLambdaImp = connBuilder.build();
    ClusterConnection withExplicitImp =
        ClusterConnection.builder(api)
            .useSystemTrustStore(true)
            .bearerToken("tok")
            .impersonation(
                ClusterImpersonation.builder("deployer@example.com")
                    .uid("u-1")
                    .addGroup("admins")
                    .putExtra("tenant", List.of("a"))
                    .build())
            .build();
    assertEquals(withExplicitImp, withLambdaImp);

    // Invalid operator return leaves impersonation unchanged; null clears it
    assertThrows(NullPointerException.class, () -> connBuilder.impersonation("u", imp -> null));
    assertThrows(
        IllegalArgumentException.class,
        () -> connBuilder.impersonation("u", imp -> ClusterImpersonation.builder("other")));
    assertEquals(withExplicitImp.impersonation(), connBuilder.build().impersonation());
    assertTrue(connBuilder.impersonation(null).build().impersonation().isEmpty());

    assertEquals(
        new GetReleaseValuesRequest(DEMO_REF, 2, ReleaseValuesMode.SUPPLIED),
        GetReleaseValuesRequest.revision(DEMO_REF, 2, ReleaseValuesMode.SUPPLIED));
    assertThrows(
        IllegalArgumentException.class,
        () -> GetReleaseValuesRequest.revision(DEMO_REF, 0, ReleaseValuesMode.COMPUTED));

    assertEquals(
        new GetReleaseContentRequest(DEMO_REF, 3, ReleaseContentSection.NOTES),
        GetReleaseContentRequest.revision(DEMO_REF, 3, ReleaseContentSection.NOTES));
    assertThrows(
        IllegalArgumentException.class,
        () -> GetReleaseContentRequest.revision(DEMO_REF, 0, ReleaseContentSection.NOTES));

    assertThrows(
        NullPointerException.class,
        () -> HelmClient.load((UnaryOperator<HelmLoadOptions.Builder>) null));
    assertThrows(NullPointerException.class, () -> HelmClient.load(opts -> null));
    assertThrows(
        IllegalArgumentException.class,
        () -> HelmClient.load(opts -> HelmLoadOptions.builder().allowEmbeddedLibrary(false)));
    assertThrows(
        IllegalStateException.class,
        () ->
            HelmClient.load(opts -> {
              throw new IllegalStateException("load-boom");
            }));
  }

  @Test
  void all74DefaultMethodsPropagateUnderlyingExceptionsAndValidateOperators() throws Throwable {
    List<Class<?>> clientInterfaces =
        List.of(
            HelmClient.class,
            ChartClient.class,
            ReleaseClient.class,
            RepositoryClient.class,
            OciClient.class,
            DependencyClient.class,
            ProvenanceClient.class);
    Map<Class<?>, Supplier<Object>> foreignBuilders = buildForeignBuilderRegistry();

    int totalDefaultMethods = 0;
    int totalOperatorMethods = 0;
    for (Class<?> iface : clientInterfaces) {
      List<Method> defaults =
          Arrays.stream(iface.getMethods())
              .filter(Method::isDefault)
              .sorted(Comparator.comparing(Method::toGenericString))
              .toList();
      for (Method m : defaults) {
        totalDefaultMethods++;
        verifySingleCallAndExceptionPropagation(iface, m);
        int opIdx = indexOfOperatorParam(m);
        if (opIdx >= 0) {
          totalOperatorMethods++;
          verifyOperatorGuardsPreventDelegation(iface, m, opIdx, foreignBuilders);
        }
      }
    }
    assertEquals(74, totalDefaultMethods);
    assertEquals(34, totalOperatorMethods);
  }

  private static int indexOfOperatorParam(Method method) {
    Class<?>[] types = method.getParameterTypes();
    for (int i = 0; i < types.length; i++) {
      if (types[i] == UnaryOperator.class) {
        return i;
      }
    }
    return -1;
  }

  private static void verifySingleCallAndExceptionPropagation(Class<?> iface, Method defaultMethod)
      throws Throwable {
    AtomicInteger abstractCalls = new AtomicInteger();
    HelmException sentinel =
        new HelmException(HelmErrorCode.INTERNAL_ERROR, "sentinel:" + defaultMethod.getName());
    Object proxy = createFailingProxy(iface, abstractCalls, sentinel);
    Object[] args = sampleArguments(defaultMethod, sampleValidOperator(defaultMethod));
    InvocationTargetException thrown =
        assertThrows(InvocationTargetException.class, () -> defaultMethod.invoke(proxy, args));
    assertSame(
        sentinel,
        thrown.getCause(),
        "Underlying HelmException must propagate verbatim for " + defaultMethod);
    assertEquals(1, abstractCalls.get(), "Expected exactly one delegation for " + defaultMethod);
  }

  private static void verifyOperatorGuardsPreventDelegation(
      Class<?> iface,
      Method defaultMethod,
      int opIdx,
      Map<Class<?>, Supplier<Object>> foreignBuilders) {
    AtomicInteger abstractCalls = new AtomicInteger();
    HelmException sentinel = new HelmException(HelmErrorCode.INTERNAL_ERROR, "must-not-run");
    Object proxy = createFailingProxy(iface, abstractCalls, sentinel);

    // 1. null operator
    Object[] nullOpArgs = sampleArguments(defaultMethod, null);
    InvocationTargetException npe1 =
        assertThrows(
            InvocationTargetException.class, () -> defaultMethod.invoke(proxy, nullOpArgs));
    assertEquals(NullPointerException.class, npe1.getCause().getClass());

    // 2. operator returning null
    Object[] nullRetArgs = sampleArguments(defaultMethod, b -> null);
    InvocationTargetException npe2 =
        assertThrows(
            InvocationTargetException.class, () -> defaultMethod.invoke(proxy, nullRetArgs));
    assertEquals(NullPointerException.class, npe2.getCause().getClass());

    // 3. operator returning a different builder instance
    UnaryOperator<Object> swapOperator =
        b -> {
          Supplier<Object> supplier = foreignBuilders.get(b.getClass());
          if (supplier == null) {
            throw new AssertionError("Missing foreign builder factory for " + b.getClass());
          }
          return supplier.get();
        };
    Object[] swapArgs = sampleArguments(defaultMethod, swapOperator);
    swapArgs[opIdx] = swapOperator;
    InvocationTargetException iae =
        assertThrows(InvocationTargetException.class, () -> defaultMethod.invoke(proxy, swapArgs));
    assertEquals(IllegalArgumentException.class, iae.getCause().getClass());

    // 4. throwing operator
    IllegalStateException boom = new IllegalStateException("operator-boom");
    Object[] throwArgs =
        sampleArguments(
            defaultMethod,
            b -> {
              throw boom;
            });
    InvocationTargetException ite =
        assertThrows(InvocationTargetException.class, () -> defaultMethod.invoke(proxy, throwArgs));
    assertSame(boom, ite.getCause());

    assertEquals(
        0,
        abstractCalls.get(),
        "Invalid or failing operator must never delegate for " + defaultMethod);
  }

  private static Object createFailingProxy(
      Class<?> iface, AtomicInteger abstractCalls, HelmException sentinel) {
    return Proxy.newProxyInstance(
        iface.getClassLoader(),
        new Class<?>[] {iface},
        (proxy, method, args) -> {
          if (method.isDefault()) {
            return InvocationHandler.invokeDefault(proxy, method, args);
          }
          abstractCalls.incrementAndGet();
          throw sentinel;
        });
  }

  private static UnaryOperator<Object> sampleValidOperator(Method method) {
    byte[] key = "key".getBytes(StandardCharsets.UTF_8);
    byte[] prov = "prov".getBytes(StandardCharsets.UTF_8);
    String name = method.getName();
    if ("pullAndVerify".equals(name) && method.getDeclaringClass() == RepositoryClient.class) {
      return b -> ((PullAndVerifyRepositoryChartRequest.Builder) b).publicKeyBytes(key);
    }
    if ("pullAndVerify".equals(name) && method.getDeclaringClass() == OciClient.class) {
      return b -> ((PullAndVerifyOciChartRequest.Builder) b).publicKeyBytes(key);
    }
    if ("verify".equals(name)) {
      return b -> ((VerifyProvenanceRequest.Builder) b).provenanceBytes(prov).publicKeyBytes(key);
    }
    if ("sign".equals(name)) {
      return b -> ((SignChartRequest.Builder) b).privateKeyBytes(key);
    }
    if ("packageAndSign".equals(name)) {
      return b -> ((PackageAndSignRequest.Builder) b).privateKeyBytes(key);
    }
    return UnaryOperator.identity();
  }

  private static Object[] sampleArguments(Method method, UnaryOperator<Object> operator) {
    Path samplePath = Path.of("demo-chart").toAbsolutePath();
    OciChartSelector tagSel = OciChartSelector.tag("1.0.0");
    Map<Class<?>, Object> byType = new LinkedHashMap<>();
    byType.put(ChartSource.class, ARCHIVE_SOURCE);
    byType.put(ShowSection.class, ShowSection.ALL);
    byType.put(Path.class, samplePath);
    byType.put(ValuesInput.class, ValuesInput.empty());
    byType.put(ReleaseRef.class, DEMO_REF);
    byType.put(ReleaseValuesMode.class, ReleaseValuesMode.COMPUTED);
    byType.put(ReleaseContentSection.class, ReleaseContentSection.MANIFEST);
    byType.put(int.class, 1);
    byType.put(
        ServerSideUpgradePreviewRequest.class,
        ServerSideUpgradePreviewRequest.builder(DEMO_REF, ARCHIVE_SOURCE).build());
    byType.put(
        PullRepositoryChartRequest.class, PullRepositoryChartRequest.builder("orders").build());
    byType.put(OciChartSelector.class, tagSel);
    byType.put(OciChartRequest.class, OciChartRequest.of(tagSel));
    byType.put(byte[].class, "payload".getBytes(StandardCharsets.UTF_8));
    byType.put(PackageRequest.class, PackageRequest.of(samplePath));
    byType.put(UnaryOperator.class, operator);

    Class<?>[] types = method.getParameterTypes();
    Object[] args = new Object[types.length];
    for (int i = 0; i < types.length; i++) {
      if (types[i] == String.class) {
        args[i] = sampleStringArg(method, i);
      } else {
        args[i] = byType.get(types[i]);
      }
    }
    return args;
  }

  private static String sampleStringArg(Method method, int index) {
    String name = method.getName();
    if ("upgradeServerSide".equals(name)) {
      return SHA_A;
    }
    if ("listReferrers".equals(name)) {
      return DIGEST_A;
    }
    if ("pushArtifact".equals(name) && index == 1) {
      return "application/vnd.spdx+json";
    }
    return "orders";
  }

  private static Map<Class<?>, Supplier<Object>> buildForeignBuilderRegistry() {
    Path samplePath = Path.of("demo-chart").toAbsolutePath();
    OciChartSelector tagSel = OciChartSelector.tag("1.0.0");
    ServerSideUpgradePreviewRequest ssaSpec =
        ServerSideUpgradePreviewRequest.builder(DEMO_REF, ARCHIVE_SOURCE).build();
    PullRepositoryChartRequest pullReq = PullRepositoryChartRequest.builder("orders").build();
    OciChartRequest ociReq = OciChartRequest.of(tagSel);
    PackageRequest pkgReq = PackageRequest.of(samplePath);
    byte[] payload = "payload".getBytes(StandardCharsets.UTF_8);

    Map<Class<?>, Supplier<Object>> map = new LinkedHashMap<>();
    map.put(GenerateRepositoryIndexRequest.Builder.class, GenerateRepositoryIndexRequest::builder);
    map.put(
        TemplateRequest.Builder.class,
        () -> TemplateRequest.builder(ARCHIVE_SOURCE, "orders", "prod"));
    map.put(PackageRequest.Builder.class, () -> PackageRequest.builder(samplePath));
    map.put(LintRequest.Builder.class, () -> LintRequest.builder(ARCHIVE_SOURCE, "prod"));
    map.put(ValuesInput.Builder.class, ValuesInput::builder);
    map.put(CreateChartRequest.Builder.class, () -> CreateChartRequest.builder("orders"));
    map.put(ListReleasesRequest.Builder.class, () -> ListReleasesRequest.inNamespace("prod"));
    map.put(InstallRequest.Builder.class, () -> InstallRequest.builder(DEMO_REF, ARCHIVE_SOURCE));
    map.put(UpgradeRequest.Builder.class, () -> UpgradeRequest.builder(DEMO_REF, ARCHIVE_SOURCE));
    map.put(RollbackRequest.Builder.class, () -> RollbackRequest.builder(DEMO_REF, 1));
    map.put(UninstallRequest.Builder.class, () -> UninstallRequest.builder(DEMO_REF));
    map.put(ReleaseTestRequest.Builder.class, () -> ReleaseTestRequest.builder(DEMO_REF));
    map.put(
        InstallPreviewRequest.Builder.class,
        () -> InstallPreviewRequest.builder(DEMO_REF, ARCHIVE_SOURCE));
    map.put(
        UpgradePreviewRequest.Builder.class,
        () -> UpgradePreviewRequest.builder(DEMO_REF, ARCHIVE_SOURCE));
    map.put(
        ServerSideUpgradeRequest.Builder.class,
        () -> ServerSideUpgradeRequest.builder(ssaSpec, SHA_A));
    map.put(SearchRepositoryChartsRequest.Builder.class, SearchRepositoryChartsRequest::builder);
    map.put(
        ResolveRepositoryChartRequest.Builder.class,
        () -> ResolveRepositoryChartRequest.builder("orders"));
    map.put(
        PullRepositoryChartRequest.Builder.class,
        () -> PullRepositoryChartRequest.builder("orders"));
    map.put(
        PullAndVerifyRepositoryChartRequest.Builder.class,
        () -> PullAndVerifyRepositoryChartRequest.builder(pullReq));
    map.put(OciChartRequest.Builder.class, () -> OciChartRequest.builder(tagSel));
    map.put(PushOciChartRequest.Builder.class, () -> PushOciChartRequest.builder(ARCHIVE_SOURCE));
    map.put(
        PullAndVerifyOciChartRequest.Builder.class,
        () -> PullAndVerifyOciChartRequest.builder(ociReq));
    map.put(PullOciArtifactRequest.Builder.class, () -> PullOciArtifactRequest.builder("1.0.0"));
    map.put(
        PushOciArtifactRequest.Builder.class,
        () -> PushOciArtifactRequest.builder("1.0.0", "application/vnd.spdx+json", payload));
    map.put(ListOciReferrersRequest.Builder.class, () -> ListOciReferrersRequest.builder(DIGEST_A));
    map.put(DependencyRequest.Builder.class, () -> DependencyRequest.builder(ARCHIVE_SOURCE));
    map.put(
        VerifyProvenanceRequest.Builder.class,
        () -> VerifyProvenanceRequest.builder(ARCHIVE_SOURCE, "orders-1.0.0.tgz"));
    map.put(
        SignChartRequest.Builder.class,
        () -> SignChartRequest.builder(ARCHIVE_SOURCE, "orders-1.0.0.tgz"));
    map.put(PackageAndSignRequest.Builder.class, () -> PackageAndSignRequest.builder(pkgReq));
    return map;
  }

  @Test
  void compileFixturesEnforceSourceCompatibilityAndPreventReturnValueLoss(@TempDir Path tmp)
      throws IOException {
    // 1. F3 positive fixture: clearing optional guardrails/postRenderer/impersonation with null
    // compiles cleanly across all request and connection builders.
    String clearNullSource =
        """
        import com.luhuiguo.helm.ChartSource;
        import com.luhuiguo.helm.chart.TemplateRequest;
        import com.luhuiguo.helm.cluster.ClusterConnection;
        import com.luhuiguo.helm.release.InstallPreviewRequest;
        import com.luhuiguo.helm.release.InstallRequest;
        import com.luhuiguo.helm.release.ReleaseRef;
        import com.luhuiguo.helm.release.ReleaseTestRequest;
        import com.luhuiguo.helm.release.RollbackRequest;
        import com.luhuiguo.helm.release.ServerSideUpgradePreviewRequest;
        import com.luhuiguo.helm.release.UninstallRequest;
        import com.luhuiguo.helm.release.UpgradePreviewRequest;
        import com.luhuiguo.helm.release.UpgradeRequest;
        import java.net.URI;

        class NullResetFixture {
          void resetAll(ReleaseRef ref, ChartSource chart) {
            InstallRequest.builder(ref, chart).guardrails(null).postRenderer(null).build();
            UpgradeRequest.builder(ref, chart).guardrails(null).postRenderer(null).build();
            RollbackRequest.builder(ref, 1).guardrails(null).build();
            UninstallRequest.builder(ref).guardrails(null).build();
            ReleaseTestRequest.builder(ref).guardrails(null).build();
            InstallPreviewRequest.builder(ref, chart).guardrails(null).postRenderer(null).build();
            UpgradePreviewRequest.builder(ref, chart).guardrails(null).postRenderer(null).build();
            ServerSideUpgradePreviewRequest.builder(ref, chart)
                .guardrails(null).postRenderer(null).build();
            TemplateRequest.builder(chart, "demo", "ns").postRenderer(null).build();
            ClusterConnection.builder(URI.create("https://k8s.example.com"))
                .useSystemTrustStore(true).bearerToken("tok").impersonation(null).build();
          }
        }
        """;
    assertTrue(compileFixture(tmp.resolve("ok-null"), "NullResetFixture", clearNullSource));

    // 2. Positive minimal-import ergonomic client usage compiles cleanly
    String ergonomicUsage =
        """
        import com.luhuiguo.helm.ChartSource;
        import com.luhuiguo.helm.HelmClient;
        import com.luhuiguo.helm.chart.ShowSection;
        import com.luhuiguo.helm.cluster.ClusterConnection;
        import com.luhuiguo.helm.release.GuardrailPolicy;
        import com.luhuiguo.helm.release.ReleaseRef;
        import java.nio.file.Path;

        class ErgonomicCallerFixture {
          void run(HelmClient helm, Path dir, String kubeYaml) {
            var pkg = helm.charts().packageChart(dir, r -> r.sourceDateEpochSeconds(1700000000L));
            ChartSource chart = pkg.toChartSource();
            helm.charts().show(chart, ShowSection.ALL);
            helm.charts().template(chart, "demo", "ns",
                r -> r.configureValues(v -> v.set("replicaCount", 2)));
            var releases = helm.releases(ClusterConnection.ofKubeconfig(kubeYaml));
            releases.install(ReleaseRef.of("ns", "demo"), chart, r -> r
                .guardrails(GuardrailPolicy.strictApplicationProfile())
                .configureGuardrails(g -> g.maxResources(10))
                .configureValues(v -> v.addYaml("replicaCount: 2\\n")));
          }
        }
        """;
    assertTrue(compileFixture(tmp.resolve("ok-ergo"), "ErgonomicCallerFixture", ergonomicUsage));

    // 3. F2 & outer-callback P1 negative fixtures: returning constructed immutable objects instead
    // of the Builder MUST fail compilation across nested AND outer client callbacks.
    Map<String, String> mustFailFixtures = new LinkedHashMap<>();
    mustFailFixtures.put(
        "FailGuardrailsF2",
        """
        import com.luhuiguo.helm.ChartSource;
        import com.luhuiguo.helm.release.GuardrailPolicy;
        import com.luhuiguo.helm.release.InstallRequest;
        import com.luhuiguo.helm.release.ReleaseRef;
        class FailGuardrailsF2 {
          void bad(ReleaseRef ref, ChartSource chart) {
            InstallRequest.builder(ref, chart)
                .configureGuardrails(g -> GuardrailPolicy.strictApplicationProfile());
          }
        }
        """);
    mustFailFixtures.put(
        "FailValuesF2",
        """
        import com.luhuiguo.helm.ChartSource;
        import com.luhuiguo.helm.ValuesInput;
        import com.luhuiguo.helm.release.InstallRequest;
        import com.luhuiguo.helm.release.ReleaseRef;
        class FailValuesF2 {
          void bad(ReleaseRef ref, ChartSource chart) {
            InstallRequest.builder(ref, chart)
                .configureValues(v -> ValuesInput.ofYaml("a: 1\\n"));
          }
        }
        """);
    mustFailFixtures.put(
        "FailPostRendererF2",
        """
        import com.luhuiguo.helm.ChartSource;
        import com.luhuiguo.helm.chart.PostRenderer;
        import com.luhuiguo.helm.release.InstallRequest;
        import com.luhuiguo.helm.release.ReleaseRef;
        class FailPostRendererF2 {
          void bad(ReleaseRef ref, ChartSource chart) {
            InstallRequest.builder(ref, chart)
                .configurePostRenderer(p -> PostRenderer.builder().build());
          }
        }
        """);
    mustFailFixtures.put(
        "FailChartCoalesceF2",
        """
        import com.luhuiguo.helm.ChartSource;
        import com.luhuiguo.helm.ValuesInput;
        import com.luhuiguo.helm.chart.ChartClient;
        class FailChartCoalesceF2 {
          void bad(ChartClient charts, ChartSource chart) {
            charts.coalesceValues(chart, v -> ValuesInput.ofYaml("a: 1\\n"));
          }
        }
        """);
    mustFailFixtures.put(
        "FailChartValidateF2",
        """
        import com.luhuiguo.helm.ChartSource;
        import com.luhuiguo.helm.ValuesInput;
        import com.luhuiguo.helm.chart.ChartClient;
        class FailChartValidateF2 {
          void bad(ChartClient charts, ChartSource chart) {
            charts.validateValues(chart, v -> ValuesInput.ofYaml("a: 1\\n"));
          }
        }
        """);
    mustFailFixtures.put(
        "FailImpersonationF2",
        """
        import com.luhuiguo.helm.cluster.ClusterConnection;
        import com.luhuiguo.helm.cluster.ClusterImpersonation;
        import java.net.URI;
        class FailImpersonationF2 {
          void bad() {
            ClusterConnection.builder(URI.create("https://k8s.example.com"))
                .impersonation("u", imp -> ClusterImpersonation.ofUser("u"));
          }
        }
        """);
    mustFailFixtures.put(
        "FailSsaPreviewShortcutRemoved",
        """
        import com.luhuiguo.helm.ChartSource;
        import com.luhuiguo.helm.release.ReleaseClient;
        import com.luhuiguo.helm.release.ReleaseRef;
        class FailSsaPreviewShortcutRemoved {
          void bad(ReleaseClient releases, ReleaseRef ref, ChartSource chart) {
            releases.previewServerSideUpgrade(ref, chart);
          }
        }
        """);
    mustFailFixtures.put(
        "FailOuterInstallDryRunP1",
        """
        import com.luhuiguo.helm.ChartSource;
        import com.luhuiguo.helm.release.DryRunStrategy;
        import com.luhuiguo.helm.release.InstallRequest;
        import com.luhuiguo.helm.release.ReleaseClient;
        import com.luhuiguo.helm.release.ReleaseRef;
        class FailOuterInstallDryRunP1 {
          static InstallRequest dryRun(InstallRequest.Builder input) {
            return input.dryRunStrategy(DryRunStrategy.CLIENT).build();
          }
          void bad(ReleaseClient releases, ReleaseRef ref, ChartSource chart) {
            releases.install(ref, chart, r -> dryRun(r.skipCrds(true)));
          }
        }
        """);
    mustFailFixtures.put(
        "FailOuterUpgradeReturnRequest",
        """
        import com.luhuiguo.helm.ChartSource;
        import com.luhuiguo.helm.release.ReleaseClient;
        import com.luhuiguo.helm.release.ReleaseRef;
        class FailOuterUpgradeReturnRequest {
          void bad(ReleaseClient releases, ReleaseRef ref, ChartSource chart) {
            releases.upgrade(ref, chart, r -> r.installIfMissing(true).build());
          }
        }
        """);
    mustFailFixtures.put(
        "FailOuterRollbackReturnRequest",
        """
        import com.luhuiguo.helm.release.ReleaseClient;
        import com.luhuiguo.helm.release.ReleaseRef;
        class FailOuterRollbackReturnRequest {
          void bad(ReleaseClient releases, ReleaseRef ref) {
            releases.rollback(ref, 1, r -> r.disableHooks(true).build());
          }
        }
        """);
    mustFailFixtures.put(
        "FailOuterUninstallReturnRequest",
        """
        import com.luhuiguo.helm.release.ReleaseClient;
        import com.luhuiguo.helm.release.ReleaseRef;
        class FailOuterUninstallReturnRequest {
          void bad(ReleaseClient releases, ReleaseRef ref) {
            releases.uninstall(ref, r -> r.dryRun(true).build());
          }
        }
        """);
    mustFailFixtures.put(
        "FailOuterTestReturnRequest",
        """
        import com.luhuiguo.helm.release.ReleaseClient;
        import com.luhuiguo.helm.release.ReleaseRef;
        class FailOuterTestReturnRequest {
          void bad(ReleaseClient releases, ReleaseRef ref) {
            releases.test(ref, r -> r.captureLogs(true).build());
          }
        }
        """);
    mustFailFixtures.put(
        "FailOuterSsaUpgradeReturnRequest",
        """
        import com.luhuiguo.helm.release.ReleaseClient;
        import com.luhuiguo.helm.release.ServerSideUpgradePreviewRequest;
        class FailOuterSsaUpgradeReturnRequest {
          void bad(ReleaseClient releases, ServerSideUpgradePreviewRequest spec, String sha) {
            releases.upgradeServerSide(spec, sha, r -> r.rollbackOnFailure(true).build());
          }
        }
        """);
    mustFailFixtures.put(
        "FailOuterOciPushReturnRequest",
        """
        import com.luhuiguo.helm.ChartSource;
        import com.luhuiguo.helm.oci.OciClient;
        class FailOuterOciPushReturnRequest {
          void bad(OciClient oci, ChartSource chart) {
            oci.push(chart, r -> r.allowTagOverwrite(true).build());
          }
        }
        """);
    mustFailFixtures.put(
        "FailOuterOciPushArtifactReturnRequest",
        """
        import com.luhuiguo.helm.oci.OciClient;
        class FailOuterOciPushArtifactReturnRequest {
          void bad(OciClient oci, byte[] payload) {
            oci.pushArtifact("1.0", "application/vnd.spdx+json", payload,
                r -> r.allowTagOverwrite(true).build());
          }
        }
        """);
    mustFailFixtures.put(
        "FailOuterLoadReturnOptions",
        """
        import com.luhuiguo.helm.HelmClient;
        import com.luhuiguo.helm.HelmLoadOptions;
        class FailOuterLoadReturnOptions {
          void bad() {
            HelmClient.load(opts -> HelmLoadOptions.defaults());
          }
        }
        """);
    mustFailFixtures.put(
        "FailOuterTemplateReturnRequest",
        """
        import com.luhuiguo.helm.ChartSource;
        import com.luhuiguo.helm.chart.ChartClient;
        class FailOuterTemplateReturnRequest {
          void bad(ChartClient charts, ChartSource chart) {
            charts.template(chart, "demo", "ns", r -> r.strict(true).build());
          }
        }
        """);
    mustFailFixtures.put(
        "FailOuterVerifyReturnRequest",
        """
        import com.luhuiguo.helm.ChartSource;
        import com.luhuiguo.helm.provenance.ProvenanceClient;
        class FailOuterVerifyReturnRequest {
          void bad(ProvenanceClient prov, ChartSource chart, byte[] p, byte[] k) {
            prov.verify(chart, "a.tgz", r -> r.provenanceBytes(p).publicKeyBytes(k).build());
          }
        }
        """);

    for (Map.Entry<String, String> entry : mustFailFixtures.entrySet()) {
      boolean compiled =
          compileFixture(tmp.resolve(entry.getKey()), entry.getKey(), entry.getValue());
      assertFalse(compiled, "Fixture " + entry.getKey() + " must fail to compile");
    }
  }

  @Test
  void documentationCodeExamplesCompileCleanly(@TempDir Path tmp) throws IOException {
    List<String> readmeEnBlocks = extractJavaBlocks(Path.of("README.md"));
    assertEquals(1, readmeEnBlocks.size());
    String readmeEnSource =
        assembleDocFixture("ReadmeEnExamples", List.of(), "String kubeconfigYaml;", readmeEnBlocks);
    assertTrue(compileFixture(tmp.resolve("doc-readme-en"), "ReadmeEnExamples", readmeEnSource));

    List<String> readmeZhBlocks = extractJavaBlocks(Path.of("README.zh-CN.md"));
    assertEquals(1, readmeZhBlocks.size());
    String readmeZhSource =
        assembleDocFixture(
            "ReadmeZhExamples",
            List.of(
                "import com.luhuiguo.helm.ChartSource;",
                "import com.luhuiguo.helm.HelmClient;",
                "import com.luhuiguo.helm.cluster.ClusterConnection;",
                "import com.luhuiguo.helm.release.GuardrailPolicy;",
                "import com.luhuiguo.helm.release.ReleaseRef;",
                "import java.nio.file.Path;"),
            "Path chartDir; String kubeconfigYaml;",
            readmeZhBlocks);
    assertTrue(compileFixture(tmp.resolve("doc-readme-zh"), "ReadmeZhExamples", readmeZhSource));

    List<String> usageBlocks = extractJavaBlocks(Path.of("docs/usage.md"));
    assertEquals(17, usageBlocks.size());
    String usageFields =
        """
        String caPem;
        String token;
        String kubeconfigYaml;
        String repoToken;
        String clientCertPem;
        String clientKeyPem;
        byte[] publicKeyRingBytes;
        String user;
        String password;
        byte[] provBytes;
        String sbomJson;
        Path umbrellaDir;
        Path localSubDir;
        Path chartDir;
        char[] passphraseChars;
        String expectedFingerprint;
        UpgradeRequest upgradeReq;
        """;
    String usageSource =
        assembleDocFixture("UsageGuideExamples", List.of(), usageFields, usageBlocks);
    assertTrue(compileFixture(tmp.resolve("doc-usage"), "UsageGuideExamples", usageSource));
  }

  private static List<String> extractJavaBlocks(Path markdownFile) throws IOException {
    String text = Files.readString(markdownFile, StandardCharsets.UTF_8);
    Matcher matcher = Pattern.compile("```java\\r?\\n(.*?)```", Pattern.DOTALL).matcher(text);
    List<String> blocks = new ArrayList<>();
    while (matcher.find()) {
      blocks.add(matcher.group(1));
    }
    return blocks;
  }

  private static String assembleDocFixture(
      String className, List<String> extraImports, String fieldDecls, List<String> blocks) {
    Set<String> imports = new LinkedHashSet<>(extraImports);
    StringBuilder body = new StringBuilder();
    for (String block : blocks) {
      for (String line : block.split("\\R")) {
        if (line.trim().startsWith("import ")) {
          imports.add(line.trim());
        } else {
          body.append("    ").append(line).append('\n');
        }
      }
      body.append('\n');
    }
    StringBuilder out = new StringBuilder();
    for (String imp : imports) {
      out.append(imp).append('\n');
    }
    out.append("class ").append(className).append(" {\n");
    out.append(fieldDecls).append('\n');
    out.append("  void run() {\n");
    out.append(body);
    out.append("  }\n");
    out.append("}\n");
    return out.toString();
  }

  private static boolean compileFixture(Path dir, String className, String source)
      throws IOException {
    Files.createDirectories(dir);
    Path javaFile = dir.resolve(className + ".java");
    Files.writeString(javaFile, source, StandardCharsets.UTF_8);
    JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
    StringWriter diagnostics = new StringWriter();
    try (StandardJavaFileManager fileManager =
        compiler.getStandardFileManager(null, null, StandardCharsets.UTF_8)) {
      Iterable<? extends JavaFileObject> units =
          fileManager.getJavaFileObjectsFromPaths(List.of(javaFile));
      List<String> options =
          List.of(
              "--release",
              "22",
              "-classpath",
              System.getProperty("java.class.path"),
              "-d",
              dir.toString());
      return Boolean.TRUE.equals(
          compiler.getTask(diagnostics, fileManager, null, options, null, units).call());
    }
  }

  private static final class RecordingHelmClient implements HelmClient {
    private final List<Call> calls;
    final GenerateRepositoryIndexResult indexResult =
        new GenerateRepositoryIndexResult("apiVersion: v1\nentries: {}\n", SHA_A, 0, 0);

    private RecordingHelmClient(List<Call> calls) {
      this.calls = calls;
    }

    @Override
    public HelmVersion version() {
      return null;
    }

    @Override
    public HelmCapabilities capabilities() {
      return null;
    }

    @Override
    public ChartClient charts() {
      return null;
    }

    @Override
    public ClusterCapabilitiesResult clusterCapabilities(ClusterConnection connection) {
      return null;
    }

    @Override
    public ClusterCapabilitiesResult clusterCapabilities(
        ClusterConnection connection, CancelToken cancelToken) {
      return null;
    }

    @Override
    public ReleaseClient releases(ClusterConnection connection) {
      return null;
    }

    @Override
    public RepositoryClient repositories(RepositoryConnection connection) {
      return null;
    }

    @Override
    public GenerateRepositoryIndexResult generateRepositoryIndex(
        GenerateRepositoryIndexRequest request) {
      calls.add(new Call("generateRepositoryIndex", request));
      return indexResult;
    }

    @Override
    public OciClient oci(OciRegistryConnection connection) {
      return null;
    }

    @Override
    public DependencyClient dependencies() {
      return null;
    }

    @Override
    public ProvenanceClient provenance() {
      return null;
    }
  }

  private static final class RecordingChartClient implements ChartClient {
    private final List<Call> calls;
    HelmException nextFailure;
    final ShowResult showResult =
        new ShowResult(
            ShowSection.ALL,
            Optional.of("name: orders\n"),
            Optional.empty(),
            Optional.empty(),
            List.of(),
            Optional.empty());
    final TemplateResult templateResult =
        new TemplateResult("", List.of(), "", List.of(), Optional.empty());
    final PackageResult packageResult = SAMPLE_PACKAGE;
    final LintResult lintResult = new LintResult(true, List.of());
    final CoalesceValuesResult coalesceResult = new CoalesceValuesResult(Map.of(), "");
    final ValidateValuesResult validateResult =
        new ValidateValuesResult(true, false, Optional.empty());
    final CreateChartResult createResult = new CreateChartResult(SAMPLE_PACKAGE, List.of());

    private RecordingChartClient(List<Call> calls) {
      this.calls = calls;
    }

    private void record(String method, Object req) {
      calls.add(new Call(method, req));
      if (nextFailure != null) {
        HelmException ex = nextFailure;
        nextFailure = null;
        throw ex;
      }
    }

    @Override
    public ShowResult show(ShowRequest request) {
      record("show", request);
      return showResult;
    }

    @Override
    public TemplateResult template(TemplateRequest request) {
      record("template", request);
      return templateResult;
    }

    @Override
    public TemplateResult template(TemplateRequest request, CancelToken cancelToken) {
      record("templateWithCancel", request);
      return templateResult;
    }

    @Override
    public PackageResult packageChart(PackageRequest request) {
      record("packageChart", request);
      return packageResult;
    }

    @Override
    public LintResult lint(LintRequest request) {
      record("lint", request);
      return lintResult;
    }

    @Override
    public CoalesceValuesResult coalesceValues(CoalesceValuesRequest request) {
      record("coalesceValues", request);
      return coalesceResult;
    }

    @Override
    public ValidateValuesResult validateValues(ValidateValuesRequest request) {
      record("validateValues", request);
      return validateResult;
    }

    @Override
    public CreateChartResult createChart(CreateChartRequest request) {
      record("createChart", request);
      return createResult;
    }
  }

  private static final class RecordingReleaseClient implements ReleaseClient {
    private final List<Call> calls;
    HelmException nextFailure;
    final ReleasePage listResult = new ReleasePage(SAMPLE_CLUSTER, List.of(SAMPLE_SUMMARY), 1);
    final ReleasePage historyResult = new ReleasePage(SAMPLE_CLUSTER, List.of(SAMPLE_SUMMARY), 1);
    final ReleaseMetadataResult getResult =
        new ReleaseMetadataResult(SAMPLE_CLUSTER, SAMPLE_SUMMARY);
    final ReleaseMetadataInfo getMetadataResult =
        new ReleaseMetadataInfo(
            SAMPLE_CLUSTER,
            "orders",
            "prod",
            1,
            ReleaseStatus.DEPLOYED,
            "orders",
            "1.0.0",
            Optional.empty(),
            Optional.empty(),
            ApplyMethod.SERVER_SIDE,
            Map.of(),
            Map.of(),
            List.of());
    final ReleaseValuesResult getValuesResult =
        new ReleaseValuesResult(
            SAMPLE_CLUSTER, DEMO_REF, 1, ReleaseValuesMode.COMPUTED, Map.of(), "{}");
    final ReleaseContentResult getContentResult =
        new ReleaseContentResult(
            SAMPLE_CLUSTER,
            SAMPLE_SUMMARY,
            ReleaseContentSection.MANIFEST,
            Optional.of(""),
            List.of());
    final ReleaseStatusResult statusResult =
        new ReleaseStatusResult(SAMPLE_CLUSTER, SAMPLE_SUMMARY, "COMPLETE", List.of());
    final ReleaseReadinessResult readinessResult =
        new ReleaseReadinessResult(
            SAMPLE_CLUSTER, SAMPLE_SUMMARY, "COMPLETE", true, 0, List.of(), List.of());
    final DiffReleaseRevisionsResult diffResult =
        new DiffReleaseRevisionsResult(
            SAMPLE_CLUSTER, SAMPLE_SUMMARY, SAMPLE_SUMMARY, SHA_A, SHA_B, false, true, List.of());
    final InstallResult installResult =
        new InstallResult(SAMPLE_CLUSTER, SAMPLE_SUMMARY, Optional.empty(), SHA_A, List.of());
    final UpgradeResult upgradeResult =
        new UpgradeResult(
            SAMPLE_CLUSTER, Optional.empty(), SAMPLE_SUMMARY, Optional.empty(), SHA_A, List.of());
    final RollbackResult rollbackResult =
        new RollbackResult(SAMPLE_CLUSTER, 1, SAMPLE_SUMMARY, SAMPLE_SUMMARY, SHA_A, List.of());
    final UninstallResult uninstallResult =
        new UninstallResult(SAMPLE_CLUSTER, Optional.of(SAMPLE_SUMMARY), false, Optional.empty());
    final ReleaseTestResult testResult =
        new ReleaseTestResult(
            SAMPLE_CLUSTER, SAMPLE_SUMMARY, ReleaseTestOutcome.PASSED, List.of(), Optional.empty());
    final PreviewResult previewInstallResult = samplePreview();
    final PreviewResult previewUpgradeResult = samplePreview();
    final PreviewResult previewRollbackResult = samplePreview();
    final PreviewResult previewUninstallResult = samplePreview();
    final PreviewResult previewSsaResult = samplePreview();
    final ServerSideUpgradeResult ssaUpgradeResult =
        new ServerSideUpgradeResult(
            SAMPLE_CLUSTER,
            SAMPLE_SUMMARY,
            SAMPLE_SUMMARY,
            SHA_A,
            SHA_B,
            Optional.empty(),
            "helm",
            List.of());

    private static PreviewResult samplePreview() {
      return new PreviewResult(
          PreviewMode.HELM_CLUSTER_PREVIEW,
          "prod",
          "orders",
          OptionalInt.empty(),
          OptionalInt.of(1),
          Optional.empty(),
          SHA_A,
          Optional.empty(),
          Optional.of(SHA_B),
          Optional.of(SAMPLE_CLUSTER),
          List.of());
    }

    private RecordingReleaseClient(List<Call> calls) {
      this.calls = calls;
    }

    private void record(String method, Object req) {
      calls.add(new Call(method, req));
      if (nextFailure != null) {
        HelmException ex = nextFailure;
        nextFailure = null;
        throw ex;
      }
    }

    @Override
    public ReleasePage list(ListReleasesRequest request) {
      record("list", request);
      return listResult;
    }

    @Override
    public ReleasePage list(ListReleasesRequest request, CancelToken cancelToken) {
      record("listWithCancel", request);
      return listResult;
    }

    @Override
    public ReleasePage history(HistoryRequest request) {
      record("history", request);
      return historyResult;
    }

    @Override
    public ReleasePage history(HistoryRequest request, CancelToken cancelToken) {
      record("historyWithCancel", request);
      return historyResult;
    }

    @Override
    public ReleaseMetadataResult get(GetReleaseRequest request) {
      record("get", request);
      return getResult;
    }

    @Override
    public ReleaseMetadataResult get(GetReleaseRequest request, CancelToken cancelToken) {
      record("getWithCancel", request);
      return getResult;
    }

    @Override
    public ReleaseMetadataInfo getMetadata(GetReleaseRequest request) {
      record("getMetadata", request);
      return getMetadataResult;
    }

    @Override
    public ReleaseMetadataInfo getMetadata(GetReleaseRequest request, CancelToken cancelToken) {
      record("getMetadataWithCancel", request);
      return getMetadataResult;
    }

    @Override
    public ReleaseValuesResult getValues(GetReleaseValuesRequest request) {
      record("getValues", request);
      return getValuesResult;
    }

    @Override
    public ReleaseValuesResult getValues(GetReleaseValuesRequest request, CancelToken cancelToken) {
      record("getValuesWithCancel", request);
      return getValuesResult;
    }

    @Override
    public ReleaseContentResult getContent(GetReleaseContentRequest request) {
      record("getContent", request);
      return getContentResult;
    }

    @Override
    public ReleaseContentResult getContent(
        GetReleaseContentRequest request, CancelToken cancelToken) {
      record("getContentWithCancel", request);
      return getContentResult;
    }

    @Override
    public ReleaseStatusResult status(GetReleaseRequest request) {
      record("status", request);
      return statusResult;
    }

    @Override
    public ReleaseStatusResult status(GetReleaseRequest request, CancelToken cancelToken) {
      record("statusWithCancel", request);
      return statusResult;
    }

    @Override
    public ReleaseReadinessResult readiness(GetReleaseRequest request) {
      record("readiness", request);
      return readinessResult;
    }

    @Override
    public ReleaseReadinessResult readiness(GetReleaseRequest request, CancelToken cancelToken) {
      record("readinessWithCancel", request);
      return readinessResult;
    }

    @Override
    public DiffReleaseRevisionsResult diffRevisions(DiffReleaseRevisionsRequest request) {
      record("diffRevisions", request);
      return diffResult;
    }

    @Override
    public DiffReleaseRevisionsResult diffRevisions(
        DiffReleaseRevisionsRequest request, CancelToken cancelToken) {
      record("diffRevisionsWithCancel", request);
      return diffResult;
    }

    @Override
    public InstallResult install(InstallRequest request) {
      record("install", request);
      return installResult;
    }

    @Override
    public InstallResult install(InstallRequest request, CancelToken cancelToken) {
      record("installWithCancel", request);
      return installResult;
    }

    @Override
    public UpgradeResult upgrade(UpgradeRequest request) {
      record("upgrade", request);
      return upgradeResult;
    }

    @Override
    public UpgradeResult upgrade(UpgradeRequest request, CancelToken cancelToken) {
      record("upgradeWithCancel", request);
      return upgradeResult;
    }

    @Override
    public RollbackResult rollback(RollbackRequest request) {
      record("rollback", request);
      return rollbackResult;
    }

    @Override
    public RollbackResult rollback(RollbackRequest request, CancelToken cancelToken) {
      record("rollbackWithCancel", request);
      return rollbackResult;
    }

    @Override
    public UninstallResult uninstall(UninstallRequest request) {
      record("uninstall", request);
      return uninstallResult;
    }

    @Override
    public UninstallResult uninstall(UninstallRequest request, CancelToken cancelToken) {
      record("uninstallWithCancel", request);
      return uninstallResult;
    }

    @Override
    public ReleaseTestResult test(ReleaseTestRequest request) {
      record("test", request);
      return testResult;
    }

    @Override
    public ReleaseTestResult test(ReleaseTestRequest request, CancelToken cancelToken) {
      record("testWithCancel", request);
      return testResult;
    }

    @Override
    public PreviewResult previewInstall(InstallPreviewRequest request) {
      record("previewInstall", request);
      return previewInstallResult;
    }

    @Override
    public PreviewResult previewInstall(InstallPreviewRequest request, CancelToken cancelToken) {
      record("previewInstallWithCancel", request);
      return previewInstallResult;
    }

    @Override
    public PreviewResult previewUpgrade(UpgradePreviewRequest request) {
      record("previewUpgrade", request);
      return previewUpgradeResult;
    }

    @Override
    public PreviewResult previewUpgrade(UpgradePreviewRequest request, CancelToken cancelToken) {
      record("previewUpgradeWithCancel", request);
      return previewUpgradeResult;
    }

    @Override
    public PreviewResult previewRollback(RollbackPreviewRequest request) {
      record("previewRollback", request);
      return previewRollbackResult;
    }

    @Override
    public PreviewResult previewRollback(RollbackPreviewRequest request, CancelToken cancelToken) {
      record("previewRollbackWithCancel", request);
      return previewRollbackResult;
    }

    @Override
    public PreviewResult previewUninstall(UninstallPreviewRequest request) {
      record("previewUninstall", request);
      return previewUninstallResult;
    }

    @Override
    public PreviewResult previewUninstall(
        UninstallPreviewRequest request, CancelToken cancelToken) {
      record("previewUninstallWithCancel", request);
      return previewUninstallResult;
    }

    @Override
    public PreviewResult previewServerSideUpgrade(ServerSideUpgradePreviewRequest request) {
      record("previewServerSideUpgrade", request);
      return previewSsaResult;
    }

    @Override
    public PreviewResult previewServerSideUpgrade(
        ServerSideUpgradePreviewRequest request, CancelToken cancelToken) {
      record("previewServerSideUpgradeWithCancel", request);
      return previewSsaResult;
    }

    @Override
    public ServerSideUpgradeResult upgradeServerSide(ServerSideUpgradeRequest request) {
      record("upgradeServerSide", request);
      return ssaUpgradeResult;
    }

    @Override
    public ServerSideUpgradeResult upgradeServerSide(
        ServerSideUpgradeRequest request, CancelToken cancelToken) {
      record("upgradeServerSideWithCancel", request);
      return ssaUpgradeResult;
    }
  }

  private static final class RecordingRepositoryClient implements RepositoryClient {
    private final List<Call> calls;
    final SearchRepositoryChartsResult searchResult =
        new SearchRepositoryChartsResult(SHA_A, 0, List.of());
    final ResolveRepositoryChartResult resolveResult =
        new ResolveRepositoryChartResult(
            SHA_A,
            new RepositoryChartEntry(
                "orders",
                "1.0.0",
                Optional.empty(),
                Optional.empty(),
                Optional.of(SHA_A),
                false,
                1));
    final PullRepositoryChartResult pullResult =
        new PullRepositoryChartResult(SHA_A, "orders", "1.0.0", SAMPLE_PACKAGE, null, null);
    final VerifiedRepositoryChartResult pullAndVerifyResult =
        new VerifiedRepositoryChartResult(
            pullResult,
            new VerifyProvenanceResult(
                true, "orders-1.0.0.tgz", "orders", "1.0.0", SHA_A, SHA_B, "P", "S"));

    private RecordingRepositoryClient(List<Call> calls) {
      this.calls = calls;
    }

    @Override
    public SearchRepositoryChartsResult search(SearchRepositoryChartsRequest request) {
      calls.add(new Call("search", request));
      return searchResult;
    }

    @Override
    public SearchRepositoryChartsResult search(
        SearchRepositoryChartsRequest request, CancelToken cancelToken) {
      calls.add(new Call("searchWithCancel", request));
      return searchResult;
    }

    @Override
    public ResolveRepositoryChartResult resolve(ResolveRepositoryChartRequest request) {
      calls.add(new Call("resolve", request));
      return resolveResult;
    }

    @Override
    public ResolveRepositoryChartResult resolve(
        ResolveRepositoryChartRequest request, CancelToken cancelToken) {
      calls.add(new Call("resolveWithCancel", request));
      return resolveResult;
    }

    @Override
    public PullRepositoryChartResult pull(PullRepositoryChartRequest request) {
      calls.add(new Call("pull", request));
      return pullResult;
    }

    @Override
    public PullRepositoryChartResult pull(
        PullRepositoryChartRequest request, CancelToken cancelToken) {
      calls.add(new Call("pullWithCancel", request));
      return pullResult;
    }

    @Override
    public VerifiedRepositoryChartResult pullAndVerify(
        PullAndVerifyRepositoryChartRequest request) {
      calls.add(new Call("pullAndVerify", request));
      return pullAndVerifyResult;
    }

    @Override
    public VerifiedRepositoryChartResult pullAndVerify(
        PullAndVerifyRepositoryChartRequest request, CancelToken cancelToken) {
      calls.add(new Call("pullAndVerifyWithCancel", request));
      return pullAndVerifyResult;
    }
  }

  private static final class RecordingOciClient implements OciClient {
    private final List<Call> calls;
    final OciTagListResult listTagsResult = new OciTagListResult(List.of("1.0.0"));
    final OciChartDescriptor resolveResult =
        new OciChartDescriptor(
            "1.0.0",
            DIGEST_A,
            DIGEST_A,
            DIGEST_A,
            ARCHIVE_SHA,
            ARCHIVE_BYTES.length,
            "orders",
            "1.0.0",
            Optional.empty(),
            Optional.empty(),
            false,
            Optional.empty(),
            Map.of());
    final PullOciChartResult pullResult =
        new PullOciChartResult(resolveResult, SAMPLE_PACKAGE, null, null);
    final PushOciChartResult pushResult =
        new PushOciChartResult("PUBLISHED", "1.0.0", DIGEST_A, SHA_A, false, Optional.empty());
    final VerifiedOciChartResult pullAndVerifyResult =
        new VerifiedOciChartResult(
            pullResult,
            new VerifyProvenanceResult(
                true, "orders-1.0.0.tgz", "orders", "1.0.0", SHA_A, SHA_B, "P", "S"));
    final PullOciArtifactResult pullArtifactResult =
        new PullOciArtifactResult(
            "1.0.0",
            DIGEST_A,
            "application/vnd.spdx+json",
            "application/vnd.spdx+json",
            "{}".getBytes(StandardCharsets.UTF_8),
            sha256Hex("{}".getBytes(StandardCharsets.UTF_8)),
            2,
            Map.of());
    final PushOciArtifactResult pushArtifactResult =
        new PushOciArtifactResult(
            "PUBLISHED",
            "1.0.0",
            DIGEST_A,
            "application/vnd.spdx+json",
            "application/vnd.spdx+json",
            SHA_A,
            2);
    final OciReferrerListResult referrersResult = new OciReferrerListResult(DIGEST_A, List.of());

    private RecordingOciClient(List<Call> calls) {
      this.calls = calls;
    }

    @Override
    public OciTagListResult listTags(int limit) {
      calls.add(new Call("listTags", limit));
      return listTagsResult;
    }

    @Override
    public OciTagListResult listTags(int limit, CancelToken cancelToken) {
      calls.add(new Call("listTagsWithCancel", limit));
      return listTagsResult;
    }

    @Override
    public OciChartDescriptor resolve(OciChartRequest request) {
      calls.add(new Call("resolve", request));
      return resolveResult;
    }

    @Override
    public OciChartDescriptor resolve(OciChartRequest request, CancelToken cancelToken) {
      calls.add(new Call("resolveWithCancel", request));
      return resolveResult;
    }

    @Override
    public PullOciChartResult pull(OciChartRequest request) {
      calls.add(new Call("pull", request));
      return pullResult;
    }

    @Override
    public PullOciChartResult pull(OciChartRequest request, CancelToken cancelToken) {
      calls.add(new Call("pullWithCancel", request));
      return pullResult;
    }

    @Override
    public PushOciChartResult push(PushOciChartRequest request) {
      calls.add(new Call("push", request));
      return pushResult;
    }

    @Override
    public PushOciChartResult push(PushOciChartRequest request, CancelToken cancelToken) {
      calls.add(new Call("pushWithCancel", request));
      return pushResult;
    }

    @Override
    public VerifiedOciChartResult pullAndVerify(PullAndVerifyOciChartRequest request) {
      calls.add(new Call("pullAndVerify", request));
      return pullAndVerifyResult;
    }

    @Override
    public VerifiedOciChartResult pullAndVerify(
        PullAndVerifyOciChartRequest request, CancelToken cancelToken) {
      calls.add(new Call("pullAndVerifyWithCancel", request));
      return pullAndVerifyResult;
    }

    @Override
    public PullOciArtifactResult pullArtifact(PullOciArtifactRequest request) {
      calls.add(new Call("pullArtifact", request));
      return pullArtifactResult;
    }

    @Override
    public PullOciArtifactResult pullArtifact(
        PullOciArtifactRequest request, CancelToken cancelToken) {
      calls.add(new Call("pullArtifactWithCancel", request));
      return pullArtifactResult;
    }

    @Override
    public PushOciArtifactResult pushArtifact(PushOciArtifactRequest request) {
      calls.add(new Call("pushArtifact", request));
      return pushArtifactResult;
    }

    @Override
    public PushOciArtifactResult pushArtifact(
        PushOciArtifactRequest request, CancelToken cancelToken) {
      calls.add(new Call("pushArtifactWithCancel", request));
      return pushArtifactResult;
    }

    @Override
    public OciReferrerListResult listReferrers(ListOciReferrersRequest request) {
      calls.add(new Call("listReferrers", request));
      return referrersResult;
    }

    @Override
    public OciReferrerListResult listReferrers(
        ListOciReferrersRequest request, CancelToken cancelToken) {
      calls.add(new Call("listReferrersWithCancel", request));
      return referrersResult;
    }
  }

  private static final class RecordingDependencyClient implements DependencyClient {
    private final List<Call> calls;
    final DependencyResult buildLockedResult =
        new DependencyResult(SAMPLE_PACKAGE, Optional.empty(), Optional.empty(), List.of());
    final DependencyResult updateResult =
        new DependencyResult(SAMPLE_PACKAGE, Optional.empty(), Optional.empty(), List.of());

    private RecordingDependencyClient(List<Call> calls) {
      this.calls = calls;
    }

    @Override
    public DependencyListResult list(ChartSource source) {
      calls.add(new Call("list", source));
      return null;
    }

    @Override
    public DependencyListResult list(ChartSource source, CancelToken cancelToken) {
      calls.add(new Call("listWithCancel", source));
      return null;
    }

    @Override
    public DependencyResult buildLocked(DependencyRequest request) {
      calls.add(new Call("buildLocked", request));
      return buildLockedResult;
    }

    @Override
    public DependencyResult buildLocked(DependencyRequest request, CancelToken cancelToken) {
      calls.add(new Call("buildLockedWithCancel", request));
      return buildLockedResult;
    }

    @Override
    public DependencyResult update(DependencyRequest request) {
      calls.add(new Call("update", request));
      return updateResult;
    }

    @Override
    public DependencyResult update(DependencyRequest request, CancelToken cancelToken) {
      calls.add(new Call("updateWithCancel", request));
      return updateResult;
    }
  }

  private static final class RecordingProvenanceClient implements ProvenanceClient {
    private final List<Call> calls;
    final VerifyProvenanceResult verifyResult =
        new VerifyProvenanceResult(
            true, "orders-1.0.0.tgz", "orders", "1.0.0", SHA_A, SHA_B, "P", "S");
    final SignChartResult signResult =
        new SignChartResult(
            "orders-1.0.0.tgz",
            "orders",
            "1.0.0",
            SHA_A,
            "prov".getBytes(StandardCharsets.UTF_8),
            SHA_B,
            "P",
            "S");
    final PackageAndSignResult packageAndSignResult =
        new PackageAndSignResult(SAMPLE_PACKAGE, signResult);

    private RecordingProvenanceClient(List<Call> calls) {
      this.calls = calls;
    }

    @Override
    public VerifyProvenanceResult verify(VerifyProvenanceRequest request) {
      calls.add(new Call("verify", request));
      return verifyResult;
    }

    @Override
    public VerifyProvenanceResult verify(VerifyProvenanceRequest request, CancelToken cancelToken) {
      calls.add(new Call("verifyWithCancel", request));
      return verifyResult;
    }

    @Override
    public SignChartResult sign(SignChartRequest request) {
      calls.add(new Call("sign", request));
      return signResult;
    }

    @Override
    public SignChartResult sign(SignChartRequest request, CancelToken cancelToken) {
      calls.add(new Call("signWithCancel", request));
      return signResult;
    }

    @Override
    public PackageAndSignResult packageAndSign(PackageAndSignRequest request) {
      calls.add(new Call("packageAndSign", request));
      return packageAndSignResult;
    }

    @Override
    public PackageAndSignResult packageAndSign(
        PackageAndSignRequest request, CancelToken cancelToken) {
      calls.add(new Call("packageAndSignWithCancel", request));
      return packageAndSignResult;
    }
  }
}
