// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.internal;

import com.luhuiguo.helm.CancelToken;
import com.luhuiguo.helm.ChartFile;
import com.luhuiguo.helm.ChartSource;
import com.luhuiguo.helm.HelmCapabilities;
import com.luhuiguo.helm.HelmClient;
import com.luhuiguo.helm.HelmErrorCode;
import com.luhuiguo.helm.HelmException;
import com.luhuiguo.helm.HelmLoadOptions;
import com.luhuiguo.helm.HelmVersion;
import com.luhuiguo.helm.PackageResult;
import com.luhuiguo.helm.chart.ChartClient;
import com.luhuiguo.helm.chart.ChartMetadata;
import com.luhuiguo.helm.chart.CoalesceValuesRequest;
import com.luhuiguo.helm.chart.CoalesceValuesResult;
import com.luhuiguo.helm.chart.CreateChartRequest;
import com.luhuiguo.helm.chart.CreateChartResult;
import com.luhuiguo.helm.chart.LintDiagnostic;
import com.luhuiguo.helm.chart.LintRequest;
import com.luhuiguo.helm.chart.LintResult;
import com.luhuiguo.helm.chart.LintSeverity;
import com.luhuiguo.helm.chart.PackageRequest;
import com.luhuiguo.helm.chart.ShowRequest;
import com.luhuiguo.helm.chart.ShowResult;
import com.luhuiguo.helm.chart.ShowSection;
import com.luhuiguo.helm.chart.TemplateHook;
import com.luhuiguo.helm.chart.TemplateRequest;
import com.luhuiguo.helm.chart.TemplateResult;
import com.luhuiguo.helm.chart.ValidateValuesRequest;
import com.luhuiguo.helm.chart.ValidateValuesResult;
import com.luhuiguo.helm.cluster.ClusterCapabilitiesResult;
import com.luhuiguo.helm.cluster.ClusterConnection;
import com.luhuiguo.helm.cluster.ClusterVersionInfo;
import com.luhuiguo.helm.dependency.DependencyArtifact;
import com.luhuiguo.helm.dependency.DependencyClient;
import com.luhuiguo.helm.dependency.DependencyEvidence;
import com.luhuiguo.helm.dependency.DependencyListResult;
import com.luhuiguo.helm.dependency.DependencyOciSource;
import com.luhuiguo.helm.dependency.DependencyRepositorySource;
import com.luhuiguo.helm.dependency.DependencyRequest;
import com.luhuiguo.helm.dependency.DependencyResult;
import com.luhuiguo.helm.dependency.DependencyStatus;
import com.luhuiguo.helm.oci.ListOciReferrersRequest;
import com.luhuiguo.helm.oci.OciChartDescriptor;
import com.luhuiguo.helm.oci.OciChartRequest;
import com.luhuiguo.helm.oci.OciClient;
import com.luhuiguo.helm.oci.OciReferrerDescriptor;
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
import com.luhuiguo.helm.release.DeploymentCondition;
import com.luhuiguo.helm.release.DeploymentReadiness;
import com.luhuiguo.helm.release.DeploymentReadinessObservation;
import com.luhuiguo.helm.release.DiffReleaseRevisionsRequest;
import com.luhuiguo.helm.release.DiffReleaseRevisionsResult;
import com.luhuiguo.helm.release.GetReleaseContentRequest;
import com.luhuiguo.helm.release.GetReleaseRequest;
import com.luhuiguo.helm.release.GetReleaseValuesRequest;
import com.luhuiguo.helm.release.HistoryRequest;
import com.luhuiguo.helm.release.InstallPreviewRequest;
import com.luhuiguo.helm.release.InstallRequest;
import com.luhuiguo.helm.release.InstallResult;
import com.luhuiguo.helm.release.ListReleasesRequest;
import com.luhuiguo.helm.release.PreviewAction;
import com.luhuiguo.helm.release.PreviewMode;
import com.luhuiguo.helm.release.PreviewResult;
import com.luhuiguo.helm.release.ReleaseClient;
import com.luhuiguo.helm.release.ReleaseContentResult;
import com.luhuiguo.helm.release.ReleaseContentSection;
import com.luhuiguo.helm.release.ReleaseHook;
import com.luhuiguo.helm.release.ReleaseMetadataDependency;
import com.luhuiguo.helm.release.ReleaseMetadataInfo;
import com.luhuiguo.helm.release.ReleaseMetadataResult;
import com.luhuiguo.helm.release.ReleasePage;
import com.luhuiguo.helm.release.ReleaseReadinessResult;
import com.luhuiguo.helm.release.ReleaseRef;
import com.luhuiguo.helm.release.ReleaseStatus;
import com.luhuiguo.helm.release.ReleaseStatusResult;
import com.luhuiguo.helm.release.ReleaseSummary;
import com.luhuiguo.helm.release.ReleaseTestHookResult;
import com.luhuiguo.helm.release.ReleaseTestOutcome;
import com.luhuiguo.helm.release.ReleaseTestRequest;
import com.luhuiguo.helm.release.ReleaseTestResult;
import com.luhuiguo.helm.release.ReleaseValuesMode;
import com.luhuiguo.helm.release.ReleaseValuesResult;
import com.luhuiguo.helm.release.ResourceDiffEntry;
import com.luhuiguo.helm.release.ResourceObservation;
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
import com.luhuiguo.helm.repository.GenerateRepositoryIndexRequest;
import com.luhuiguo.helm.repository.GenerateRepositoryIndexResult;
import com.luhuiguo.helm.repository.IndexChartInput;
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
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;

/** Default thread-safe implementation of {@link HelmClient} and its domain sub-clients. */
public final class DefaultHelmClient implements HelmClient {
  private static final ConcurrentHashMap<String, NativeBridge> BUNDLED_CACHE =
      new ConcurrentHashMap<>();

  private final NativeTransport transport;
  private final ChartClient chartClient;
  private final DependencyClient dependencyClient;
  private final ProvenanceClient provenanceClient;
  private volatile HelmCapabilities cachedCapabilities;

  /**
   * Constructs a client over a supplied {@link NativeTransport} (used both internally and for unit
   * tests without loading native libraries).
   *
   * @param transport underlying native transport
   */
  public DefaultHelmClient(NativeTransport transport) {
    this.transport = Objects.requireNonNull(transport, "transport");
    this.chartClient = new DefaultChartClient(transport);
    this.dependencyClient = new DefaultDependencyClient(transport);
    this.provenanceClient = new DefaultProvenanceClient(transport, this.chartClient);
  }

  /**
   * Loads the bundled platform native library with caching by extraction configuration.
   *
   * @param options load options
   * @return thread-safe Helm client
   */
  public static HelmClient loadBundled(HelmLoadOptions options) {
    Objects.requireNonNull(options, "options");
    String cacheKey =
        options.extractDirectory().map(Path::toString).orElse("<default>")
            + "|"
            + System.getProperty(BundledNativeLibrary.EXTRACT_DIR_PROPERTY, "")
            + "|"
            + options.allowEmbeddedLibrary();
    NativeBridge base =
        BUNDLED_CACHE.computeIfAbsent(
            cacheKey,
            ignored ->
                BundledNativeLibrary.loadBundled(
                    HelmClient.class.getClassLoader(),
                    HelmLoadOptions.builder()
                        .extractDirectory(options.extractDirectory().orElse(null))
                        .allowEmbeddedLibrary(options.allowEmbeddedLibrary())
                        .build()));
    NativeBridge configured = base.withExecutor(options.nativeCallExecutor().orElse(null));
    return new DefaultHelmClient(configured);
  }

  /**
   * Loads an explicit native shared library path.
   *
   * @param nativeLibrary absolute host path
   * @param executor optional platform-thread executor
   * @return thread-safe Helm client
   */
  public static HelmClient loadExplicit(Path nativeLibrary, Executor executor) {
    NativeBridge bridge = NativeBridge.open(nativeLibrary, executor);
    return new DefaultHelmClient(bridge);
  }

  @Override
  public HelmVersion version() {
    JsonNode res = Protocol.call(transport, "version", null, null);
    return new HelmVersion(Protocol.requiredText(res, "helmVersion"));
  }

  @Override
  public HelmCapabilities capabilities() {
    HelmCapabilities existing = cachedCapabilities;
    if (existing != null) {
      return existing;
    }
    JsonNode res = Protocol.call(transport, "capabilities", null, null);
    HelmCapabilities caps =
        new HelmCapabilities(
            Protocol.requiredInt(res, "abiVersion"),
            Protocol.requiredText(res, "helmVersion"),
            Protocol.stringList(res.get("operations")),
            Protocol.stringList(res.get("features")),
            Protocol.stringList(res.get("storageDrivers")),
            Protocol.stringList(res.get("waitStrategies")),
            Protocol.stringList(res.get("guardrailScopes")));
    cachedCapabilities = caps;
    return caps;
  }

  @Override
  public ChartClient charts() {
    return chartClient;
  }

  @Override
  public ClusterCapabilitiesResult clusterCapabilities(ClusterConnection connection) {
    return clusterCapabilities(connection, null);
  }

  @Override
  public ClusterCapabilitiesResult clusterCapabilities(
      ClusterConnection connection, CancelToken cancelToken) {
    Objects.requireNonNull(connection, "connection");
    JsonObject req = Protocol.objectNode();
    req.set("connection", WireCodecs.encodeClusterConnection(connection));
    JsonNode res = Protocol.call(transport, "clusterCapabilities", req, cancelToken);
    return new ClusterCapabilitiesResult(
        WireCodecs.decodeClusterVersion(res.get("cluster")),
        Protocol.stringList(res.get("apiVersions")));
  }

  @Override
  public ReleaseClient releases(ClusterConnection connection) {
    return new DefaultReleaseClient(transport, Objects.requireNonNull(connection, "connection"));
  }

  @Override
  public RepositoryClient repositories(RepositoryConnection connection) {
    return new DefaultRepositoryClient(
        transport, Objects.requireNonNull(connection, "connection"), provenanceClient);
  }

  @Override
  public GenerateRepositoryIndexResult generateRepositoryIndex(
      GenerateRepositoryIndexRequest request) {
    Objects.requireNonNull(request, "request");
    JsonObject req = Protocol.objectNode();
    JsonArray charts = Protocol.arrayNode();
    for (IndexChartInput entry : request.charts()) {
      JsonObject item = Protocol.objectNode();
      item.set("chart", WireCodecs.encodeChartSource(entry.chart()));
      entry.fileName().ifPresent(fn -> item.put("fileName", fn));
      charts.add(item);
    }
    req.set("charts", charts);
    request.baseUrl().ifPresent(u -> req.put("baseUrl", u.toString()));
    request.existingIndexYaml().ifPresent(y -> req.put("existingIndexYaml", y));
    request.generatedAtEpochSeconds().ifPresent(e -> req.put("generatedAtEpochSeconds", e));
    Protocol.putStringMap(req, "annotations", request.annotations());
    JsonNode res = Protocol.call(transport, "generateRepositoryIndex", req, null);
    return new GenerateRepositoryIndexResult(
        Protocol.requiredText(res, "indexYaml"),
        Protocol.requiredText(res, "sha256"),
        res.path("chartCount").asInt(0),
        res.path("versionCount").asInt(0));
  }

  @Override
  public OciClient oci(OciRegistryConnection connection) {
    return new DefaultOciClient(
        transport, Objects.requireNonNull(connection, "connection"), provenanceClient);
  }

  @Override
  public DependencyClient dependencies() {
    return dependencyClient;
  }

  @Override
  public ProvenanceClient provenance() {
    return provenanceClient;
  }

  private static final class DefaultChartClient implements ChartClient {
    private final NativeTransport transport;

    private DefaultChartClient(NativeTransport transport) {
      this.transport = transport;
    }

    @Override
    public ShowResult show(ShowRequest request) {
      Objects.requireNonNull(request, "request");
      JsonObject req = Protocol.objectNode();
      req.set("source", WireCodecs.encodeChartSource(request.source()));
      req.put("section", request.section().name());
      JsonNode res = Protocol.call(transport, "show", req, null);
      Optional<ChartFile> readme =
          res.hasNonNull("readme")
              ? Optional.of(WireCodecs.decodeChartFile(res.get("readme")))
              : Optional.empty();
      Optional<ChartMetadata> metadata =
          res.hasNonNull("metadata")
              ? Optional.of(WireCodecs.decodeChartMetadata(res.get("metadata")))
              : Optional.empty();
      return new ShowResult(
          ShowSection.valueOf(Protocol.requiredText(res, "section")),
          Protocol.optionalPreservingEmptyText(res, "chartYaml"),
          Protocol.optionalPreservingEmptyText(res, "valuesYaml"),
          readme,
          WireCodecs.decodeChartFiles(res.get("crds")),
          metadata);
    }

    @Override
    public TemplateResult template(TemplateRequest request) {
      return template(request, null);
    }

    @Override
    public TemplateResult template(TemplateRequest request, CancelToken cancelToken) {
      Objects.requireNonNull(request, "request");
      JsonObject req = Protocol.objectNode();
      req.set("source", WireCodecs.encodeChartSource(request.source()));
      req.put("releaseName", request.releaseName());
      req.put("namespace", request.namespace());
      JsonObject vals = WireCodecs.encodeValues(request.values());
      if (vals != null) {
        req.set("values", vals);
      }
      request.kubeVersion().ifPresent(kv -> req.put("kubeVersion", kv));
      Protocol.putStringArray(req, "apiVersions", request.apiVersions());
      if (request.isUpgrade()) {
        req.put("isUpgrade", true);
      }
      if (request.revision() > 0) {
        req.put("revision", request.revision());
      }
      if (request.includeCrds()) {
        req.put("includeCrds", true);
      }
      if (request.skipSchemaValidation()) {
        req.put("skipSchemaValidation", true);
      }
      if (request.strict()) {
        req.put("strict", true);
      }
      if (request.enableDns()) {
        req.put("enableDns", true);
      }
      if (request.subNotes()) {
        req.put("subNotes", true);
      }
      if (request.skipTests()) {
        req.put("skipTests", true);
      }
      Protocol.putStringArray(req, "showOnly", request.showOnly());
      request
          .clusterConnection()
          .ifPresent(c -> req.set("connection", WireCodecs.encodeClusterConnection(c)));
      request
          .postRenderer()
          .ifPresent(pr -> req.set("postRenderer", WireCodecs.encodePostRenderer(pr)));
      request.timeout().ifPresent(d -> req.put("timeoutMillis", Math.toIntExact(d.toMillis())));

      JsonNode res = Protocol.call(transport, "template", req, cancelToken);
      List<TemplateHook> hooks = new ArrayList<>();
      JsonNode hookArr = res.get("hooks");
      if (hookArr != null && hookArr.isArray()) {
        for (JsonNode item : hookArr) {
          hooks.add(
              new TemplateHook(
                  Protocol.requiredText(item, "name"),
                  Protocol.requiredText(item, "path"),
                  Protocol.requiredText(item, "manifest")));
        }
      }
      Optional<ClusterVersionInfo> cluster =
          res.hasNonNull("cluster")
              ? Optional.of(WireCodecs.decodeClusterVersion(res.get("cluster")))
              : Optional.empty();
      return new TemplateResult(
          Protocol.optionalPreservingEmptyText(res, "manifest").orElse(""),
          hooks,
          Protocol.optionalPreservingEmptyText(res, "notes").orElse(""),
          WireCodecs.decodeChartFiles(res.get("crds")),
          cluster);
    }

    @Override
    public PackageResult packageChart(PackageRequest request) {
      Objects.requireNonNull(request, "request");
      JsonObject req = Protocol.objectNode();
      req.put("chartPath", HostPath.requireAbsoluteHostPath(request.chartPath(), "chartPath"));
      request.sourceDateEpochSeconds().ifPresent(s -> req.put("sourceDateEpochSeconds", s));
      request.version().ifPresent(v -> req.put("version", v));
      request.appVersion().ifPresent(a -> req.put("appVersion", a));
      JsonNode res = Protocol.call(transport, "package", req, null);
      return WireCodecs.decodePackageResult(res);
    }

    @Override
    public LintResult lint(LintRequest request) {
      Objects.requireNonNull(request, "request");
      JsonObject req = Protocol.objectNode();
      req.set("source", WireCodecs.encodeChartSource(request.source()));
      req.put("namespace", request.namespace());
      JsonObject vals = WireCodecs.encodeValues(request.values());
      if (vals != null) {
        req.set("values", vals);
      }
      req.put("strict", request.strict());
      request.kubeVersion().ifPresent(kv -> req.put("kubeVersion", kv));
      if (request.withSubcharts()) {
        req.put("withSubcharts", true);
      }
      if (request.skipSchemaValidation()) {
        req.put("skipSchemaValidation", true);
      }
      JsonNode res = Protocol.call(transport, "lint", req, null);
      List<LintDiagnostic> diags = new ArrayList<>();
      JsonNode arr = res.get("diagnostics");
      if (arr != null && arr.isArray()) {
        for (JsonNode item : arr) {
          diags.add(
              new LintDiagnostic(
                  LintSeverity.valueOf(Protocol.requiredText(item, "severity")),
                  Protocol.requiredText(item, "path"),
                  Protocol.requiredText(item, "code"),
                  Protocol.requiredText(item, "message")));
        }
      }
      return new LintResult(Protocol.optionalBoolean(res, "passed"), diags);
    }

    @Override
    public CoalesceValuesResult coalesceValues(CoalesceValuesRequest request) {
      Objects.requireNonNull(request, "request");
      JsonObject req = Protocol.objectNode();
      req.set("source", WireCodecs.encodeChartSource(request.source()));
      JsonObject vals = WireCodecs.encodeValues(request.values());
      if (vals != null) {
        req.set("values", vals);
      }
      JsonNode res = Protocol.call(transport, "coalesceValues", req, null);
      return new CoalesceValuesResult(
          Protocol.genericMap(res.get("values")), Protocol.requiredText(res, "valuesYaml"));
    }

    @Override
    public ValidateValuesResult validateValues(ValidateValuesRequest request) {
      Objects.requireNonNull(request, "request");
      JsonObject req = Protocol.objectNode();
      req.set("source", WireCodecs.encodeChartSource(request.source()));
      JsonObject vals = WireCodecs.encodeValues(request.values());
      if (vals != null) {
        req.set("values", vals);
      }
      JsonNode res = Protocol.call(transport, "validateValues", req, null);
      return new ValidateValuesResult(
          Protocol.optionalBoolean(res, "valid"),
          Protocol.optionalBoolean(res, "hasSchema"),
          Protocol.optionalText(res, "detail"));
    }

    @Override
    public CreateChartResult createChart(CreateChartRequest request) {
      Objects.requireNonNull(request, "request");
      JsonObject req = Protocol.objectNode();
      req.put("name", request.name());
      request.version().ifPresent(v -> req.put("version", v));
      request.appVersion().ifPresent(a -> req.put("appVersion", a));
      request.description().ifPresent(d -> req.put("description", d));
      request.starter().ifPresent(s -> req.set("starter", WireCodecs.encodeChartSource(s)));
      request.sourceDateEpochSeconds().ifPresent(e -> req.put("sourceDateEpochSeconds", e));
      JsonNode res = Protocol.call(transport, "createChart", req, null);
      return new CreateChartResult(
          WireCodecs.decodePackageResult(res.get("archive")),
          WireCodecs.decodeChartFiles(res.get("files")));
    }
  }

  private static final class DefaultReleaseClient implements ReleaseClient {
    private final NativeTransport transport;
    private final ClusterConnection connection;

    private DefaultReleaseClient(NativeTransport transport, ClusterConnection connection) {
      this.transport = transport;
      this.connection = connection;
    }

    @Override
    public ReleasePage list(ListReleasesRequest request) {
      return list(request, null);
    }

    @Override
    public ReleasePage list(ListReleasesRequest request, CancelToken cancelToken) {
      Objects.requireNonNull(request, "request");
      JsonObject req = Protocol.objectNode();
      req.set("connection", WireCodecs.encodeClusterConnection(connection));
      request.namespace().ifPresent(ns -> req.put("namespace", ns));
      if (request.isAllNamespaces()) {
        req.put("allNamespaces", true);
      }
      request.filter().ifPresent(f -> req.put("filter", f));
      request.selector().ifPresent(s -> req.put("selector", s));
      if (!request.statuses().isEmpty()) {
        JsonArray statuses = Protocol.arrayNode();
        for (ReleaseStatus st : request.statuses()) {
          statuses.add(st.name());
        }
        req.set("statuses", statuses);
      }
      req.put("sort", request.sort().name());
      if (request.limit() > 0) {
        req.put("limit", request.limit());
      }
      if (request.offset() > 0) {
        req.put("offset", request.offset());
      }
      return decodeReleasePage(Protocol.call(transport, "listReleases", req, cancelToken));
    }

    @Override
    public ReleasePage history(HistoryRequest request) {
      return history(request, null);
    }

    @Override
    public ReleasePage history(HistoryRequest request, CancelToken cancelToken) {
      Objects.requireNonNull(request, "request");
      JsonObject req = Protocol.objectNode();
      req.set("connection", WireCodecs.encodeClusterConnection(connection));
      req.set("release", WireCodecs.encodeReleaseRef(request.release()));
      if (request.max() > 0) {
        req.put("max", request.max());
      }
      return decodeReleasePage(Protocol.call(transport, "history", req, cancelToken));
    }

    @Override
    public ReleaseMetadataResult get(GetReleaseRequest request) {
      return get(request, null);
    }

    @Override
    public ReleaseMetadataResult get(GetReleaseRequest request, CancelToken cancelToken) {
      JsonNode res =
          Protocol.call(transport, "getRelease", encodeGetReleaseRequest(request), cancelToken);
      return new ReleaseMetadataResult(
          WireCodecs.decodeClusterVersion(res.get("cluster")),
          WireCodecs.decodeReleaseSummary(res.get("release")));
    }

    @Override
    public ReleaseMetadataInfo getMetadata(GetReleaseRequest request) {
      return getMetadata(request, null);
    }

    @Override
    public ReleaseMetadataInfo getMetadata(GetReleaseRequest request, CancelToken cancelToken) {
      JsonNode res =
          Protocol.call(
              transport, "getReleaseMetadata", encodeGetReleaseRequest(request), cancelToken);
      List<ReleaseMetadataDependency> deps = new ArrayList<>();
      JsonNode depArr = res.get("dependencies");
      if (depArr != null && depArr.isArray()) {
        for (JsonNode d : depArr) {
          deps.add(
              new ReleaseMetadataDependency(
                  Protocol.requiredText(d, "name"),
                  Protocol.optionalText(d, "version").orElse(""),
                  Protocol.optionalText(d, "repository")));
        }
      }
      return new ReleaseMetadataInfo(
          WireCodecs.decodeClusterVersion(res.get("cluster")),
          Protocol.requiredText(res, "name"),
          Protocol.requiredText(res, "namespace"),
          Protocol.requiredInt(res, "revision"),
          ReleaseStatus.fromWire(Protocol.optionalText(res, "status").orElse("UNKNOWN")),
          Protocol.requiredText(res, "chartName"),
          Protocol.requiredText(res, "chartVersion"),
          Protocol.optionalText(res, "appVersion"),
          Protocol.optionalInstant(res, "deployedAt"),
          ApplyMethod.fromWire(Protocol.optionalText(res, "applyMethod").orElse("CLIENT_SIDE")),
          Protocol.stringMap(res.get("annotations")),
          Protocol.stringMap(res.get("labels")),
          deps);
    }

    @Override
    public ReleaseValuesResult getValues(GetReleaseValuesRequest request) {
      return getValues(request, null);
    }

    @Override
    public ReleaseValuesResult getValues(GetReleaseValuesRequest request, CancelToken cancelToken) {
      Objects.requireNonNull(request, "request");
      JsonObject req = Protocol.objectNode();
      req.set("connection", WireCodecs.encodeClusterConnection(connection));
      req.set("release", WireCodecs.encodeReleaseRef(request.release()));
      if (request.revision() > 0) {
        req.put("revision", request.revision());
      }
      req.put("mode", request.mode().name());
      JsonNode res = Protocol.call(transport, "getReleaseValues", req, cancelToken);
      JsonNode relNode = res.get("release");
      ReleaseRef ref =
          new ReleaseRef(
              Protocol.requiredText(relNode, "namespace"), Protocol.requiredText(relNode, "name"));
      JsonNode valuesNode = res.get("values");
      Map<String, Object> valuesMap = Protocol.genericMap(valuesNode);
      String valuesJson =
          Protocol.optionalText(res, "valuesJson")
              .orElseGet(() ->
                  valuesNode != null && valuesNode.isObject()
                      ? JsonCodec.writeString(valuesNode)
                      : JsonCodec.writeGenericObject(valuesMap));
      return new ReleaseValuesResult(
          WireCodecs.decodeClusterVersion(res.get("cluster")),
          ref,
          Protocol.requiredInt(res, "revision"),
          ReleaseValuesMode.valueOf(Protocol.requiredText(res, "mode")),
          valuesMap,
          valuesJson);
    }

    @Override
    public ReleaseContentResult getContent(GetReleaseContentRequest request) {
      return getContent(request, null);
    }

    @Override
    public ReleaseContentResult getContent(
        GetReleaseContentRequest request, CancelToken cancelToken) {
      Objects.requireNonNull(request, "request");
      JsonObject req = Protocol.objectNode();
      req.set("connection", WireCodecs.encodeClusterConnection(connection));
      req.set("release", WireCodecs.encodeReleaseRef(request.release()));
      if (request.revision() > 0) {
        req.put("revision", request.revision());
      }
      req.put("section", request.section().name());
      JsonNode res = Protocol.call(transport, "getReleaseContent", req, cancelToken);
      List<ReleaseHook> hooks = new ArrayList<>();
      JsonNode hookArr = res.get("hooks");
      if (hookArr != null && hookArr.isArray()) {
        for (JsonNode item : hookArr) {
          hooks.add(
              new ReleaseHook(
                  Protocol.requiredText(item, "name"),
                  Protocol.requiredText(item, "kind"),
                  Protocol.requiredText(item, "path"),
                  Protocol.requiredText(item, "manifest"),
                  Protocol.requiredText(item, "manifestSha256"),
                  Protocol.stringList(item.get("events")),
                  item.path("weight").asInt(0),
                  Protocol.stringList(item.get("deletePolicies")),
                  Protocol.optionalText(item, "lastRunPhase")));
        }
      }
      return new ReleaseContentResult(
          WireCodecs.decodeClusterVersion(res.get("cluster")),
          WireCodecs.decodeReleaseSummary(res.get("release")),
          ReleaseContentSection.valueOf(Protocol.requiredText(res, "section")),
          Protocol.optionalPreservingEmptyText(res, "text"),
          hooks);
    }

    @Override
    public ReleaseStatusResult status(GetReleaseRequest request) {
      return status(request, null);
    }

    @Override
    public ReleaseStatusResult status(GetReleaseRequest request, CancelToken cancelToken) {
      JsonNode res =
          Protocol.call(
              transport, "getReleaseStatus", encodeGetReleaseRequest(request), cancelToken);
      List<ResourceObservation> observations = new ArrayList<>();
      JsonNode arr = res.get("observations");
      if (arr != null && arr.isArray()) {
        for (JsonNode item : arr) {
          observations.add(
              new ResourceObservation(
                  Protocol.requiredText(item, "apiVersion"),
                  Protocol.requiredText(item, "kind"),
                  Protocol.requiredText(item, "namespace"),
                  Protocol.requiredText(item, "name"),
                  Protocol.requiredText(item, "state"),
                  Protocol.optionalText(item, "uid"),
                  Protocol.optionalText(item, "reason")));
        }
      }
      return new ReleaseStatusResult(
          WireCodecs.decodeClusterVersion(res.get("cluster")),
          WireCodecs.decodeReleaseSummary(res.get("release")),
          Protocol.requiredText(res, "completion"),
          observations);
    }

    @Override
    public ReleaseReadinessResult readiness(GetReleaseRequest request) {
      return readiness(request, null);
    }

    @Override
    public ReleaseReadinessResult readiness(GetReleaseRequest request, CancelToken cancelToken) {
      JsonNode res =
          Protocol.call(
              transport, "getReleaseReadiness", encodeGetReleaseRequest(request), cancelToken);
      List<DeploymentReadinessObservation> deps = new ArrayList<>();
      JsonNode arr = res.get("deployments");
      if (arr != null && arr.isArray()) {
        for (JsonNode item : arr) {
          Optional<DeploymentReadiness> detail =
              item.hasNonNull("readiness")
                  ? Optional.of(decodeDeploymentReadiness(item.get("readiness")))
                  : Optional.empty();
          deps.add(
              new DeploymentReadinessObservation(
                  Protocol.requiredText(item, "apiVersion"),
                  Protocol.requiredText(item, "kind"),
                  Protocol.requiredText(item, "namespace"),
                  Protocol.requiredText(item, "name"),
                  Protocol.requiredText(item, "state"),
                  Protocol.optionalText(item, "reason"),
                  detail));
        }
      }
      return new ReleaseReadinessResult(
          WireCodecs.decodeClusterVersion(res.get("cluster")),
          WireCodecs.decodeReleaseSummary(res.get("release")),
          Protocol.requiredText(res, "completion"),
          Protocol.optionalBoolean(res, "allReady"),
          res.path("otherKindCount").asInt(0),
          deps,
          WireCodecs.decodeResourceReadinessList(res.get("resources")));
    }

    @Override
    public DiffReleaseRevisionsResult diffRevisions(DiffReleaseRevisionsRequest request) {
      return diffRevisions(request, null);
    }

    @Override
    public DiffReleaseRevisionsResult diffRevisions(
        DiffReleaseRevisionsRequest request, CancelToken cancelToken) {
      Objects.requireNonNull(request, "request");
      JsonObject req = Protocol.objectNode();
      req.set("connection", WireCodecs.encodeClusterConnection(connection));
      req.set("release", WireCodecs.encodeReleaseRef(request.release()));
      req.put("fromRevision", request.fromRevision());
      if (request.toRevision() > 0) {
        req.put("toRevision", request.toRevision());
      }
      putFlagIfTrue(req, "includeYaml", request.includeYaml());
      JsonNode res = Protocol.call(transport, "diffReleaseRevisions", req, cancelToken);
      List<ResourceDiffEntry> entries = new ArrayList<>();
      JsonNode arr = res.get("resources");
      if (arr != null && arr.isArray()) {
        for (JsonNode item : arr) {
          entries.add(
              new ResourceDiffEntry(
                  Protocol.requiredText(item, "apiVersion"),
                  Protocol.requiredText(item, "kind"),
                  Protocol.requiredText(item, "namespace"),
                  Protocol.requiredText(item, "name"),
                  PreviewAction.fromWire(Protocol.optionalText(item, "action").orElse("NO_CHANGE")),
                  item.path("changeCount").asInt(0),
                  Protocol.optionalText(item, "fromYaml"),
                  Protocol.optionalText(item, "toYaml")));
        }
      }
      return new DiffReleaseRevisionsResult(
          WireCodecs.decodeClusterVersion(res.get("cluster")),
          WireCodecs.decodeReleaseSummary(res.get("fromRelease")),
          WireCodecs.decodeReleaseSummary(res.get("toRelease")),
          Protocol.requiredText(res, "fromManifestSha256"),
          Protocol.requiredText(res, "toManifestSha256"),
          Protocol.optionalBoolean(res, "chartChanged"),
          Protocol.optionalBoolean(res, "valuesChanged"),
          entries);
    }

    @Override
    public InstallResult install(InstallRequest request) {
      return install(request, null);
    }

    @Override
    public InstallResult install(InstallRequest request, CancelToken cancelToken) {
      Objects.requireNonNull(request, "request");
      JsonObject req = Protocol.objectNode();
      req.set("connection", WireCodecs.encodeClusterConnection(connection));
      JsonObject relNode = Protocol.objectNode();
      relNode.put("namespace", request.namespace());
      request.releaseName().ifPresent(n -> relNode.put("name", n));
      req.set("release", relNode);
      req.set("chart", WireCodecs.encodeChartSource(request.chart()));
      JsonObject vals = WireCodecs.encodeValues(request.values());
      if (vals != null) {
        req.set("values", vals);
      }
      putFlagIfTrue(req, "createNamespace", request.createNamespace());
      putFlagIfTrue(req, "replace", request.replace());
      putFlagIfTrue(req, "generateName", request.generateName());
      request.nameTemplate().ifPresent(t -> req.put("nameTemplate", t));
      request.serverSideApply().ifPresent(b -> req.put("serverSideApply", b));
      request.fieldManager().ifPresent(fm -> req.put("fieldManager", fm));
      putFlagIfTrue(req, "forceConflicts", request.forceConflicts());
      putFlagIfTrue(req, "forceReplace", request.forceReplace());
      putFlagIfTrue(req, "takeOwnership", request.takeOwnership());
      putFlagIfTrue(req, "disableHooks", request.disableHooks());
      putFlagIfTrue(req, "skipCrds", request.skipCrds());
      putFlagIfTrue(req, "subNotes", request.subNotes());
      putFlagIfTrue(req, "enableDns", request.enableDns());
      putFlagIfTrue(req, "skipSchemaValidation", request.skipSchemaValidation());
      putFlagIfTrue(req, "disableOpenApiValidation", request.disableOpenApiValidation());
      putFlagIfTrue(req, "rollbackOnFailure", request.rollbackOnFailure());
      req.put("waitStrategy", request.waitStrategy().name());
      putFlagIfTrue(req, "waitForJobs", request.waitForJobs());
      request.description().ifPresent(d -> req.put("description", d));
      Protocol.putStringMap(req, "labels", request.labels());
      req.put("dryRunStrategy", request.dryRunStrategy().name());
      putFlagIfTrue(req, "hideSecret", request.hideSecret());
      request
          .postRenderer()
          .ifPresent(pr -> req.set("postRenderer", WireCodecs.encodePostRenderer(pr)));
      request.guardrails().ifPresent(g -> req.set("guardrails", WireCodecs.encodeGuardrails(g)));

      JsonNode res = Protocol.call(transport, "install", req, cancelToken);
      return new InstallResult(
          WireCodecs.decodeClusterVersion(res.get("cluster")),
          WireCodecs.decodeReleaseSummary(res.get("release")),
          Protocol.optionalText(res, "chartSha256"),
          Protocol.requiredText(res, "manifestSha256"),
          WireCodecs.decodeAppliedResources(res.get("resources")),
          Protocol.optionalText(res, "notes"));
    }

    @Override
    public UpgradeResult upgrade(UpgradeRequest request) {
      return upgrade(request, null);
    }

    @Override
    public UpgradeResult upgrade(UpgradeRequest request, CancelToken cancelToken) {
      Objects.requireNonNull(request, "request");
      JsonObject req = Protocol.objectNode();
      req.set("connection", WireCodecs.encodeClusterConnection(connection));
      req.set("release", WireCodecs.encodeReleaseRef(request.release()));
      req.set("chart", WireCodecs.encodeChartSource(request.chart()));
      JsonObject vals = WireCodecs.encodeValues(request.values());
      if (vals != null) {
        req.set("values", vals);
      }
      putFlagIfTrue(req, "installIfMissing", request.installIfMissing());
      putFlagIfTrue(req, "createNamespace", request.createNamespace());
      req.put("valuesPolicy", request.valuesPolicy().name());
      req.put("serverSideApply", request.serverSideApply().name());
      request.fieldManager().ifPresent(fm -> req.put("fieldManager", fm));
      putFlagIfTrue(req, "forceConflicts", request.forceConflicts());
      putFlagIfTrue(req, "forceReplace", request.forceReplace());
      putFlagIfTrue(req, "takeOwnership", request.takeOwnership());
      putFlagIfTrue(req, "disableHooks", request.disableHooks());
      putFlagIfTrue(req, "skipCrds", request.skipCrds());
      putFlagIfTrue(req, "subNotes", request.subNotes());
      putFlagIfTrue(req, "enableDns", request.enableDns());
      putFlagIfTrue(req, "skipSchemaValidation", request.skipSchemaValidation());
      putFlagIfTrue(req, "disableOpenApiValidation", request.disableOpenApiValidation());
      putFlagIfTrue(req, "cleanupOnFail", request.cleanupOnFail());
      putFlagIfTrue(req, "rollbackOnFailure", request.rollbackOnFailure());
      if (request.maxHistory() > 0) {
        req.put("maxHistory", request.maxHistory());
      }
      req.put("waitStrategy", request.waitStrategy().name());
      putFlagIfTrue(req, "waitForJobs", request.waitForJobs());
      request.description().ifPresent(d -> req.put("description", d));
      Protocol.putStringMap(req, "labels", request.labels());
      req.put("dryRunStrategy", request.dryRunStrategy().name());
      putFlagIfTrue(req, "hideSecret", request.hideSecret());
      request
          .postRenderer()
          .ifPresent(pr -> req.set("postRenderer", WireCodecs.encodePostRenderer(pr)));
      request.guardrails().ifPresent(g -> req.set("guardrails", WireCodecs.encodeGuardrails(g)));

      JsonNode res = Protocol.call(transport, "upgrade", req, cancelToken);
      Optional<ReleaseSummary> prev =
          res.hasNonNull("previousRelease")
              ? Optional.of(WireCodecs.decodeReleaseSummary(res.get("previousRelease")))
              : Optional.empty();
      return new UpgradeResult(
          WireCodecs.decodeClusterVersion(res.get("cluster")),
          prev,
          WireCodecs.decodeReleaseSummary(res.get("release")),
          Protocol.optionalText(res, "chartSha256"),
          Protocol.requiredText(res, "manifestSha256"),
          WireCodecs.decodeAppliedResources(res.get("resources")),
          Protocol.optionalText(res, "notes"));
    }

    @Override
    public RollbackResult rollback(RollbackRequest request) {
      return rollback(request, null);
    }

    @Override
    public RollbackResult rollback(RollbackRequest request, CancelToken cancelToken) {
      Objects.requireNonNull(request, "request");
      JsonObject req = Protocol.objectNode();
      req.set("connection", WireCodecs.encodeClusterConnection(connection));
      req.set("release", WireCodecs.encodeReleaseRef(request.release()));
      req.put("targetRevision", request.targetRevision());
      req.put("serverSideApply", request.serverSideApply().name());
      request.fieldManager().ifPresent(fm -> req.put("fieldManager", fm));
      putFlagIfTrue(req, "forceConflicts", request.forceConflicts());
      putFlagIfTrue(req, "forceReplace", request.forceReplace());
      putFlagIfTrue(req, "cleanupOnFail", request.cleanupOnFail());
      putFlagIfTrue(req, "disableHooks", request.disableHooks());
      if (request.maxHistory() > 0) {
        req.put("maxHistory", request.maxHistory());
      }
      req.put("waitStrategy", request.waitStrategy().name());
      putFlagIfTrue(req, "waitForJobs", request.waitForJobs());
      request.description().ifPresent(d -> req.put("description", d));
      req.put("dryRunStrategy", request.dryRunStrategy().name());
      request.guardrails().ifPresent(g -> req.set("guardrails", WireCodecs.encodeGuardrails(g)));

      JsonNode res = Protocol.call(transport, "rollback", req, cancelToken);
      return new RollbackResult(
          WireCodecs.decodeClusterVersion(res.get("cluster")),
          Protocol.requiredInt(res, "targetRevision"),
          WireCodecs.decodeReleaseSummary(res.get("previousRelease")),
          WireCodecs.decodeReleaseSummary(res.get("release")),
          Protocol.requiredText(res, "manifestSha256"),
          WireCodecs.decodeAppliedResources(res.get("resources")));
    }

    @Override
    public UninstallResult uninstall(UninstallRequest request) {
      return uninstall(request, null);
    }

    @Override
    public UninstallResult uninstall(UninstallRequest request, CancelToken cancelToken) {
      Objects.requireNonNull(request, "request");
      JsonObject req = Protocol.objectNode();
      req.set("connection", WireCodecs.encodeClusterConnection(connection));
      req.set("release", WireCodecs.encodeReleaseRef(request.release()));
      putFlagIfTrue(req, "keepHistory", request.keepHistory());
      putFlagIfTrue(req, "ignoreNotFound", request.ignoreNotFound());
      putFlagIfTrue(req, "disableHooks", request.disableHooks());
      req.put("deletionPropagation", request.deletionPropagation().name());
      req.put("waitStrategy", request.waitStrategy().name());
      request.description().ifPresent(d -> req.put("description", d));
      putFlagIfTrue(req, "dryRun", request.dryRun());
      request.guardrails().ifPresent(g -> req.set("guardrails", WireCodecs.encodeGuardrails(g)));

      JsonNode res = Protocol.call(transport, "uninstall", req, cancelToken);
      Optional<ReleaseSummary> rel =
          res.hasNonNull("release")
              ? Optional.of(WireCodecs.decodeReleaseSummary(res.get("release")))
              : Optional.empty();
      return new UninstallResult(
          WireCodecs.decodeClusterVersion(res.get("cluster")),
          rel,
          Protocol.optionalBoolean(res, "keepHistory"),
          Protocol.optionalText(res, "info"));
    }

    @Override
    public ReleaseTestResult test(ReleaseTestRequest request) {
      return test(request, null);
    }

    @Override
    public ReleaseTestResult test(ReleaseTestRequest request, CancelToken cancelToken) {
      Objects.requireNonNull(request, "request");
      JsonObject req = Protocol.objectNode();
      req.set("connection", WireCodecs.encodeClusterConnection(connection));
      req.set("release", WireCodecs.encodeReleaseRef(request.release()));
      if (!request.filters().isEmpty()) {
        JsonObject fNode = Protocol.objectNode();
        for (Map.Entry<String, List<String>> e : request.filters().entrySet()) {
          Protocol.putStringArray(fNode, e.getKey(), e.getValue());
        }
        req.set("filters", fNode);
      }
      putFlagIfTrue(req, "captureLogs", request.captureLogs());
      request.guardrails().ifPresent(g -> req.set("guardrails", WireCodecs.encodeGuardrails(g)));

      JsonNode res = Protocol.call(transport, "testRelease", req, cancelToken);
      List<ReleaseTestHookResult> hooks = new ArrayList<>();
      JsonNode arr = res.get("hooks");
      if (arr != null && arr.isArray()) {
        for (JsonNode item : arr) {
          hooks.add(
              new ReleaseTestHookResult(
                  Protocol.requiredText(item, "name"),
                  Protocol.requiredText(item, "kind"),
                  Protocol.requiredText(item, "phase"),
                  item.path("weight").asInt(0)));
        }
      }
      return new ReleaseTestResult(
          WireCodecs.decodeClusterVersion(res.get("cluster")),
          WireCodecs.decodeReleaseSummary(res.get("release")),
          ReleaseTestOutcome.fromWire(Protocol.requiredText(res, "outcome")),
          hooks,
          Protocol.optionalText(res, "logs"));
    }

    @Override
    public PreviewResult previewInstall(InstallPreviewRequest request) {
      return previewInstall(request, null);
    }

    @Override
    public PreviewResult previewInstall(InstallPreviewRequest request, CancelToken cancelToken) {
      Objects.requireNonNull(request, "request");
      JsonObject req = Protocol.objectNode();
      req.put("mode", request.mode().name());
      if (request.mode() != PreviewMode.OFFLINE_RENDER) {
        req.set("connection", WireCodecs.encodeClusterConnection(connection));
      }
      req.set("release", WireCodecs.encodeReleaseRef(request.release()));
      req.set("chart", WireCodecs.encodeChartSource(request.chart()));
      JsonObject vals = WireCodecs.encodeValues(request.values());
      if (vals != null) {
        req.set("values", vals);
      }
      putFlagIfTrue(req, "disableHooks", request.disableHooks());
      putFlagIfTrue(req, "skipCrds", request.skipCrds());
      putFlagIfTrue(req, "skipSchemaValidation", request.skipSchemaValidation());
      putFlagIfTrue(req, "subNotes", request.subNotes());
      putFlagIfTrue(req, "enableDns", request.enableDns());
      putFlagIfTrue(req, "disableOpenApiValidation", request.disableOpenApiValidation());
      putFlagIfTrue(req, "hideSecret", request.hideSecret());
      request
          .postRenderer()
          .ifPresent(pr -> req.set("postRenderer", WireCodecs.encodePostRenderer(pr)));
      request.guardrails().ifPresent(g -> req.set("guardrails", WireCodecs.encodeGuardrails(g)));
      return WireCodecs.decodePreviewResult(
          Protocol.call(transport, "previewInstall", req, cancelToken));
    }

    @Override
    public PreviewResult previewUpgrade(UpgradePreviewRequest request) {
      return previewUpgrade(request, null);
    }

    @Override
    public PreviewResult previewUpgrade(UpgradePreviewRequest request, CancelToken cancelToken) {
      Objects.requireNonNull(request, "request");
      JsonObject req = Protocol.objectNode();
      req.set("connection", WireCodecs.encodeClusterConnection(connection));
      req.set("release", WireCodecs.encodeReleaseRef(request.release()));
      req.set("chart", WireCodecs.encodeChartSource(request.chart()));
      JsonObject vals = WireCodecs.encodeValues(request.values());
      if (vals != null) {
        req.set("values", vals);
      }
      req.put("valuesPolicy", request.valuesPolicy().name());
      putFlagIfTrue(req, "disableHooks", request.disableHooks());
      putFlagIfTrue(req, "skipCrds", request.skipCrds());
      putFlagIfTrue(req, "skipSchemaValidation", request.skipSchemaValidation());
      putFlagIfTrue(req, "subNotes", request.subNotes());
      putFlagIfTrue(req, "enableDns", request.enableDns());
      putFlagIfTrue(req, "disableOpenApiValidation", request.disableOpenApiValidation());
      putFlagIfTrue(req, "hideSecret", request.hideSecret());
      request
          .postRenderer()
          .ifPresent(pr -> req.set("postRenderer", WireCodecs.encodePostRenderer(pr)));
      request.guardrails().ifPresent(g -> req.set("guardrails", WireCodecs.encodeGuardrails(g)));
      return WireCodecs.decodePreviewResult(
          Protocol.call(transport, "previewUpgrade", req, cancelToken));
    }

    @Override
    public PreviewResult previewRollback(RollbackPreviewRequest request) {
      return previewRollback(request, null);
    }

    @Override
    public PreviewResult previewRollback(RollbackPreviewRequest request, CancelToken cancelToken) {
      Objects.requireNonNull(request, "request");
      JsonObject req = Protocol.objectNode();
      req.set("connection", WireCodecs.encodeClusterConnection(connection));
      req.set("release", WireCodecs.encodeReleaseRef(request.release()));
      req.put("targetRevision", request.targetRevision());
      request.guardrails().ifPresent(g -> req.set("guardrails", WireCodecs.encodeGuardrails(g)));
      return WireCodecs.decodePreviewResult(
          Protocol.call(transport, "previewRollback", req, cancelToken));
    }

    @Override
    public PreviewResult previewUninstall(UninstallPreviewRequest request) {
      return previewUninstall(request, null);
    }

    @Override
    public PreviewResult previewUninstall(
        UninstallPreviewRequest request, CancelToken cancelToken) {
      Objects.requireNonNull(request, "request");
      JsonObject req = Protocol.objectNode();
      req.set("connection", WireCodecs.encodeClusterConnection(connection));
      req.set("release", WireCodecs.encodeReleaseRef(request.release()));
      request.guardrails().ifPresent(g -> req.set("guardrails", WireCodecs.encodeGuardrails(g)));
      return WireCodecs.decodePreviewResult(
          Protocol.call(transport, "previewUninstall", req, cancelToken));
    }

    @Override
    public PreviewResult previewServerSideUpgrade(ServerSideUpgradePreviewRequest request) {
      return previewServerSideUpgrade(request, null);
    }

    @Override
    public PreviewResult previewServerSideUpgrade(
        ServerSideUpgradePreviewRequest request, CancelToken cancelToken) {
      Objects.requireNonNull(request, "request");
      JsonObject req = encodeSsaPreview(request);
      return WireCodecs.decodePreviewResult(
          Protocol.call(transport, "previewServerSideUpgrade", req, cancelToken));
    }

    @Override
    public ServerSideUpgradeResult upgradeServerSide(ServerSideUpgradeRequest request) {
      return upgradeServerSide(request, null);
    }

    @Override
    public ServerSideUpgradeResult upgradeServerSide(
        ServerSideUpgradeRequest request, CancelToken cancelToken) {
      Objects.requireNonNull(request, "request");
      JsonObject req = Protocol.objectNode();
      req.set("preview", encodeSsaPreview(request.preview()));
      req.put("expectedPlanSha256", request.expectedPlanSha256());
      req.put("waitStrategy", request.waitStrategy().name());
      putFlagIfTrue(req, "waitForJobs", request.waitForJobs());
      putFlagIfTrue(req, "rollbackOnFailure", request.rollbackOnFailure());
      putFlagIfTrue(req, "cleanupOnFail", request.cleanupOnFail());
      if (request.maxHistory() > 0) {
        req.put("maxHistory", request.maxHistory());
      }
      request.description().ifPresent(d -> req.put("description", d));
      Protocol.putStringMap(req, "labels", request.labels());
      JsonNode res = Protocol.call(transport, "upgradeServerSide", req, cancelToken);
      return new ServerSideUpgradeResult(
          WireCodecs.decodeClusterVersion(res.get("cluster")),
          WireCodecs.decodeReleaseSummary(res.get("previousRelease")),
          WireCodecs.decodeReleaseSummary(res.get("release")),
          Protocol.requiredText(res, "planSha256"),
          Protocol.requiredText(res, "manifestSha256"),
          Protocol.optionalText(res, "chartSha256"),
          Protocol.requiredText(res, "fieldManager"),
          WireCodecs.decodeAppliedResources(res.get("resources")),
          Protocol.optionalText(res, "notes"));
    }

    private JsonObject encodeGetReleaseRequest(GetReleaseRequest request) {
      Objects.requireNonNull(request, "request");
      JsonObject req = Protocol.objectNode();
      req.set("connection", WireCodecs.encodeClusterConnection(connection));
      req.set("release", WireCodecs.encodeReleaseRef(request.release()));
      if (request.revision() > 0) {
        req.put("revision", request.revision());
      }
      return req;
    }

    private JsonObject encodeSsaPreview(ServerSideUpgradePreviewRequest request) {
      JsonObject req = Protocol.objectNode();
      req.set("connection", WireCodecs.encodeClusterConnection(connection));
      req.set("release", WireCodecs.encodeReleaseRef(request.release()));
      req.set("chart", WireCodecs.encodeChartSource(request.chart()));
      JsonObject vals = WireCodecs.encodeValues(request.values());
      if (vals != null) {
        req.set("values", vals);
      }
      req.put("valuesPolicy", request.valuesPolicy().name());
      request.fieldManager().ifPresent(fm -> req.put("fieldManager", fm));
      putFlagIfTrue(req, "forceConflicts", request.forceConflicts());
      putFlagIfTrue(req, "disableHooks", request.disableHooks());
      putFlagIfTrue(req, "skipCrds", request.skipCrds());
      putFlagIfTrue(req, "skipSchemaValidation", request.skipSchemaValidation());
      putFlagIfTrue(req, "subNotes", request.subNotes());
      putFlagIfTrue(req, "enableDns", request.enableDns());
      putFlagIfTrue(req, "disableOpenApiValidation", request.disableOpenApiValidation());
      request
          .postRenderer()
          .ifPresent(pr -> req.set("postRenderer", WireCodecs.encodePostRenderer(pr)));
      request.guardrails().ifPresent(g -> req.set("guardrails", WireCodecs.encodeGuardrails(g)));
      return req;
    }

    private static ReleasePage decodeReleasePage(JsonNode res) {
      List<ReleaseSummary> releases = new ArrayList<>();
      JsonNode arr = res.get("releases");
      if (arr != null && arr.isArray()) {
        for (JsonNode item : arr) {
          releases.add(WireCodecs.decodeReleaseSummary(item));
        }
      }
      return new ReleasePage(
          WireCodecs.decodeClusterVersion(res.get("cluster")),
          releases,
          res.path("total").asInt(releases.size()));
    }

    private static DeploymentReadiness decodeDeploymentReadiness(JsonNode node) {
      List<DeploymentCondition> conditions = new ArrayList<>();
      JsonNode condArr = node.get("conditions");
      if (condArr != null && condArr.isArray()) {
        for (JsonNode c : condArr) {
          conditions.add(
              new DeploymentCondition(
                  Protocol.requiredText(c, "type"),
                  Protocol.requiredText(c, "status"),
                  Protocol.optionalText(c, "reason")));
        }
      }
      return new DeploymentReadiness(
          Protocol.requiredText(node, "uid"),
          Protocol.requiredText(node, "resourceVersion"),
          node.path("generation").asLong(0L),
          node.path("observedGeneration").asLong(0L),
          node.path("desiredReplicas").asInt(0),
          node.path("replicas").asInt(0),
          node.path("updatedReplicas").asInt(0),
          node.path("readyReplicas").asInt(0),
          node.path("availableReplicas").asInt(0),
          node.path("unavailableReplicas").asInt(0),
          Protocol.requiredText(node, "assessment"),
          conditions);
    }

    private static void putFlagIfTrue(JsonObject node, String field, boolean value) {
      if (value) {
        node.put(field, true);
      }
    }
  }

  private static final class DefaultRepositoryClient implements RepositoryClient {
    private final NativeTransport transport;
    private final RepositoryConnection connection;
    private final ProvenanceClient provenanceClient;

    private DefaultRepositoryClient(
        NativeTransport transport,
        RepositoryConnection connection,
        ProvenanceClient provenanceClient) {
      this.transport = transport;
      this.connection = connection;
      this.provenanceClient = provenanceClient;
    }

    @Override
    public SearchRepositoryChartsResult search(SearchRepositoryChartsRequest request) {
      return search(request, null);
    }

    @Override
    public SearchRepositoryChartsResult search(
        SearchRepositoryChartsRequest request, CancelToken cancelToken) {
      Objects.requireNonNull(request, "request");
      JsonObject req = Protocol.objectNode();
      req.set("connection", WireCodecs.encodeRepositoryConnection(connection));
      if (!request.query().isEmpty()) {
        req.put("query", request.query());
      }
      req.put("versionMode", request.versionMode().name());
      if (request.includeDevel()) {
        req.put("includeDevel", true);
      }
      request.expectedIndexSha256().ifPresent(s -> req.put("expectedIndexSha256", s));
      if (request.strictIndex()) {
        req.put("strictIndex", true);
      }
      if (request.limit() > 0) {
        req.put("limit", request.limit());
      }
      if (request.offset() > 0) {
        req.put("offset", request.offset());
      }
      JsonNode res = Protocol.call(transport, "searchRepositoryCharts", req, cancelToken);
      List<RepositoryChartEntry> entries = new ArrayList<>();
      JsonNode arr = res.get("entries");
      if (arr != null && arr.isArray()) {
        for (JsonNode item : arr) {
          entries.add(WireCodecs.decodeRepoEntry(item));
        }
      }
      return new SearchRepositoryChartsResult(
          Protocol.requiredText(res, "indexSha256"),
          res.path("total").asInt(entries.size()),
          entries);
    }

    @Override
    public ResolveRepositoryChartResult resolve(ResolveRepositoryChartRequest request) {
      return resolve(request, null);
    }

    @Override
    public ResolveRepositoryChartResult resolve(
        ResolveRepositoryChartRequest request, CancelToken cancelToken) {
      Objects.requireNonNull(request, "request");
      JsonObject req = Protocol.objectNode();
      req.set("connection", WireCodecs.encodeRepositoryConnection(connection));
      req.put("chartName", request.chartName());
      request.version().ifPresent(v -> req.put("version", v));
      if (request.includeDevel()) {
        req.put("includeDevel", true);
      }
      request.expectedIndexSha256().ifPresent(s -> req.put("expectedIndexSha256", s));
      if (request.strictIndex()) {
        req.put("strictIndex", true);
      }
      JsonNode res = Protocol.call(transport, "resolveRepositoryChart", req, cancelToken);
      return new ResolveRepositoryChartResult(
          Protocol.requiredText(res, "indexSha256"), WireCodecs.decodeRepoEntry(res.get("entry")));
    }

    @Override
    public PullRepositoryChartResult pull(PullRepositoryChartRequest request) {
      return pull(request, null);
    }

    @Override
    public PullRepositoryChartResult pull(
        PullRepositoryChartRequest request, CancelToken cancelToken) {
      Objects.requireNonNull(request, "request");
      JsonObject req = Protocol.objectNode();
      req.set("connection", WireCodecs.encodeRepositoryConnection(connection));
      req.put("chartName", request.chartName());
      request.version().ifPresent(v -> req.put("version", v));
      if (request.includeDevel()) {
        req.put("includeDevel", true);
      }
      request.expectedIndexSha256().ifPresent(s -> req.put("expectedIndexSha256", s));
      request.expectedChartSha256().ifPresent(s -> req.put("expectedChartSha256", s));
      req.put("integrityPolicy", request.integrityPolicy().name());
      if (request.strictIndex()) {
        req.put("strictIndex", true);
      }
      if (request.fetchProvenance()) {
        req.put("fetchProvenance", true);
      }
      JsonNode res = Protocol.call(transport, "pullRepositoryChart", req, cancelToken);
      return new PullRepositoryChartResult(
          Protocol.requiredText(res, "indexSha256"),
          Protocol.requiredText(res, "chartName"),
          Protocol.requiredText(res, "version"),
          WireCodecs.decodePackageResult(res.get("archive")),
          Protocol.optionalBase64(res, "provenanceBase64"),
          Protocol.optionalText(res, "provenanceSha256").orElse(null));
    }

    @Override
    public VerifiedRepositoryChartResult pullAndVerify(
        PullAndVerifyRepositoryChartRequest request) {
      return pullAndVerify(request, null);
    }

    @Override
    public VerifiedRepositoryChartResult pullAndVerify(
        PullAndVerifyRepositoryChartRequest request, CancelToken cancelToken) {
      Objects.requireNonNull(request, "request");
      PullRepositoryChartRequest base = request.pullRequest();
      PullRepositoryChartRequest effective = base;
      if (request.explicitProvenanceBytes().isEmpty() && !base.fetchProvenance()) {
        PullRepositoryChartRequest.Builder b =
            PullRepositoryChartRequest.builder(base.chartName())
                .includeDevel(base.includeDevel())
                .integrityPolicy(base.integrityPolicy())
                .strictIndex(base.strictIndex())
                .fetchProvenance(true);
        base.version().ifPresent(b::version);
        base.expectedIndexSha256().ifPresent(b::expectedIndexSha256);
        base.expectedChartSha256().ifPresent(b::expectedChartSha256);
        effective = b.build();
      }
      PullRepositoryChartResult pulled = pull(effective, cancelToken);
      byte[] provBytes =
          request
              .explicitProvenanceBytes()
              .or(pulled::provenance)
              .orElseThrow(() ->
                  new HelmException(
                      HelmErrorCode.PROVENANCE_VERIFICATION_FAILED,
                      "Provenance bytes (.prov) were not available for verification."));
      VerifyProvenanceRequest.Builder vb =
          VerifyProvenanceRequest.builder(pulled.toChartSource(), pulled.chartArchive().fileName())
              .provenanceBytes(provBytes);
      request.publicKeyBytes().ifPresent(vb::publicKeyBytes);
      request.publicKeyPath().ifPresent(vb::publicKeyPath);
      request.expectedSignerFingerprint().ifPresent(vb::expectedSignerFingerprint);
      request.verificationTime().ifPresent(vb::verificationTime);
      VerifyProvenanceResult verified = provenanceClient.verify(vb.build(), cancelToken);
      return new VerifiedRepositoryChartResult(pulled, verified);
    }
  }

  private static final class DefaultOciClient implements OciClient {
    private final NativeTransport transport;
    private final OciRegistryConnection connection;
    private final ProvenanceClient provenanceClient;

    private DefaultOciClient(
        NativeTransport transport,
        OciRegistryConnection connection,
        ProvenanceClient provenanceClient) {
      this.transport = transport;
      this.connection = connection;
      this.provenanceClient = provenanceClient;
    }

    @Override
    public OciTagListResult listTags(int limit) {
      return listTags(limit, null);
    }

    @Override
    public OciTagListResult listTags(int limit, CancelToken cancelToken) {
      JsonObject req = Protocol.objectNode();
      req.set("connection", WireCodecs.encodeOciConnection(connection));
      if (limit > 0) {
        req.put("limit", limit);
      }
      JsonNode res = Protocol.call(transport, "listOciTags", req, cancelToken);
      return new OciTagListResult(Protocol.stringList(res.get("tags")));
    }

    @Override
    public OciChartDescriptor resolve(OciChartRequest request) {
      return resolve(request, null);
    }

    @Override
    public OciChartDescriptor resolve(OciChartRequest request, CancelToken cancelToken) {
      JsonNode res =
          Protocol.call(transport, "resolveOciChart", encodeOciRequest(request), cancelToken);
      return WireCodecs.decodeOciDescriptor(res);
    }

    @Override
    public PullOciChartResult pull(OciChartRequest request) {
      return pull(request, null);
    }

    @Override
    public PullOciChartResult pull(OciChartRequest request, CancelToken cancelToken) {
      JsonNode res =
          Protocol.call(transport, "pullOciChart", encodeOciRequest(request), cancelToken);
      return new PullOciChartResult(
          WireCodecs.decodeOciDescriptor(res.get("descriptor")),
          WireCodecs.decodePackageResult(res.get("archive")),
          Protocol.optionalBase64(res, "provenanceBase64"),
          Protocol.optionalText(res, "provenanceSha256").orElse(null));
    }

    @Override
    public PushOciChartResult push(PushOciChartRequest request) {
      return push(request, null);
    }

    @Override
    public PushOciChartResult push(PushOciChartRequest request, CancelToken cancelToken) {
      Objects.requireNonNull(request, "request");
      JsonObject req = Protocol.objectNode();
      req.set("connection", WireCodecs.encodeOciConnection(connection));
      req.set("chart", WireCodecs.encodeChartSource(request.chart()));
      request.tag().ifPresent(t -> req.put("tag", t));
      if (request.allowTagOverwrite()) {
        req.put("allowTagOverwrite", true);
      }
      request
          .provenance()
          .ifPresent(p -> req.put("provenanceBase64", Base64.getEncoder().encodeToString(p)));
      Protocol.putStringMap(req, "annotations", request.annotations());
      request.creationTime().ifPresent(t -> req.put("creationTime", t.toString()));
      JsonNode res = Protocol.call(transport, "pushOciChart", req, cancelToken);
      return new PushOciChartResult(
          Protocol.requiredText(res, "outcome"),
          Protocol.requiredText(res, "tag"),
          Protocol.requiredText(res, "manifestDigest"),
          Protocol.requiredText(res, "chartSha256"),
          Protocol.optionalBoolean(res, "provenancePushed"),
          Protocol.optionalText(res, "provenanceSha256"));
    }

    @Override
    public VerifiedOciChartResult pullAndVerify(PullAndVerifyOciChartRequest request) {
      return pullAndVerify(request, null);
    }

    @Override
    public VerifiedOciChartResult pullAndVerify(
        PullAndVerifyOciChartRequest request, CancelToken cancelToken) {
      Objects.requireNonNull(request, "request");
      PullOciChartResult pulled = pull(request.chartRequest(), cancelToken);
      byte[] provBytes =
          request
              .explicitProvenanceBytes()
              .or(pulled::provenance)
              .orElseThrow(() ->
                  new HelmException(
                      HelmErrorCode.PROVENANCE_VERIFICATION_FAILED,
                      "OCI chart has no attached provenance layer and no explicit provenance bytes were supplied."));
      VerifyProvenanceRequest.Builder vb =
          VerifyProvenanceRequest.builder(pulled.toChartSource(), pulled.chartArchive().fileName())
              .provenanceBytes(provBytes);
      request.publicKeyBytes().ifPresent(vb::publicKeyBytes);
      request.publicKeyPath().ifPresent(vb::publicKeyPath);
      request.expectedSignerFingerprint().ifPresent(vb::expectedSignerFingerprint);
      request.verificationTime().ifPresent(vb::verificationTime);
      VerifyProvenanceResult verified = provenanceClient.verify(vb.build(), cancelToken);
      return new VerifiedOciChartResult(pulled, verified);
    }

    @Override
    public PullOciArtifactResult pullArtifact(PullOciArtifactRequest request) {
      return pullArtifact(request, null);
    }

    @Override
    public PullOciArtifactResult pullArtifact(
        PullOciArtifactRequest request, CancelToken cancelToken) {
      Objects.requireNonNull(request, "request");
      JsonObject req = Protocol.objectNode();
      req.set("connection", WireCodecs.encodeOciConnection(connection));
      req.put("reference", request.reference());
      request.expectedDigest().ifPresent(d -> req.put("expectedDigest", d));
      request.expectedPayloadSha256().ifPresent(s -> req.put("expectedPayloadSha256", s));
      JsonNode res = Protocol.call(transport, "pullOciArtifact", req, cancelToken);
      return new PullOciArtifactResult(
          Protocol.requiredText(res, "reference"),
          Protocol.requiredText(res, "manifestDigest"),
          Protocol.optionalText(res, "artifactType").orElse(null),
          Protocol.requiredText(res, "mediaType"),
          Protocol.requiredBase64(res, "payloadBase64"),
          Protocol.requiredText(res, "payloadSha256"),
          Protocol.requiredLong(res, "size"),
          Protocol.stringMap(res.get("annotations")),
          Protocol.optionalText(res, "subjectDigest").orElse(null));
    }

    @Override
    public PushOciArtifactResult pushArtifact(PushOciArtifactRequest request) {
      return pushArtifact(request, null);
    }

    @Override
    public PushOciArtifactResult pushArtifact(
        PushOciArtifactRequest request, CancelToken cancelToken) {
      Objects.requireNonNull(request, "request");
      JsonObject req = Protocol.objectNode();
      req.set("connection", WireCodecs.encodeOciConnection(connection));
      if (!request.tag().isEmpty()) {
        req.put("tag", request.tag());
      }
      request.subjectDigest().ifPresent(d -> req.put("subjectDigest", d));
      req.put("artifactType", request.artifactType());
      request.mediaType().ifPresent(m -> req.put("mediaType", m));
      req.put("payloadBase64", Base64.getEncoder().encodeToString(request.payload()));
      Protocol.putStringMap(req, "annotations", request.annotations());
      if (request.allowTagOverwrite()) {
        req.put("allowTagOverwrite", true);
      }
      JsonNode res = Protocol.call(transport, "pushOciArtifact", req, cancelToken);
      return new PushOciArtifactResult(
          Protocol.requiredText(res, "outcome"),
          Protocol.optionalText(res, "tag").orElse(""),
          Protocol.requiredText(res, "manifestDigest"),
          Protocol.requiredText(res, "artifactType"),
          Protocol.requiredText(res, "mediaType"),
          Protocol.requiredText(res, "payloadSha256"),
          Protocol.requiredLong(res, "size"),
          Protocol.optionalText(res, "subjectDigest"));
    }

    @Override
    public OciReferrerListResult listReferrers(ListOciReferrersRequest request) {
      return listReferrers(request, null);
    }

    @Override
    public OciReferrerListResult listReferrers(
        ListOciReferrersRequest request, CancelToken cancelToken) {
      Objects.requireNonNull(request, "request");
      JsonObject req = Protocol.objectNode();
      req.set("connection", WireCodecs.encodeOciConnection(connection));
      req.put("subjectDigest", request.subjectDigest());
      request.artifactType().ifPresent(a -> req.put("artifactType", a));
      if (request.limit() > 0) {
        req.put("limit", request.limit());
      }
      JsonNode res = Protocol.call(transport, "listOciReferrers", req, cancelToken);
      List<OciReferrerDescriptor> refs = new ArrayList<>();
      JsonNode arr = res.get("referrers");
      if (arr != null && arr.isArray()) {
        for (JsonNode item : arr) {
          refs.add(
              new OciReferrerDescriptor(
                  Protocol.requiredText(item, "mediaType"),
                  Protocol.requiredText(item, "digest"),
                  Protocol.requiredLong(item, "size"),
                  Protocol.optionalText(item, "artifactType"),
                  Protocol.stringMap(item.get("annotations"))));
        }
      }
      return new OciReferrerListResult(Protocol.requiredText(res, "subjectDigest"), refs);
    }

    private JsonObject encodeOciRequest(OciChartRequest request) {
      Objects.requireNonNull(request, "request");
      JsonObject req = Protocol.objectNode();
      req.set("connection", WireCodecs.encodeOciConnection(connection));
      JsonObject sel = Protocol.objectNode();
      sel.put("kind", request.selector().kind().name());
      sel.put("value", request.selector().value());
      req.set("selector", sel);
      request.expectedManifestSha256().ifPresent(s -> req.put("expectedManifestSha256", s));
      request.expectedArchiveSha256().ifPresent(s -> req.put("expectedArchiveSha256", s));
      if (request.includeDevel()) {
        req.put("includeDevel", true);
      }
      return req;
    }
  }

  private static final class DefaultDependencyClient implements DependencyClient {
    private final NativeTransport transport;

    private DefaultDependencyClient(NativeTransport transport) {
      this.transport = transport;
    }

    @Override
    public DependencyListResult list(ChartSource source) {
      return list(source, null);
    }

    @Override
    public DependencyListResult list(ChartSource source, CancelToken cancelToken) {
      Objects.requireNonNull(source, "source");
      JsonObject req = Protocol.objectNode();
      req.set("source", WireCodecs.encodeChartSource(source));
      JsonNode res = Protocol.call(transport, "listDependencies", req, cancelToken);
      List<DependencyStatus> deps = new ArrayList<>();
      JsonNode arr = res.get("dependencies");
      if (arr != null && arr.isArray()) {
        for (JsonNode item : arr) {
          deps.add(
              new DependencyStatus(
                  Protocol.requiredText(item, "name"),
                  Protocol.requiredText(item, "version"),
                  Protocol.optionalText(item, "repository"),
                  Protocol.optionalText(item, "alias"),
                  Protocol.optionalText(item, "condition"),
                  Protocol.optionalBoolean(item, "vendored"),
                  Protocol.requiredText(item, "status")));
        }
      }
      return new DependencyListResult(
          Protocol.requiredText(res, "chartName"),
          Protocol.requiredText(res, "chartVersion"),
          Protocol.optionalBoolean(res, "hasLock"),
          deps);
    }

    @Override
    public DependencyResult buildLocked(DependencyRequest request) {
      return buildLocked(request, null);
    }

    @Override
    public DependencyResult buildLocked(DependencyRequest request, CancelToken cancelToken) {
      return execute("buildLockedDependencies", request, cancelToken);
    }

    @Override
    public DependencyResult update(DependencyRequest request) {
      return update(request, null);
    }

    @Override
    public DependencyResult update(DependencyRequest request, CancelToken cancelToken) {
      return execute("updateDependencies", request, cancelToken);
    }

    private DependencyResult execute(
        String op, DependencyRequest request, CancelToken cancelToken) {
      Objects.requireNonNull(request, "request");
      JsonObject req = Protocol.objectNode();
      req.set("source", WireCodecs.encodeChartSource(request.source()));
      if (!request.artifacts().isEmpty()) {
        JsonArray arr = Protocol.arrayNode();
        for (DependencyArtifact artifact : request.artifacts()) {
          JsonObject entry = Protocol.objectNode();
          entry.set("chart", WireCodecs.encodeChartSource(artifact.chart()));
          artifact.repository().ifPresent(r -> entry.put("repository", r));
          arr.add(entry);
        }
        req.set("artifacts", arr);
      }
      if (!request.repositories().isEmpty()) {
        JsonArray arr = Protocol.arrayNode();
        for (DependencyRepositorySource src : request.repositories()) {
          JsonObject entry = Protocol.objectNode();
          entry.put("declaredUrl", src.declaredUrl());
          entry.set("connection", WireCodecs.encodeRepositoryConnection(src.connection()));
          arr.add(entry);
        }
        req.set("repositories", arr);
      }
      if (!request.ociRegistries().isEmpty()) {
        JsonArray arr = Protocol.arrayNode();
        for (DependencyOciSource src : request.ociRegistries()) {
          JsonObject entry = Protocol.objectNode();
          entry.put("declaredUrl", src.declaredUrl());
          entry.set("connection", WireCodecs.encodeOciConnection(src.connection()));
          arr.add(entry);
        }
        req.set("ociRegistries", arr);
      }
      request.expectedLockSha256().ifPresent(s -> req.put("expectedLockSha256", s));
      request.sourceDateEpochSeconds().ifPresent(e -> req.put("sourceDateEpochSeconds", e));
      if (request.strictPins()) {
        req.put("strictPins", true);
      }
      request.timeout().ifPresent(d -> req.put("timeoutMillis", Math.toIntExact(d.toMillis())));

      JsonNode res = Protocol.call(transport, op, req, cancelToken);
      List<DependencyEvidence> sources = new ArrayList<>();
      JsonNode arr = res.get("sources");
      if (arr != null && arr.isArray()) {
        for (JsonNode item : arr) {
          sources.add(
              new DependencyEvidence(
                  Protocol.requiredText(item, "name"),
                  Protocol.requiredText(item, "version"),
                  Protocol.optionalText(item, "repository"),
                  Protocol.requiredText(item, "sha256")));
        }
      }
      return new DependencyResult(
          WireCodecs.decodePackageResult(res.get("archive")),
          Protocol.optionalText(res, "lockYaml"),
          Protocol.optionalText(res, "lockSha256"),
          sources);
    }
  }

  private static final class DefaultProvenanceClient implements ProvenanceClient {
    private final NativeTransport transport;
    private final ChartClient chartClient;

    private DefaultProvenanceClient(NativeTransport transport, ChartClient chartClient) {
      this.transport = transport;
      this.chartClient = chartClient;
    }

    @Override
    public VerifyProvenanceResult verify(VerifyProvenanceRequest request) {
      return verify(request, null);
    }

    @Override
    public VerifyProvenanceResult verify(VerifyProvenanceRequest request, CancelToken cancelToken) {
      Objects.requireNonNull(request, "request");
      JsonObject req = Protocol.objectNode();
      req.set("chart", WireCodecs.encodeChartSource(request.chart()));
      req.put("expectedFileName", request.expectedFileName());
      request
          .provenanceBytes()
          .ifPresent(b -> req.put("provenanceBase64", Base64.getEncoder().encodeToString(b)));
      request
          .provenancePath()
          .ifPresent(p ->
              req.put("provenancePath", HostPath.requireAbsoluteHostPath(p, "provenancePath")));
      request
          .publicKeyBytes()
          .ifPresent(b -> req.put("publicKeyBase64", Base64.getEncoder().encodeToString(b)));
      request
          .publicKeyPath()
          .ifPresent(
              p -> req.put("publicKeyPath", HostPath.requireAbsoluteHostPath(p, "publicKeyPath")));
      request.expectedSignerFingerprint().ifPresent(f -> req.put("expectedSignerFingerprint", f));
      request
          .verificationTime()
          .ifPresent(t -> req.put("verificationTimeEpochSeconds", t.getEpochSecond()));

      JsonNode res = Protocol.call(transport, "verifyProvenance", req, cancelToken);
      return new VerifyProvenanceResult(
          Protocol.optionalBoolean(res, "verified"),
          Protocol.requiredText(res, "fileName"),
          Protocol.requiredText(res, "chartName"),
          Protocol.requiredText(res, "chartVersion"),
          Protocol.requiredText(res, "chartSha256"),
          Protocol.requiredText(res, "provenanceSha256"),
          Protocol.requiredText(res, "primaryFingerprint"),
          Protocol.requiredText(res, "signingFingerprint"),
          Protocol.stringList(res.get("signerIdentities")));
    }

    @Override
    public SignChartResult sign(SignChartRequest request) {
      return sign(request, null);
    }

    @Override
    public SignChartResult sign(SignChartRequest request, CancelToken cancelToken) {
      Objects.requireNonNull(request, "request");
      JsonObject req = Protocol.objectNode();
      req.set("chart", WireCodecs.encodeChartSource(request.chart()));
      req.put("expectedFileName", request.expectedFileName());
      request
          .privateKeyBytes()
          .ifPresent(b -> {
            try {
              req.put("privateKeyBase64", Base64.getEncoder().encodeToString(b));
            } finally {
              Arrays.fill(b, (byte) 0);
            }
          });
      request
          .privateKeyPath()
          .ifPresent(p ->
              req.put("privateKeyPath", HostPath.requireAbsoluteHostPath(p, "privateKeyPath")));
      request
          .passphrase()
          .ifPresent(chars -> {
            try {
              req.put("passphrase", new String(chars));
            } finally {
              Arrays.fill(chars, '\0');
            }
          });
      request
          .passphraseFile()
          .ifPresent(p ->
              req.put("passphraseFile", HostPath.requireAbsoluteHostPath(p, "passphraseFile")));
      if (request.rawPassphrase()) {
        req.put("rawPassphrase", true);
      }
      request.expectedSignerFingerprint().ifPresent(f -> req.put("expectedSignerFingerprint", f));

      JsonNode res = Protocol.call(transport, "signChart", req, cancelToken);
      return new SignChartResult(
          Protocol.requiredText(res, "fileName"),
          Protocol.requiredText(res, "chartName"),
          Protocol.requiredText(res, "chartVersion"),
          Protocol.requiredText(res, "chartSha256"),
          Protocol.requiredBase64(res, "provenanceBase64"),
          Protocol.requiredText(res, "provenanceSha256"),
          Protocol.requiredText(res, "primaryFingerprint"),
          Protocol.requiredText(res, "signingFingerprint"));
    }

    @Override
    public PackageAndSignResult packageAndSign(PackageAndSignRequest request) {
      return packageAndSign(request, null);
    }

    @Override
    public PackageAndSignResult packageAndSign(
        PackageAndSignRequest request, CancelToken cancelToken) {
      Objects.requireNonNull(request, "request");
      PackageResult pkg = chartClient.packageChart(request.packageRequest());
      SignChartRequest.Builder sb =
          SignChartRequest.builder(pkg.toChartSource(), pkg.fileName())
              .rawPassphrase(request.rawPassphrase());
      byte[] keyBytes = request.privateKeyBytes().orElse(null);
      char[] pass = request.passphrase().orElse(null);
      try {
        if (keyBytes != null) {
          sb.privateKeyBytes(keyBytes);
        }
        request.privateKeyPath().ifPresent(sb::privateKeyPath);
        if (pass != null) {
          sb.passphrase(pass);
        }
        request.passphraseFile().ifPresent(sb::passphraseFile);
        request.expectedSignerFingerprint().ifPresent(sb::expectedSignerFingerprint);
        SignChartResult sig = sign(sb.build(), cancelToken);
        return new PackageAndSignResult(pkg, sig);
      } finally {
        if (keyBytes != null) {
          Arrays.fill(keyBytes, (byte) 0);
        }
        if (pass != null) {
          Arrays.fill(pass, '\0');
        }
      }
    }
  }
}
