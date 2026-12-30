// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.internal;

import com.luhuiguo.helm.ChartFile;
import com.luhuiguo.helm.ChartSource;
import com.luhuiguo.helm.PackageResult;
import com.luhuiguo.helm.ValuesInput;
import com.luhuiguo.helm.chart.ChartDependency;
import com.luhuiguo.helm.chart.ChartMaintainer;
import com.luhuiguo.helm.chart.ChartMetadata;
import com.luhuiguo.helm.chart.ImageRewriteRule;
import com.luhuiguo.helm.chart.ManifestPatchRule;
import com.luhuiguo.helm.chart.ManifestPatchTarget;
import com.luhuiguo.helm.chart.PostRenderer;
import com.luhuiguo.helm.cluster.ClusterCompatibility;
import com.luhuiguo.helm.cluster.ClusterConnection;
import com.luhuiguo.helm.cluster.ClusterImpersonation;
import com.luhuiguo.helm.cluster.ClusterVersionInfo;
import com.luhuiguo.helm.oci.OciChartDescriptor;
import com.luhuiguo.helm.oci.OciRegistryConnection;
import com.luhuiguo.helm.release.AppliedResourceIdentity;
import com.luhuiguo.helm.release.ApplyMethod;
import com.luhuiguo.helm.release.DeploymentCondition;
import com.luhuiguo.helm.release.GuardrailPolicy;
import com.luhuiguo.helm.release.PreviewAction;
import com.luhuiguo.helm.release.PreviewMode;
import com.luhuiguo.helm.release.PreviewResource;
import com.luhuiguo.helm.release.PreviewResult;
import com.luhuiguo.helm.release.ReleaseRef;
import com.luhuiguo.helm.release.ReleaseStatus;
import com.luhuiguo.helm.release.ReleaseSummary;
import com.luhuiguo.helm.release.ResourceReadinessObservation;
import com.luhuiguo.helm.release.ResourceReadinessStatus;
import com.luhuiguo.helm.repository.RepositoryAuthentication;
import com.luhuiguo.helm.repository.RepositoryChartEntry;
import com.luhuiguo.helm.repository.RepositoryConnection;
import java.net.URI;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Shared wire encoders and decoders for core Helm domain models. */
final class WireCodecs {
  private WireCodecs() {}

  static JsonObject encodeChartSource(ChartSource source) {
    JsonObject node = Protocol.objectNode();
    node.put("type", source.kind().name());
    switch (source.kind()) {
      case DIRECTORY, ARCHIVE_PATH ->
          node.put(
              "path",
              HostPath.requireAbsoluteHostPath(source.path().orElseThrow(), "chartSource.path"));
      case ARCHIVE_BYTES ->
          node.put(
              "archiveBase64",
              Base64.getEncoder().encodeToString(source.archiveBytes().orElseThrow()));
    }
    source.sha256().ifPresent(s -> node.put("sha256", s));
    return node;
  }

  static JsonObject encodeValues(ValuesInput values) {
    if (values == null || values.isEmpty()) {
      return null;
    }
    JsonObject node = Protocol.objectNode();
    if (values.yamlDocuments().size() == 1) {
      node.put("yaml", values.yamlDocuments().get(0));
    } else if (!values.yamlDocuments().isEmpty()) {
      Protocol.putStringArray(node, "yamlList", values.yamlDocuments());
    }
    if (values.valuesJson().isPresent()) {
      node.set("values", Protocol.readTree(values.valuesJson().get()));
    }
    Protocol.putStringArray(node, "set", values.overrides());
    Protocol.putStringArray(node, "setString", values.stringOverrides());
    Protocol.putStringArray(node, "setJson", values.jsonOverrides());
    if (!values.fileOverrides().isEmpty()) {
      JsonArray files = Protocol.arrayNode();
      for (Map.Entry<String, String> entry : values.fileOverrides().entrySet()) {
        JsonObject item = Protocol.objectNode();
        item.put("key", entry.getKey());
        item.put("content", entry.getValue());
        files.add(item);
      }
      node.set("setFiles", files);
    }
    Protocol.putStringArray(node, "setLiteral", values.literalOverrides());
    return node;
  }

  static JsonObject encodeReleaseRef(ReleaseRef ref) {
    JsonObject node = Protocol.objectNode();
    node.put("namespace", ref.namespace());
    node.put("name", ref.name());
    return node;
  }

  static JsonObject encodeClusterConnection(ClusterConnection conn) {
    JsonObject node = Protocol.objectNode();
    conn.serverUrl().ifPresent(u -> node.put("serverUrl", u.toString()));
    conn.caCertificatePem().ifPresent(pem -> node.put("caCertificatePem", pem));
    if (conn.useSystemTrustStore()) {
      node.put("useSystemTrustStore", true);
    }
    if (conn.insecureSkipVerify()) {
      node.put("insecureSkipVerify", true);
    }
    node.put("authType", conn.authType().name());
    conn.bearerToken().ifPresent(t -> node.put("bearerToken", t));
    conn.clientCertificatePem().ifPresent(c -> node.put("clientCertificatePem", c));
    conn.clientKeyPem().ifPresent(k -> node.put("clientKeyPem", k));
    conn.username().ifPresent(u -> node.put("username", u));
    conn.password().ifPresent(p -> node.put("password", p));
    conn.kubeconfigYaml().ifPresent(y -> node.put("kubeconfigYaml", y));
    conn.kubeconfigPath()
        .ifPresent(
            p -> node.put("kubeconfigPath", HostPath.requireAbsoluteHostPath(p, "kubeconfigPath")));
    conn.kubeContext().ifPresent(c -> node.put("kubeContext", c));
    conn.proxyUrl().ifPresent(u -> node.put("proxyUrl", u.toString()));
    node.put("timeoutMillis", Math.toIntExact(conn.timeout().toMillis()));
    if (conn.qps() > 0) {
      node.put("qps", conn.qps());
    }
    if (conn.burst() > 0) {
      node.put("burst", conn.burst());
    }
    node.put("storageDriver", conn.storageDriver().name());
    conn.sqlConnectionString().ifPresent(s -> node.put("sqlConnectionString", s));
    conn.impersonation().ifPresent(imp -> node.set("impersonate", encodeImpersonation(imp)));
    return node;
  }

  private static JsonObject encodeImpersonation(ClusterImpersonation imp) {
    JsonObject node = Protocol.objectNode();
    node.put("userName", imp.userName());
    imp.uid().ifPresent(u -> node.put("uid", u));
    Protocol.putStringArray(node, "groups", imp.groups());
    if (!imp.extra().isEmpty()) {
      JsonObject extraNode = Protocol.objectNode();
      for (Map.Entry<String, List<String>> e : imp.extra().entrySet()) {
        Protocol.putStringArray(extraNode, e.getKey(), e.getValue());
      }
      node.set("extra", extraNode);
    }
    return node;
  }

  static JsonObject encodePostRenderer(PostRenderer pr) {
    JsonObject node = Protocol.objectNode();
    node.put("strategy", pr.strategy().name());
    Protocol.putStringMap(node, "addLabels", pr.labels());
    Protocol.putStringMap(node, "addAnnotations", pr.annotations());
    Protocol.putStringMap(node, "addPodTemplateLabels", pr.podTemplateLabels());
    Protocol.putStringMap(node, "addPodTemplateAnnotations", pr.podTemplateAnnotations());
    pr.imageRegistryPrefix().ifPresent(p -> node.put("imageRegistryPrefix", p));
    if (!pr.imageRewrites().isEmpty()) {
      JsonArray arr = Protocol.arrayNode();
      for (ImageRewriteRule rule : pr.imageRewrites()) {
        JsonObject item = Protocol.objectNode();
        item.put("fromPrefix", rule.fromPrefix());
        item.put("toPrefix", rule.toPrefix());
        arr.add(item);
      }
      node.set("imageRewrites", arr);
    }
    if (!pr.mergePatches().isEmpty()) {
      node.set("mergePatches", encodePatchRules(pr.mergePatches()));
    }
    if (!pr.jsonPatches().isEmpty()) {
      node.set("jsonPatches", encodePatchRules(pr.jsonPatches()));
    }
    return node;
  }

  private static JsonArray encodePatchRules(List<ManifestPatchRule> rules) {
    JsonArray arr = Protocol.arrayNode();
    for (ManifestPatchRule rule : rules) {
      JsonObject item = Protocol.objectNode();
      ManifestPatchTarget t = rule.target();
      JsonObject targetNode = Protocol.objectNode();
      t.apiVersion().ifPresent(v -> targetNode.put("apiVersion", v));
      t.kind().ifPresent(v -> targetNode.put("kind", v));
      t.namespace().ifPresent(v -> targetNode.put("namespace", v));
      t.name().ifPresent(v -> targetNode.put("name", v));
      if (!targetNode.isEmpty()) {
        item.set("target", targetNode);
      }
      item.put("patchJson", rule.patchJson());
      arr.add(item);
    }
    return arr;
  }

  static JsonObject encodeGuardrails(GuardrailPolicy policy) {
    JsonObject node = Protocol.objectNode();
    if (policy.requireSupportedKubeVersion()) {
      node.put("requireSupportedKubeVersion", true);
    }
    Protocol.putStringArray(node, "allowedKinds", policy.allowedKinds());
    policy.maxResources().ifPresent(v -> node.put("maxResources", v));
    if (policy.requireSameResourceSet()) {
      node.put("requireSameResourceSet", true);
    }
    if (policy.disallowExternalServiceExposure()) {
      node.put("disallowExternalServiceExposure", true);
    }
    if (policy.disallowHooks()) {
      node.put("disallowHooks", true);
    }
    policy.testHookPolicy().ifPresent(p -> node.put("testHookPolicy", p.name()));
    if (policy.disallowCrds()) {
      node.put("disallowCrds", true);
    }
    policy.expectedLatestRevision().ifPresent(r -> node.put("expectedLatestRevision", r));
    policy.expectedManifestSha256().ifPresent(s -> node.put("expectedManifestSha256", s));
    policy
        .expectedTargetManifestSha256()
        .ifPresent(s -> node.put("expectedTargetManifestSha256", s));
    if (policy.requireHelmOwnership()) {
      node.put("requireHelmOwnership", true);
    }
    Protocol.putStringArray(node, "forbiddenAnnotationKeys", policy.forbiddenAnnotationKeys());
    Protocol.putStringArray(node, "forbiddenLabelKeys", policy.forbiddenLabelKeys());
    return node;
  }

  static JsonObject encodeRepoAuth(RepositoryAuthentication auth) {
    JsonObject node = Protocol.objectNode();
    node.put("type", auth.kind().name());
    auth.username().ifPresent(u -> node.put("username", u));
    auth.password().ifPresent(p -> node.put("password", p));
    auth.token().ifPresent(t -> node.put("token", t));
    return node;
  }

  static JsonObject encodeRepositoryConnection(RepositoryConnection conn) {
    JsonObject node = Protocol.objectNode();
    node.put("baseUrl", conn.baseUrl().toString());
    node.set("auth", encodeRepoAuth(conn.authentication()));
    conn.caCertificatePem().ifPresent(pem -> node.put("caCertificatePem", pem));
    conn.clientCertificatePem().ifPresent(c -> node.put("clientCertificatePem", c));
    conn.clientKeyPem().ifPresent(k -> node.put("clientKeyPem", k));
    if (conn.insecureSkipVerify()) {
      node.put("insecureSkipVerify", true);
    }
    if (conn.allowInsecureHttp()) {
      node.put("allowInsecureHttp", true);
    }
    node.put("allowRedirects", conn.allowRedirects());
    if (!conn.allowedArtifactOrigins().isEmpty()) {
      JsonArray origins = Protocol.arrayNode();
      for (URI origin : conn.allowedArtifactOrigins()) {
        origins.add(origin.toString());
      }
      node.set("allowedArtifactOrigins", origins);
    }
    conn.proxyUrl().ifPresent(u -> node.put("proxyUrl", u.toString()));
    node.put("timeoutMillis", Math.toIntExact(conn.timeout().toMillis()));
    return node;
  }

  static JsonObject encodeOciConnection(OciRegistryConnection conn) {
    JsonObject node = Protocol.objectNode();
    node.put("registryUrl", conn.registryUrl().toString());
    node.put("repository", conn.repository());
    node.set("auth", encodeRepoAuth(conn.authentication()));
    conn.caCertificatePem().ifPresent(pem -> node.put("caCertificatePem", pem));
    conn.clientCertificatePem().ifPresent(c -> node.put("clientCertificatePem", c));
    conn.clientKeyPem().ifPresent(k -> node.put("clientKeyPem", k));
    if (conn.insecureSkipVerify()) {
      node.put("insecureSkipVerify", true);
    }
    conn.authRealm().ifPresent(r -> node.put("authRealm", r.toString()));
    if (conn.allowInsecureHttp()) {
      node.put("allowInsecureHttp", true);
    }
    node.put("allowBlobRedirects", conn.allowBlobRedirects());
    if (!conn.allowedBlobOrigins().isEmpty()) {
      JsonArray origins = Protocol.arrayNode();
      for (URI origin : conn.allowedBlobOrigins()) {
        origins.add(origin.toString());
      }
      node.set("allowedBlobOrigins", origins);
    }
    conn.proxyUrl().ifPresent(u -> node.put("proxyUrl", u.toString()));
    node.put("timeoutMillis", Math.toIntExact(conn.timeout().toMillis()));
    return node;
  }

  static ClusterVersionInfo decodeClusterVersion(JsonNode node) {
    if (node == null || !node.isObject()) {
      return new ClusterVersionInfo(
          ClusterCompatibility.UNKNOWN,
          Optional.empty(),
          Optional.empty(),
          Optional.empty(),
          Optional.empty(),
          List.of());
    }
    ClusterCompatibility compat;
    try {
      compat =
          ClusterCompatibility.valueOf(
              Protocol.optionalText(node, "compatibility").orElse("UNKNOWN"));
    } catch (IllegalArgumentException ex) {
      compat = ClusterCompatibility.UNKNOWN;
    }
    return new ClusterVersionInfo(
        compat,
        Protocol.optionalText(node, "serverVersion"),
        Protocol.optionalText(node, "major"),
        Protocol.optionalText(node, "minor"),
        Protocol.optionalText(node, "compatibilityWarning"),
        Protocol.stringList(node.get("serverWarnings")));
  }

  static PackageResult decodePackageResult(JsonNode node) {
    return new PackageResult(
        Protocol.requiredText(node, "fileName"),
        Protocol.requiredBase64(node, "archiveBase64"),
        Protocol.requiredText(node, "sha256"));
  }

  static ChartFile decodeChartFile(JsonNode node) {
    return new ChartFile(Protocol.requiredText(node, "path"), Protocol.requiredText(node, "text"));
  }

  static List<ChartFile> decodeChartFiles(JsonNode node) {
    if (node == null || !node.isArray()) {
      return List.of();
    }
    List<ChartFile> out = new ArrayList<>(node.size());
    for (JsonNode item : node) {
      out.add(decodeChartFile(item));
    }
    return List.copyOf(out);
  }

  static ReleaseSummary decodeReleaseSummary(JsonNode node) {
    return new ReleaseSummary(
        Protocol.requiredText(node, "name"),
        Protocol.requiredText(node, "namespace"),
        Protocol.requiredInt(node, "revision"),
        ReleaseStatus.fromWire(Protocol.optionalText(node, "status").orElse("UNKNOWN")),
        Protocol.requiredText(node, "chartName"),
        Protocol.requiredText(node, "chartVersion"),
        Protocol.optionalText(node, "appVersion"),
        Protocol.optionalText(node, "description"),
        ApplyMethod.fromWire(Protocol.optionalText(node, "applyMethod").orElse("CLIENT_SIDE")),
        Protocol.optionalInstant(node, "firstDeployed"),
        Protocol.optionalInstant(node, "lastDeployed"),
        Protocol.optionalInstant(node, "deleted"),
        Protocol.stringMap(node.get("labels")));
  }

  static List<AppliedResourceIdentity> decodeAppliedResources(JsonNode node) {
    if (node == null || !node.isArray()) {
      return List.of();
    }
    List<AppliedResourceIdentity> out = new ArrayList<>(node.size());
    for (JsonNode item : node) {
      out.add(
          new AppliedResourceIdentity(
              Protocol.requiredText(item, "apiVersion"),
              Protocol.requiredText(item, "kind"),
              Protocol.requiredText(item, "namespace"),
              Protocol.requiredText(item, "name"),
              Protocol.optionalText(item, "uid")));
    }
    return List.copyOf(out);
  }

  static PreviewResult decodePreviewResult(JsonNode node) {
    PreviewMode mode = PreviewMode.valueOf(Protocol.requiredText(node, "mode"));
    Optional<ClusterVersionInfo> cluster =
        node.hasNonNull("cluster")
            ? Optional.of(decodeClusterVersion(node.get("cluster")))
            : Optional.empty();
    List<PreviewResource> resources = new ArrayList<>();
    JsonNode arr = node.get("resources");
    if (arr != null && arr.isArray()) {
      for (JsonNode item : arr) {
        resources.add(
            new PreviewResource(
                Protocol.requiredText(item, "apiVersion"),
                Protocol.requiredText(item, "kind"),
                Protocol.requiredText(item, "namespace"),
                Protocol.requiredText(item, "name"),
                PreviewAction.fromWire(Protocol.optionalText(item, "action").orElse("NO_CHANGE")),
                Protocol.optionalText(item, "uid"),
                Protocol.optionalPositiveLong(item, "generation"),
                item.path("changeCount").asInt(0)));
      }
    }
    return new PreviewResult(
        mode,
        Protocol.requiredText(node, "namespace"),
        Protocol.requiredText(node, "releaseName"),
        Protocol.optionalPositiveInt(node, "previousRevision"),
        Protocol.optionalPositiveInt(node, "plannedRevision"),
        Protocol.optionalText(node, "previousManifestSha256"),
        Protocol.requiredText(node, "manifestSha256"),
        Protocol.optionalText(node, "chartSha256"),
        Protocol.optionalText(node, "planSha256"),
        cluster,
        resources);
  }

  static RepositoryChartEntry decodeRepoEntry(JsonNode node) {
    return new RepositoryChartEntry(
        Protocol.requiredText(node, "name"),
        Protocol.requiredText(node, "version"),
        Protocol.optionalText(node, "appVersion"),
        Protocol.optionalText(node, "description"),
        Protocol.optionalText(node, "digest"),
        Protocol.optionalBoolean(node, "deprecated"),
        node.path("urlCount").asInt(0));
  }

  static List<ResourceReadinessObservation> decodeResourceReadinessList(JsonNode node) {
    if (node == null || !node.isArray()) {
      return List.of();
    }
    List<ResourceReadinessObservation> out = new ArrayList<>(node.size());
    for (JsonNode item : node) {
      List<DeploymentCondition> conds = new ArrayList<>();
      JsonNode condArr = item.get("conditions");
      if (condArr != null && condArr.isArray()) {
        for (JsonNode c : condArr) {
          conds.add(
              new DeploymentCondition(
                  Protocol.requiredText(c, "type"),
                  Protocol.requiredText(c, "status"),
                  Protocol.optionalText(c, "reason")));
        }
      }
      out.add(
          new ResourceReadinessObservation(
              Protocol.requiredText(item, "apiVersion"),
              Protocol.requiredText(item, "kind"),
              Protocol.requiredText(item, "namespace"),
              Protocol.requiredText(item, "name"),
              Protocol.requiredText(item, "state"),
              ResourceReadinessStatus.fromWire(
                  Protocol.optionalText(item, "status").orElse("UNKNOWN")),
              Protocol.optionalBoolean(item, "ready"),
              Protocol.optionalText(item, "message"),
              Protocol.optionalText(item, "uid"),
              Protocol.optionalText(item, "resourceVersion"),
              Protocol.optionalPositiveLong(item, "generation"),
              Protocol.optionalPositiveLong(item, "observedGeneration"),
              conds));
    }
    return List.copyOf(out);
  }

  static OciChartDescriptor decodeOciDescriptor(JsonNode node) {
    return new OciChartDescriptor(
        Protocol.requiredText(node, "reference"),
        Protocol.requiredText(node, "manifestDigest"),
        Protocol.requiredText(node, "configDigest"),
        Protocol.requiredText(node, "archiveDigest"),
        Protocol.requiredText(node, "archiveSha256"),
        Protocol.requiredLong(node, "archiveSize"),
        Protocol.requiredText(node, "chartName"),
        Protocol.requiredText(node, "chartVersion"),
        Protocol.optionalText(node, "appVersion"),
        Protocol.optionalText(node, "description"),
        Protocol.optionalBoolean(node, "provenanceAvailable"),
        Protocol.optionalText(node, "provenanceDigest"),
        Protocol.stringMap(node.get("annotations")));
  }

  static ChartMetadata decodeChartMetadata(JsonNode node) {
    List<ChartMaintainer> maintainers = new ArrayList<>();
    JsonNode mArr = node.get("maintainers");
    if (mArr != null && mArr.isArray()) {
      for (JsonNode m : mArr) {
        maintainers.add(
            new ChartMaintainer(
                Protocol.optionalText(m, "name"),
                Protocol.optionalText(m, "email"),
                Protocol.optionalText(m, "url")));
      }
    }
    List<ChartDependency> deps = new ArrayList<>();
    JsonNode dArr = node.get("dependencies");
    if (dArr != null && dArr.isArray()) {
      for (JsonNode d : dArr) {
        Optional<Boolean> enabled =
            d.hasNonNull("enabled") && d.get("enabled").isBoolean()
                ? Optional.of(d.get("enabled").asBoolean())
                : Optional.empty();
        deps.add(
            new ChartDependency(
                Protocol.requiredText(d, "name"),
                Protocol.optionalText(d, "version"),
                Protocol.optionalText(d, "repository"),
                Protocol.optionalText(d, "alias"),
                Protocol.optionalText(d, "condition"),
                Protocol.stringList(d.get("tags")),
                enabled));
      }
    }
    return new ChartMetadata(
        Protocol.optionalText(node, "apiVersion").orElse(""),
        Protocol.requiredText(node, "name"),
        Protocol.requiredText(node, "version"),
        Protocol.optionalText(node, "appVersion"),
        Protocol.optionalText(node, "type"),
        Protocol.optionalText(node, "description"),
        Protocol.optionalText(node, "home"),
        Protocol.optionalText(node, "icon"),
        Protocol.optionalText(node, "kubeVersion"),
        Protocol.optionalBoolean(node, "deprecated"),
        Protocol.stringList(node.get("keywords")),
        Protocol.stringList(node.get("sources")),
        Protocol.stringMap(node.get("annotations")),
        maintainers,
        deps);
  }
}
