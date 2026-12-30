// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.smoke;

import com.luhuiguo.helm.ChartSource;
import com.luhuiguo.helm.HelmCapabilities;
import com.luhuiguo.helm.HelmClient;
import com.luhuiguo.helm.PackageResult;
import com.luhuiguo.helm.ValuesInput;
import com.luhuiguo.helm.chart.CoalesceValuesRequest;
import com.luhuiguo.helm.chart.CreateChartRequest;
import com.luhuiguo.helm.chart.LintRequest;
import com.luhuiguo.helm.chart.PackageRequest;
import com.luhuiguo.helm.chart.PostRenderer;
import com.luhuiguo.helm.chart.ShowRequest;
import com.luhuiguo.helm.chart.ShowSection;
import com.luhuiguo.helm.chart.TemplateRequest;
import com.luhuiguo.helm.chart.TemplateResult;
import com.luhuiguo.helm.chart.ValidateValuesRequest;
import com.luhuiguo.helm.cluster.ClusterCompatibility;
import com.luhuiguo.helm.cluster.ClusterConnection;
import com.luhuiguo.helm.release.DiffReleaseRevisionsRequest;
import com.luhuiguo.helm.release.GetReleaseRequest;
import com.luhuiguo.helm.release.InstallRequest;
import com.luhuiguo.helm.release.ListReleasesRequest;
import com.luhuiguo.helm.release.PreviewResult;
import com.luhuiguo.helm.release.ReleaseClient;
import com.luhuiguo.helm.release.ReleaseRef;
import com.luhuiguo.helm.release.RollbackRequest;
import com.luhuiguo.helm.release.ServerSideUpgradePreviewRequest;
import com.luhuiguo.helm.release.ServerSideUpgradeRequest;
import com.luhuiguo.helm.release.UninstallRequest;
import com.luhuiguo.helm.release.UpgradeRequest;
import com.luhuiguo.helm.repository.GenerateRepositoryIndexRequest;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Standalone external-package consumer smoke verifier for packaged Maven core + native companion
 * JARs (with zero external runtime dependencies, validating the internal RFC 8259 JSON codec,
 * bundled native loading, Windows cache reuse, and both classpath and JPMS module-path execution).
 */
public final class BundledJarSmoke {
  private BundledJarSmoke() {}

  /**
   * Executes packaged JAR smoke checks. Pass an optional path to {@code mockcluster.exe} as {@code
   * args[0]} to include full cluster lifecycle verification.
   *
   * @param args optional mockcluster executable path
   * @throws Exception on any failure
   */
  public static void main(String[] args) throws Exception {
    HelmClient helm = HelmClient.load();
    require("v4.3.3".equals(helm.version().helmVersion()), "Unexpected Helm version");
    HelmCapabilities caps = helm.capabilities();
    require(caps.abiVersion() == 1, "Expected ABI version 1");
    require(caps.operations().size() == 46, "Expected 46 operations");

    Path tmp = Files.createTempDirectory("helm-sdk-jar-smoke-");
    try {
      Path chartDir = createSmokeChart(tmp.resolve("测试-chart"));
      PackageResult pkg =
          helm.charts()
              .packageChart(
                  PackageRequest.builder(chartDir).sourceDateEpochSeconds(1700000000L).build());
      ChartSource mem = ChartSource.fromPackage(pkg);

      var showRes = helm.charts().show(ShowRequest.of(mem, ShowSection.CHART));
      require(showRes.chartYaml().isPresent(), "show failed");
      require(
          showRes.metadata().isPresent() && "smoke".equals(showRes.metadata().orElseThrow().name()),
          "show structured metadata failed");
      TemplateResult rendered =
          helm.charts()
              .template(
                  TemplateRequest.builder(mem, "smoke", "sandbox")
                      .values(
                          ValuesInput.builder()
                              .values(Map.of("replicaCount", 2))
                              .set("message=打包验证成功")
                              .build())
                      .build());
      require(rendered.manifest().contains("打包验证成功"), "Unicode template render failed");
      require(
          helm.charts().lint(LintRequest.builder(mem, "sandbox").strict(true).build()).passed(),
          "Strict lint failed");
      require(
          Integer.valueOf(2)
              .equals(
                  helm.charts()
                      .coalesceValues(
                          new CoalesceValuesRequest(
                              mem, ValuesInput.ofMap(Map.of("replicaCount", 2))))
                      .values()
                      .get("replicaCount")),
          "coalesceValues failed");
      require(
          helm.charts().validateValues(new ValidateValuesRequest(mem, ValuesInput.empty())).valid(),
          "validateValues failed");
      var created = helm.charts().createChart(CreateChartRequest.of("smoke-scaffold"));
      require(!created.files().isEmpty(), "createChart failed");
      require(
          helm.generateRepositoryIndex(
                      GenerateRepositoryIndexRequest.builder().addChart(pkg).build())
                  .chartCount()
              == 1,
          "generateRepositoryIndex failed");
      var prOut =
          helm.charts()
              .template(
                  TemplateRequest.builder(mem, "smoke", "sandbox")
                      .postRenderer(PostRenderer.builder().addLabel("smoke", "yes").build())
                      .build());
      require(prOut.manifest().contains("smoke: \"yes\""), "postRenderer failed");

      if (args.length > 0 && !args[0].isBlank()) {
        runClusterSmoke(helm, mem, Path.of(args[0]).toAbsolutePath());
      }
      System.out.println(
          "BundledJarSmoke PASS: helm="
              + helm.version().helmVersion()
              + ", abi="
              + caps.abiVersion()
              + ", ops="
              + caps.operations().size()
              + ", module="
              + HelmClient.class.getModule().getName());
    } finally {
      deleteTree(tmp);
    }
  }

  private static void runClusterSmoke(HelmClient helm, ChartSource chart, Path mockExe)
      throws Exception {
    Process proc = new ProcessBuilder(mockExe.toString()).start();
    try (BufferedReader reader =
        new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
      String line = reader.readLine();
      require(line != null && !line.isBlank(), "mockcluster did not emit connection JSON");
      String kubeconfig = extractJsonString(line, "kubeconfigYaml");
      ClusterConnection conn = ClusterConnection.fromKubeconfig(kubeconfig).build();
      require(
          helm.clusterCapabilities(conn).cluster().compatibility()
              == ClusterCompatibility.WITHIN_SUPPORTED_RANGE,
          "Unexpected cluster compatibility");

      ReleaseClient rel = helm.releases(conn);
      ReleaseRef ref = ReleaseRef.of("sandbox", "jar-smoke");
      require(
          rel.install(InstallRequest.builder(ref, chart).disableOpenApiValidation(true).build())
                  .release()
                  .revision()
              == 1,
          "install failed");
      require(
          rel.list(ListReleasesRequest.inNamespace("sandbox").build()).total() == 1, "list failed");
      require(
          "COMPLETE".equals(rel.status(GetReleaseRequest.latest(ref)).completion()),
          "status failed");
      var readiness = rel.readiness(GetReleaseRequest.latest(ref));
      require(readiness.deployments().size() == 1 && readiness.allReady(), "readiness failed");
      require(
          "smoke".equals(rel.getMetadata(GetReleaseRequest.latest(ref)).chartName()),
          "getMetadata failed");
      require(
          rel.upgrade(
                      UpgradeRequest.builder(ref, chart)
                          .valuesYaml("message: v2\n")
                          .disableOpenApiValidation(true)
                          .build())
                  .release()
                  .revision()
              == 2,
          "upgrade failed");
      require(
          rel.diffRevisions(DiffReleaseRevisionsRequest.of(ref, 1, 2)).valuesChanged(),
          "diffRevisions failed");

      ServerSideUpgradePreviewRequest ssaReq =
          ServerSideUpgradePreviewRequest.builder(ref, chart)
              .values(ValuesInput.ofYaml("message: v3\n"))
              .disableOpenApiValidation(true)
              .build();
      PreviewResult prev = rel.previewServerSideUpgrade(ssaReq);
      require(
          rel.upgradeServerSide(
                      ServerSideUpgradeRequest.builder(ssaReq, prev.planSha256().orElseThrow())
                          .build())
                  .release()
                  .revision()
              == 3,
          "upgradeServerSide failed");
      require(
          rel.rollback(RollbackRequest.builder(ref, 1).build()).release().revision() == 4,
          "rollback failed");
      rel.uninstall(UninstallRequest.builder(ref).build());
    } finally {
      proc.getOutputStream().close();
      proc.destroyForcibly();
    }
  }

  private static String extractJsonString(String json, String key) {
    Matcher m =
        Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
            .matcher(json);
    require(m.find(), "Missing JSON field: " + key);
    return m.group(1)
        .replace("\\n", "\n")
        .replace("\\r", "\r")
        .replace("\\t", "\t")
        .replace("\\\"", "\"")
        .replace("\\\\", "\\");
  }

  private static Path createSmokeChart(Path dir) throws IOException {
    Files.createDirectories(dir.resolve("templates"));
    Files.writeString(
        dir.resolve("Chart.yaml"),
        "apiVersion: v2\nname: smoke\nversion: 1.0.0\ntype: application\ndescription: smoke\n");
    Files.writeString(dir.resolve("values.yaml"), "message: ok\nreplicaCount: 1\n");
    Files.writeString(
        dir.resolve("values.schema.json"),
        "{\"type\":\"object\",\"properties\":{\"replicaCount\":{\"type\":\"integer\",\"minimum\":0}}}\n");
    Files.writeString(
        dir.resolve("templates/app.yaml"),
        """
        apiVersion: v1
        kind: ConfigMap
        metadata:
          name: {{ .Release.Name }}-cm
        data:
          message: {{ .Values.message | quote }}
        ---
        apiVersion: apps/v1
        kind: Deployment
        metadata:
          name: {{ .Release.Name }}-web
        spec:
          replicas: {{ .Values.replicaCount }}
          selector:
            matchLabels:
              app: smoke
          template:
            metadata:
              labels:
                app: smoke
            spec:
              containers:
              - name: web
                image: busybox:1.36
        """);
    return dir;
  }

  private static void deleteTree(Path root) throws IOException {
    try (var walk = Files.walk(root)) {
      for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) {
        Files.deleteIfExists(p);
      }
    }
  }

  private static void require(boolean condition, String message) {
    if (!condition) {
      throw new IllegalStateException(message);
    }
  }
}
