# Usage Guide

This guide covers end-to-end usage of **Helm SDK Java (`0.1.1`)** across local chart workflows, Kubernetes release management, compliance guardrails, classic repositories, OCI 1.1 registries & referrers, dependencies, OpenPGP provenance, and production runtime configuration.

See also: [中文使用指南](usage.zh-CN.md) · [API Reference](api-reference.md) · [Architecture](architecture.md) · [Helm Go SDK Coverage](helm-go-sdk-coverage.md)

---

## 1. Dependencies & JVM Setup

### Maven coordinates (two dependency options)

#### Option 1: Core + specific platform classifier(s) (recommended for production)

Add the zero-dependency core JAR (`~415 KB`) plus the native companion classifier(s) for your target platform(s) to keep deployment images minimal:

```xml
<dependency>
  <groupId>com.luhuiguo.helm</groupId>
  <artifactId>helm-sdk-java</artifactId>
  <version>0.1.1</version>
</dependency>
<dependency>
  <groupId>com.luhuiguo.helm</groupId>
  <artifactId>helm-sdk-java</artifactId>
  <version>0.1.1</version>
  <classifier>native-linux-amd64</classifier>
</dependency>
```

#### Option 2: Convenience aggregate POM (`helm-sdk-java-all`)

Or depend on the convenience aggregate POM to pull the core plus all six platform companions (`linux-amd64`, `linux-arm64`, `windows-amd64`, `windows-arm64`, `darwin-amd64`, `darwin-arm64`). Ideal for local development or multi-platform tools:

```xml
<dependency>
  <groupId>com.luhuiguo.helm</groupId>
  <artifactId>helm-sdk-java-all</artifactId>
  <version>0.1.1</version>
  <type>pom</type>
</dependency>
```

### Two API call styles

Every domain client (`charts()`, `releases(conn)`, `repositories(conn)`, `oci(conn)`, `dependencies()`, `provenance()`) exposes both styles side by side:

| Style | When to use | Notes |
| --- | --- | --- |
| **Concise lambda / direct `default` overloads** | Everyday inline calls | e.g. `releases.install(ref, chart, req -> req.values(values).createNamespace(true))` |
| **Explicit immutable `*Request` builders** | Reusable request specs, audit logging, `CancelToken` cancellation | e.g. `var req = InstallRequest.builder(ref, chart).values(values).build(); releases.install(req, token);` |

### Required JVM flags (Java 22+)

- **Classpath:** `--enable-native-access=ALL-UNNAMED`
- **JPMS (`--module-path`):** `--enable-native-access=com.luhuiguo.helm`

### Loading the client (reuse one shared instance)

`HelmClient` is thread-safe and backs onto a process-scoped Go shared runtime. Create and reuse a single client instance per JVM:

```java
import com.luhuiguo.helm.HelmClient;
import java.nio.file.Path;
import java.util.concurrent.Executors;

// Default bundled loading (companion JAR, Spring Boot nested JAR, or verified uber JAR)
HelmClient helm = HelmClient.load();

// Production options: custom extract dir (for Linux noexec /tmp) + platform executor (for virtual threads)
HelmClient configured =
    HelmClient.load(
        opts ->
            opts.extractDirectory(Path.of("/var/lib/myapp/helm-native"))
                .nativeCallExecutor(Executors.newFixedThreadPool(8)));
```

---

## 2. Charts, Values, Post-Rendering & Linting

### Unified `ChartSource` (directory, `.tgz` path, or in-memory bytes)

```java
import com.luhuiguo.helm.ChartSource;
import com.luhuiguo.helm.PackageResult;
import com.luhuiguo.helm.chart.ShowSection;
import java.nio.file.Path;

// Package a local chart directory once with reproducible timestamps
PackageResult pkg =
    helm.charts()
        .packageChart(
            Path.of("/abs/path/to/mychart"), req -> req.sourceDateEpochSeconds(1700000000L));

// Reuse directly in memory with SHA-256 pinning (no temp files)
ChartSource chart = pkg.toChartSource(); // same as ChartSource.fromPackage(pkg)

// Inspect Chart.yaml text and structured ChartMetadata
var show = helm.charts().show(chart, ShowSection.ALL);
show.metadata().ifPresent(meta -> {
  System.out.println(meta.name() + "@" + meta.version());
  System.out.println("Maintainers: " + meta.maintainers());
  System.out.println("Dependencies: " + meta.dependencies());
});
```

### Layered `ValuesInput`

`ValuesInput` merges layers in official Helm precedence order: YAML documents (left to right) → structured `Map<String, Object>` → `--set-json` (supporting both `key=jsonValue` and root JSON objects `{...}`) → `--set` → `--set-string` → `--set-file` → `--set-literal`.

```java
import com.luhuiguo.helm.ValuesInput;
import java.nio.file.Path;
import java.util.Map;

ValuesInput values =
    ValuesInput.builder()
        .addYaml("replicaCount: 2\n")
        .addYamlFile(Path.of("/abs/path/to/prod-values.yaml"))
        .values(Map.of("image", Map.of("tag", "2.1.0")))
        .setJson("{\"featureFlags\":{\"canary\":true},\"ports\":[80,443]}")
        .set("service.port", 8080)
        .setString("releaseCode", "0042")
        .setFile("tls.caBundle", Path.of("/abs/path/to/ca.crt"))
        .setLiteral("raw.label", "a,b=c")
        .build();
```

### Rendering (`template`), `skipTests`, glob `showOnly`, and `PostRenderer`

```java
import com.luhuiguo.helm.chart.ManifestPatchRule;
import com.luhuiguo.helm.chart.ManifestPatchTarget;
import com.luhuiguo.helm.chart.PostRenderStrategy;
import com.luhuiguo.helm.chart.PostRenderer;

PostRenderer postRenderer =
    PostRenderer.builder()
        .strategy(PostRenderStrategy.NO_HOOKS)
        .addLabel("platform.example.com/managed-by", "release-engine")
        .addPodTemplateAnnotation("prometheus.io/scrape", "true")
        .imageRegistryPrefix("registry.internal")
        .addJsonPatch(
            new ManifestPatchRule(
                ManifestPatchTarget.ofKind("Deployment"),
                "[{\"op\":\"add\",\"path\":\"/spec/revisionHistoryLimit\",\"value\":5}]"))
        .build();

var rendered =
    helm.charts()
        .template(
            chart,
            "demo",
            "prod",
            req ->
                req.values(values)
                    .kubeVersion("v1.36.0")
                    .includeCrds(true)
                    .strict(true)
                    .skipTests(true)
                    .addShowOnly("templates/workloads/*.yaml") // supports exact paths or glob patterns
                    .postRenderer(postRenderer));

String manifestYaml = rendered.manifest();
String notes = rendered.notes();
```

For cluster-aware `{{ lookup ... }}` rendering, pass `.clusterConnection(conn)` on `TemplateRequest.Builder` (read-only cluster access).

### Scaffolding, coalescing, schema validation, and linting

```java
var created = helm.charts().createChart("orders", req -> req.version("0.1.0"));
var coalesced = helm.charts().coalesceValues(chart, values);
var validated = helm.charts().validateValues(chart, values);
var lint =
    helm.charts()
        .lint(chart, "prod", req -> req.values(values).strict(true).withSubcharts(true));
```

---

## 3. Cluster Connections & Release Lifecycle

### Explicit `ClusterConnection` (zero ambient kubeconfig)

The SDK never reads `~/.kube/config` or `KUBECONFIG` automatically. Pass explicit connection credentials:

```java
import com.luhuiguo.helm.cluster.ClusterConnection;
import com.luhuiguo.helm.cluster.StorageDriver;
import java.net.URI;
import java.time.Duration;

// Option A: Explicit API server + Bearer token + custom CA + impersonation
ClusterConnection conn =
    ClusterConnection.builder(URI.create("https://k8s.example.com:6443/k8s/clusters/c-prod"))
        .caCertificatePem(caPem)
        .bearerToken(token)
        .storageDriver(StorageDriver.SECRET) // SECRET | CONFIGMAP | SQL (use .sqlStorage(dsn))
        .impersonation("deployer@example.com", imp -> imp.addGroup("release-admins"))
        .timeout(Duration.ofSeconds(60))
        .build();

// Option B: Explicit kubeconfig YAML (exec / auth-provider plugins disabled)
ClusterConnection fromKubeconfig =
    ClusterConnection.fromKubeconfig(kubeconfigYaml).kubeContext("prod").build();
ClusterConnection defaultKubeconfig = ClusterConnection.ofKubeconfig(kubeconfigYaml);
```

### Kubernetes version compatibility (warn-only by default)

Helm v4.3.3's upstream tested window is Kubernetes `1.34–1.37`. Operations against older or newer clusters still proceed by default and return non-blocking diagnostics via `ClusterVersionInfo.compatibilityWarning()`, `serverWarnings()` (from Kubernetes API `Warning` headers), and `allWarnings()`.

```java
var caps = helm.clusterCapabilities(conn);
caps.cluster().allWarnings().forEach(System.err::println);
```

### Install, read, readiness, upgrade, diff, rollback, test, uninstall

```java
import com.luhuiguo.helm.release.*;
import java.util.EnumSet;

ReleaseClient releases = helm.releases(conn);
ReleaseRef ref = ReleaseRef.of("prod", "orders");

// Install with custom SSA fieldManager and wait strategy (explicit *Request builders are also supported)
InstallResult installed =
    releases.install(
        ref,
        chart,
        req ->
            req.values(values)
                .createNamespace(true)
                .serverSideApply(true)
                .fieldManager("my-platform")
                .waitStrategy(WaitStrategy.WATCHER));
installed.notes().ifPresent(System.out::println);

// Dry-run install hiding Kubernetes Secrets
InstallResult dryRun =
    releases.install(
        ref, chart, req -> req.dryRunStrategy(DryRunStrategy.SERVER).hideSecret(true));

// Exact pending-state filtering on list
ReleasePage pendingUpgrades =
    releases.listInNamespace(
        "prod", req -> req.statuses(EnumSet.of(ReleaseStatus.PENDING_UPGRADE)));

// Full-workload kstatus readiness + lightweight metadata
ReleaseReadinessResult readiness = releases.readiness(ref);
boolean allReady = readiness.allReady();
ReleaseMetadataInfo meta = releases.getMetadata(ref);

// Upgrade (with installIfMissing=true, also safely reinstalls keepHistory UNINSTALLED releases)
UpgradeResult upgraded =
    releases.upgrade(
        ref,
        chart,
        req ->
            req.values(values)
                .installIfMissing(true)
                .fieldManager("my-platform")
                .rollbackOnFailure(true));

// Structured revision diff
DiffReleaseRevisionsResult diff =
    releases.diffRevisions(new DiffReleaseRevisionsRequest(ref, 1, 2, true));

// Run stored Helm test hooks and capture Pod logs
ReleaseTestResult testRes = releases.test(ref, req -> req.captureLogs(true));

// Rollback & Uninstall
releases.rollback(ref, 1, req -> req.fieldManager("my-platform"));
releases.uninstall(ref, req -> req.keepHistory(false));
```

---

## 4. Plan-Pinned Server-Side Apply & Optional `GuardrailPolicy`

### Two-phase generation-pinned Server-Side Apply

`previewServerSideUpgrade` runs Kubernetes SSA `?dryRun=All` and returns a `planSha256` pinned to live resource UID + `metadata.generation` (resilient to controller status/`resourceVersion` churn), chart/values/hooks digests, `fieldManager`, `forceConflicts`, `disableHooks`, and `skipCrds`:

```java
ServerSideUpgradePreviewRequest ssaSpec =
    ServerSideUpgradePreviewRequest.builder(ref, chart)
        .values(values)
        .fieldManager("my-platform")
        .disableHooks(false)
        .skipCrds(true)
        .subNotes(true)
        .build();

PreviewResult preview = releases.previewServerSideUpgrade(ssaSpec);
String approvedPlanSha = preview.planSha256().orElseThrow();

// Execute only if the live plan still matches the approved digest
ServerSideUpgradeResult applied =
    releases.upgradeServerSide(
        ssaSpec,
        approvedPlanSha,
        req ->
            req.rollbackOnFailure(true) // automatically promotes HOOK_ONLY -> WATCHER
                .cleanupOnFail(true));
```

### Composable `GuardrailPolicy`

Attach optional guardrails to any lifecycle or preview operation without restricting general SDK callers. Violations fail pre-write with `HelmErrorCode.POLICY_VIOLATION` and `MutationOutcome.NOT_ATTEMPTED`:

```java
import java.util.List;

GuardrailPolicy policy =
    GuardrailPolicy.builder()
        .allowedKinds(List.of("v1/ConfigMap", "v1/Service", "apps/v1/Deployment"))
        .maxResources(20)
        .disallowExternalServiceExposure(true)
        .disallowCrds(true)
        .requireHelmOwnership(true)
        // Reject forbidden metadata keys on BOTH rendered manifests and existing live cluster objects
        .addForbiddenAnnotationKey("argocd.argoproj.io/*")
        .addForbiddenLabelKey("fleet.cattle.io/*")
        .expectedLatestRevision(2)
        .build();
```

Built-in presets: `GuardrailPolicy.namedConfigMapsOnly()` and `GuardrailPolicy.strictApplicationProfile()`. Use `policy.toBuilder()` or `configureGuardrails(g -> g.maxResources(20))` on a request builder to refine a preset without losing its baseline rules; pass `guardrails(null)` to clear an optional policy.

---

## 5. Classic HTTP(S) Repositories

```java
import com.luhuiguo.helm.CancelToken;
import com.luhuiguo.helm.repository.*;
import java.net.URI;

RepositoryConnection repoConn =
    RepositoryConnection.builder(URI.create("https://charts.internal.example.com/repo"))
        .authentication(RepositoryAuthentication.bearer(repoToken))
        .caCertificatePem(caPem)
        .clientCertificate(clientCertPem, clientKeyPem) // optional mTLS
        .addAllowedArtifactOrigin(URI.create("https://cdn.internal.example.com"))
        .build();

RepositoryClient repo = helm.repositories(repoConn);
CancelToken cancel = new CancelToken();

var found = repo.search(SearchRepositoryChartsRequest.builder().query("orders").build(), cancel);
var pulled =
    repo.pull(
        PullRepositoryChartRequest.builder("orders")
            .version("^1.0.0")
            .fetchProvenance(true)
            .build(),
        cancel);

// One-step pull + OpenPGP verification
var verified =
    repo.pullAndVerify(
        PullAndVerifyRepositoryChartRequest.builder(
                PullRepositoryChartRequest.builder("orders").version("1.2.3").build())
            .publicKeyBytes(publicKeyRingBytes)
            .build(),
        cancel);

// Offline repository index.yaml generation / incremental merge
var index =
    helm.generateRepositoryIndex(
        req ->
            req.addChart(pkg)
                .baseUrl(URI.create("https://charts.internal.example.com/repo")));
```

---

## 6. OCI Registries, Chart Annotations & OCI 1.1 Referrers

### Pushing charts with standard OCI annotations and reproducible `creationTime`

`push` automatically derives official Helm `org.opencontainers.image.*` annotations (`title`, `version`, `description`, `url`, `source`, `authors`, `created`), overlays `Chart.yaml.annotations`, and merges request `annotations` while rejecting overrides of immutable `title`/`version`:

```java
import com.luhuiguo.helm.oci.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;

OciRegistryConnection ociConn =
    OciRegistryConnection.builder(URI.create("https://registry.internal.example.com"), "org/charts/orders")
        .authentication(RepositoryAuthentication.basic(user, password))
        .caCertificatePem(caPem)
        .clientCertificate(clientCertPem, clientKeyPem) // optional mTLS
        .build();

OciClient oci = helm.oci(ociConn);

PushOciChartResult pushed =
    oci.push(
        chart,
        req ->
            req.provenance(provBytes)
                .creationTime(Instant.parse("2026-12-30T00:00:00Z")) // reproducible manifest digest
                .addAnnotation("org.opencontainers.image.revision", "a1b2c3d")
                .allowTagOverwrite(false));

// Resolve returns all merged OCI manifest annotations
OciChartDescriptor desc = oci.resolve(OciChartSelector.tag(pushed.tag()));
String gitRev = desc.annotations().get("org.opencontainers.image.revision");
```

### OCI 1.1 Referrers (attach tagless SBOMs / attestations and list referrers)

```java
// Attach a tagless SPDX SBOM directly to the pushed chart manifest digest
PushOciArtifactResult sbom =
    oci.pushArtifact(
        PushOciArtifactRequest.builderForSubject(
                pushed.manifestDigest(),
                "application/vnd.spdx+json",
                sbomJson.getBytes(StandardCharsets.UTF_8))
            .addAnnotation("org.example.tool", "syft")
            .build());

// List attached referrers (uses OCI 1.1 Referrers API with automatic tag-schema fallback)
OciReferrerListResult referrers =
    oci.listReferrers(
        pushed.manifestDigest(), req -> req.artifactType("application/vnd.spdx+json"));

// Pull a referrer artifact by digest
PullOciArtifactResult pulledSbom = oci.pullArtifact(referrers.referrers().get(0).digest());
```

---

## 7. Chart Dependencies (Offline & Controlled Online)

```java
import com.luhuiguo.helm.dependency.*;

// Inspect declared dependencies and vendored status
DependencyListResult list = helm.dependencies().list(chart);

// Update Chart.lock and assemble subcharts from local file:// directories + explicit remote connections
DependencyResult assembled =
    helm.dependencies()
        .update(
            DependencyRequest.builder(ChartSource.directory(umbrellaDir))
                .addArtifact(DependencyArtifact.of(ChartSource.directory(localSubDir), "file://../local-sub"))
                .addRepository(repoConn)
                .addOciRegistry("oci://registry.internal.example.com/org/charts", ociConn)
                .build());

// Use assembled.toChartSource() directly in template() / install() / upgrade()
```

---

## 8. OpenPGP Provenance (Signing, Multi-Block Keyrings & `.kbx` Keyboxes)

`verify` supports legacy binary keyrings, concatenated multi-block ASCII-armored public keyrings, and GnuPG 2.1+ `.kbx` keyboxes, and returns `signerIdentities()`. `sign` and `packageAndSign` support primary signing keys, Certify-only primaries with Signing subkeys, and offline GNU dummy primaries, zeroing private key buffers after signing.

```java
import com.luhuiguo.helm.chart.PackageRequest;
import com.luhuiguo.helm.provenance.*;

// Package and sign in memory in one step
PackageAndSignResult pkgSigned =
    helm.provenance()
        .packageAndSign(
            PackageAndSignRequest.builder(PackageRequest.of(chartDir))
                .privateKeyPath(Path.of("/secure/signing-key.asc"))
                .passphrase(passphraseChars) // cleared by caller or builder copy
                .build());

// Verify against a multi-block .asc keyring or GnuPG pubring.kbx
VerifyProvenanceResult receipt =
    helm.provenance()
        .verify(
            pkgSigned.archive().toChartSource(),
            pkgSigned.archive().fileName(),
            req ->
                req.provenanceBytes(pkgSigned.signature().provenance())
                    .publicKeyPath(Path.of("/secure/pubring.kbx"))
                    .expectedSignerFingerprint(expectedFingerprint));
System.out.println("Verified signer identities: " + receipt.signerIdentities());
```

---

## 9. Cancellation, Virtual Threads & Error Handling

### Cooperative cancellation (`CancelToken`)

All cluster, repository, OCI, dependency, template, and provenance methods provide `CancelToken` overloads that propagate cancellation into the active Go `context.Context` via `helm_sdk_cancel`:

```java
CancelToken token = new CancelToken();
// From another thread or scheduler:
token.cancel();

var page = releases.list(ListReleasesRequest.inNamespace("prod").build(), token);
```

### Structured `HelmException`

```java
import com.luhuiguo.helm.HelmErrorCode;
import com.luhuiguo.helm.HelmException;
import com.luhuiguo.helm.MutationOutcome;

try {
  releases.upgrade(upgradeReq);
} catch (HelmException ex) {
  HelmErrorCode code = ex.errorCode();
  MutationOutcome outcome = ex.mutationOutcome().orElse(null); // NOT_ATTEMPTED vs INDETERMINATE
  ex.httpStatus().ifPresent(status -> System.err.println("HTTP " + status));
  ex.k8sReason().ifPresent(reason -> System.err.println("K8s Reason: " + reason));
  System.err.println("Safe details: " + ex.details());
}
```
