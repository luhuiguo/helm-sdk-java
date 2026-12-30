# API Reference (`0.1.1`)

Public Java 22+ API reference for **`com.luhuiguo.helm:helm-sdk-java:0.1.1`** (JPMS module `com.luhuiguo.helm`, C ABI v1 `helm_sdk_abi_version() == 1`, **46 named protocol operations**, zero runtime transitive dependencies).

For walkthroughs and code examples, see the [Usage Guide](usage.md). For official Helm v4.3.3 Go SDK mappings, see [Capability Coverage](helm-go-sdk-coverage.md).

---

## Package Overview

| Package | Responsibility |
| --- | --- |
| `com.luhuiguo.helm` | Root entry point `HelmClient`, `HelmLoadOptions`, `HelmVersion`, `HelmCapabilities`, `ChartSource`, `ChartFile`, `PackageResult`, `ValuesInput`, `CancelToken`, `HelmException`, `HelmErrorCode`, `MutationOutcome` |
| `com.luhuiguo.helm.chart` | `ChartClient` and chart inspect/render/package/lint/coalesce/validate/create models, structured `ChartMetadata`, declarative `PostRenderer` |
| `com.luhuiguo.helm.cluster` | `ClusterConnection`, `ClusterAuthType`, `ClusterImpersonation`, `StorageDriver`, `ClusterCapabilitiesResult`, `ClusterVersionInfo`, `ClusterCompatibility` |
| `com.luhuiguo.helm.release` | `ReleaseClient`, `ReleaseRef`, `GuardrailPolicy`, stored/live read models, `kstatus` readiness, revision diff, lifecycle requests/results, read-only previews, plan-pinned Server-Side Apply |
| `com.luhuiguo.helm.repository` | `RepositoryClient`, `RepositoryConnection`, `RepositoryAuthentication`, classic repo search/resolve/pull/verify, offline `GenerateRepositoryIndexRequest`/`Result` |
| `com.luhuiguo.helm.oci` | `OciClient`, `OciRegistryConnection`, OCI chart tags/resolve/pull/push/verify, generic OCI 1.1 artifacts, `listReferrers` |
| `com.luhuiguo.helm.dependency` | `DependencyClient`, `DependencyRequest`, `DependencyArtifact`, `DependencyRepositorySource`, `DependencyOciSource`, `DependencyListResult`, `DependencyResult` |
| `com.luhuiguo.helm.provenance` | `ProvenanceClient`, `VerifyProvenanceRequest`/`Result`, `SignChartRequest`/`Result`, `PackageAndSignRequest`/`Result` |

*(Package `com.luhuiguo.helm.internal` is internal and not part of the public compatibility contract.)*

---

## 1. Root Client & Core Types (`com.luhuiguo.helm`)

### `HelmClient`

| Method | Wire Operation | Description |
| --- | --- | --- |
| `static HelmClient load()` | — | Loads bundled platform companion native library with defaults |
| `static HelmClient load(HelmLoadOptions)` / `load(UnaryOperator<HelmLoadOptions.Builder>)` | — | Loads bundled native library with custom extract dir / platform executor / embedded policy |
| `static HelmClient load(Path[, Executor])` | — | Loads an explicit trusted absolute native library path |
| `HelmVersion version()` | `version` | Linked official Helm Go SDK version (`v4.3.3`) |
| `HelmCapabilities capabilities()` | `capabilities` | Cached ABI version (`1`), 46 operation names, feature flags, storage drivers, wait strategies |
| `ChartClient charts()` | — | Chart inspection, rendering, packaging, lint, values, and scaffolding client |
| `ClusterCapabilitiesResult clusterCapabilities(ClusterConnection[, CancelToken])` | `clusterCapabilities` | Probes Kubernetes version compatibility, API `Warning` headers, and discovered API versions |
| `ReleaseClient releases(ClusterConnection)` | — | Cluster-bound release client |
| `RepositoryClient repositories(RepositoryConnection)` | — | Classic HTTP(S) chart repository client |
| `GenerateRepositoryIndexResult generateRepositoryIndex(GenerateRepositoryIndexRequest)` / `generateRepositoryIndex(UnaryOperator<...>)` | `generateRepositoryIndex` | Offline `index.yaml` generation or incremental `--merge` |
| `OciClient oci(OciRegistryConnection)` | — | Isolated OCI registry client |
| `DependencyClient dependencies()` | — | Offline and controlled-online dependency client |
| `ProvenanceClient provenance()` | — | OpenPGP signing and verification client |

### Key Core Types

- **`ChartSource`**: `directory(Path)`, `archive(Path[, sha256])`, `archive(byte[][, sha256])`, `fromPackage(PackageResult)`.
- **`ValuesInput`**: `empty()`, `ofYaml(String)`, `ofMap(Map<String, Object>)`, `toBuilder()`, and `Builder` (merged in official Helm precedence order: YAML documents → structured `Map` → `--set-json` → `--set` → `--set-string` → `--set-file` → `--set-literal`, preserving explicit `null` deletion markers until coalesced against chart defaults):
  - `addYaml(String)`, `addYamlFile(Path)` (bounded UTF-8 ≤ 2 MiB)
  - `values(Map<String, Object>)`
  - `setJson(String expr)` (supports `key=json` and root JSON objects `{...}`)
  - `set(String expr)`, `set(String key, Object value)` (two-arg escapes strvals metacharacters to affect only `key`)
  - `setString(String expr)`, `setString(String key, String value)` (two-arg escapes strvals metacharacters)
  - `setFile(String key, Path file)` (bounded UTF-8 ≤ 2 MiB via dedicated `setFiles` wire channel; exposed via `fileOverrides()`)
  - `setLiteral(String expr)`, `setLiteral(String key, String value)`
- **`HelmLoadOptions.Builder`**: `extractDirectory(Path)`, `allowEmbeddedLibrary(boolean)`, `nativeCallExecutor(Executor)`.
- **`CancelToken`**: `cancel()`, `isCancelled()`. Cooperative cancellation bridged to `helm_sdk_cancel`.
- **`HelmException`**: `errorCode()` (`HelmErrorCode`), `code()` (raw string), `mutationOutcome()` (`Optional<MutationOutcome>`), `httpStatus()`, `k8sReason()`, `details()` (sanitized non-sensitive map).

---

## 2. Charts (`com.luhuiguo.helm.chart`)

### `ChartClient`

All operations support both explicit immutable `*Request` objects and concise direct / `UnaryOperator<Builder>` `default` overloads (`show(source, section)`, `template(source, releaseName, namespace[, configurer])`, `packageChart(chartPath[, configurer])`, `lint(source, namespace[, configurer])`, `coalesceValues(source, values | UnaryOperator<ValuesInput.Builder>)`, `validateValues(source, values | UnaryOperator<ValuesInput.Builder>)`, `createChart(name[, configurer])`). Every builder lambda operator across clients and request builders requires returning the supplied builder instance (preventing accidental return-value discard). Request builders accepting values or post-renderers support full replacement (`values(...)`, `valuesYaml(String)`, `postRenderer(PostRenderer)` with `null` to clear) as well as incremental copy-on-write operators (`configureValues(UnaryOperator<ValuesInput.Builder>)`, `configurePostRenderer(UnaryOperator<PostRenderer.Builder>)`).

| Method | Wire Operation | Key Request / Result Additions (`0.1.1`) |
| --- | --- | --- |
| `ShowResult show(ShowRequest)` | `show` | `ShowResult.metadata()` (`Optional<ChartMetadata>` with `ChartMaintainer`, `ChartDependency`, `annotations`, `keywords`, `sources`) |
| `TemplateResult template(TemplateRequest[, CancelToken])` | `template` | `skipTests(boolean)`, glob-capable `addShowOnly(String)`, declarative `PostRenderer`, optional read-only `clusterConnection` (`lookup`), `strict`, `enableDns`, `subNotes`, `includeCrds`, `skipSchemaValidation` |
| `PackageResult packageChart(PackageRequest)` | `package` | Reproducible `sourceDateEpochSeconds`, optional `version`/`appVersion`, in-memory `PackageResult.toChartSource()` |
| `LintResult lint(LintRequest)` | `lint` | `strict`, `kubeVersion`, `withSubcharts`, `skipSchemaValidation`, sanitized `LintDiagnostic` list |
| `CoalesceValuesResult coalesceValues(CoalesceValuesRequest)` | `coalesceValues` | Coalesced `Map<String, Object>` and YAML (supports root `--set-json`) |
| `ValidateValuesResult validateValues(ValidateValuesRequest)` | `validateValues` | `values.schema.json` validation status and sanitized details |
| `CreateChartResult createChart(CreateChartRequest)` | `createChart` | Default or custom `starter` scaffold returning archive + UTF-8 files |

### `PostRenderer`

Declarative in-process manifest transformations (`toBuilder()` supported for independent copies) with `PostRenderStrategy` (`COMBINED`, `SEPARATE`, `NO_HOOKS`):
- `addLabel` / `labels`, `addAnnotation` / `annotations`
- `addPodTemplateLabel` / `podTemplateLabels`, `addPodTemplateAnnotation` / `podTemplateAnnotations`
- `imageRegistryPrefix` (`null` or blank string disables default prefixing), `addImageRewrite(fromPrefix, toPrefix)`
- `addMergePatch(ManifestPatchRule)`, `addJsonPatch(ManifestPatchRule)` targeting by `ManifestPatchTarget` (`apiVersion`, `kind`, `namespace`, `name`). Untouched documents pass through unchanged; `int64` values > 2^53 preserve exact integer precision; non-mapping YAML documents are rejected with an explicit error.

---

## 3. Cluster Connection (`com.luhuiguo.helm.cluster`)

- **`ClusterConnection`**:
  - Factories: `builder(URI serverUrl)`, `fromKubeconfig(String kubeconfigYaml)`, `ofKubeconfig(String kubeconfigYaml)`, `fromKubeconfigFile(Path)`, `ofKubeconfigFile(Path)`.
  - TLS & auth: `caCertificatePem`, `useSystemTrustStore`, `insecureSkipVerify`, `bearerToken`, `clientCertificate(certPem, keyPem)`, `basicAuth(user, pass)`, `kubeContext`.
  - Storage: `storageDriver(StorageDriver.SECRET | CONFIGMAP | SQL)`, `sqlStorage(String postgresDsn)`.
  - Impersonation: `impersonation(ClusterImpersonation)` (pass `null` to clear) or `impersonation(String userName, UnaryOperator<ClusterImpersonation.Builder>)` (`userName`, `uid`, `groups`, `extra`).
  - Transport: `proxyUrl`, `timeout` (`1ms..600s`), `qps`, `burst`.
- **`ClusterVersionInfo`**: `compatibility()` (`WITHIN_SUPPORTED_RANGE`, `OUTSIDE_SUPPORTED_RANGE`, `UNKNOWN`), `isWithinSupportedRange()`, `serverVersion()`, `major()`, `minor()`, `compatibilityWarning()`, `serverWarnings()`, `allWarnings()`.

---

## 4. Releases, Previews, SSA & Guardrails (`com.luhuiguo.helm.release`)

### `ReleaseClient` (all abstract methods accept an optional trailing `CancelToken`)

Ergonomic `default` convenience overloads are provided alongside the explicit `*Request` API: `listInNamespace(namespace[, configurer])`, `listAllNamespaces([configurer])`, `history(ref)`, `get(ref)`, `getMetadata(ref)`, `getValues(ref, mode)`, `getContent(ref, section)`, `status(ref)`, `readiness(ref)`, `diffRevisions(ref, fromRev, toRev)`, `install`/`upgrade`/`previewInstall`/`previewUpgrade(ref, chart[, configurer])`, `rollback(ref, rev[, configurer])`, `previewRollback(ref, rev)`, `uninstall`/`test(ref[, configurer])`, `previewUninstall(ref)`, and `upgradeServerSide(preview, planSha[, configurer])`. (`previewServerSideUpgrade` intentionally takes an explicit `ServerSideUpgradePreviewRequest` so preview and execution reuse the exact same specification.) Request builders accepting `ValuesInput`, `PostRenderer`, or `GuardrailPolicy` distinguish full replacement (`values(...)`, `valuesYaml(String)`, `postRenderer(renderer)`, `guardrails(policy)` — passing `null` clears optional `postRenderer`/`guardrails`) from incremental copy-on-write refinement (`configureValues(UnaryOperator<...>)`, `configurePostRenderer(UnaryOperator<...>)`, `configureGuardrails(UnaryOperator<...>)`). Static factories `GetReleaseValuesRequest.latest`/`revision` and `GetReleaseContentRequest.revision` match `GetReleaseRequest`.

| Category | Method | Wire Operation | Key Options & Result Fields |
| --- | --- | --- | --- |
| **Reads** | `list(ListReleasesRequest)` | `listReleases` | `namespace` / `allNamespaces`, `filter`, `selector`, exact `ReleaseStatus` bitmasks (`PENDING_INSTALL`/`PENDING_UPGRADE`/`PENDING_ROLLBACK`), `sort`, `limit`, `offset` |
| | `history(HistoryRequest)` | `history` | Newest-first `ReleasePage`, `max` |
| | `get(GetReleaseRequest)` | `getRelease` | Latest or explicit revision `ReleaseSummary` |
| | `getMetadata(GetReleaseRequest)` | `getReleaseMetadata` | `ReleaseMetadataInfo` (`annotations`, `labels`, `dependencies`, `applyMethod`) |
| | `getValues(GetReleaseValuesRequest)` | `getReleaseValues` | `SUPPLIED` / `COMPUTED` values map & JSON |
| | `getContent(GetReleaseContentRequest)` | `getReleaseContent` | `MANIFEST`, `NOTES`, or `HOOKS` |
| | `status(GetReleaseRequest)` | `getReleaseStatus` | Live resource presence/absence/forbidden observations |
| | `readiness(GetReleaseRequest)` | `getReleaseReadiness` | Full-workload `kstatus` `resources[]` + `allReady` + detailed Deployment `deployments[]` |
| | `diffRevisions(DiffReleaseRevisionsRequest)` | `diffReleaseRevisions` | Structured `CREATE`/`UPDATE`/`DELETE`/`NO_CHANGE`, `chartChanged`, `valuesChanged`, optional YAML |
| **Lifecycle** | `install(InstallRequest)` | `install` | Explicit `ReleaseRef`, `builderWithGeneratedName`, or `builderWithNameTemplate`; `replace`, `createNamespace`, `serverSideApply`, `fieldManager`, `forceConflicts`, `forceReplace`, `takeOwnership`, `disableHooks`, `skipCrds`, `subNotes`, `enableDns`, `skipSchemaValidation`, `disableOpenApiValidation`, `rollbackOnFailure`, `waitStrategy`, `waitForJobs`, `dryRunStrategy`, `hideSecret` (dry-run only), `postRenderer`, `guardrails`; returns `InstallResult` incl. `notes()` |
| | `upgrade(UpgradeRequest)` | `upgrade` | `installIfMissing` (also reinstalls `keepHistory` `UNINSTALLED` releases via `Replace=true`), `valuesPolicy`, `serverSideApply`, `fieldManager`, `forceConflicts`, `forceReplace`, `takeOwnership`, `disableHooks`, `skipCrds`, `subNotes`, `enableDns`, `skipSchemaValidation`, `disableOpenApiValidation`, `cleanupOnFail`, `rollbackOnFailure`, `maxHistory`, `waitStrategy`, `waitForJobs`, `dryRunStrategy`, `hideSecret` (dry-run only), `postRenderer`, `guardrails`; returns `UpgradeResult` incl. `notes()` |
| | `rollback(RollbackRequest)` | `rollback` | `targetRevision` (`0` = previous), `serverSideApply`, `fieldManager`, `forceConflicts`, `forceReplace`, `cleanupOnFail`, `disableHooks`, `maxHistory`, `waitStrategy`, `waitForJobs`, `dryRunStrategy`, `guardrails` |
| | `uninstall(UninstallRequest)` | `uninstall` | `keepHistory`, `ignoreNotFound`, `disableHooks`, `deletionPropagation`, `waitStrategy`, `dryRun`, `guardrails` |
| | `test(ReleaseTestRequest)` | `testRelease` | Hook `filters`, bounded `captureLogs` |
| **Previews & SSA** | `previewInstall(InstallPreviewRequest)` | `previewInstall` | `PreviewMode` (`OFFLINE_RENDER`, `HELM_CLUSTER_PREVIEW`, `SERVER_DRY_RUN`), `disableHooks`, `skipCrds`, `skipSchemaValidation`, `subNotes`, `enableDns`, `disableOpenApiValidation` (online modes only; not executed in `OFFLINE_RENDER`), `hideSecret`, `postRenderer`, `guardrails` |
| | `previewUpgrade(UpgradePreviewRequest)` | `previewUpgrade` | `valuesPolicy`, `disableHooks`, `skipCrds`, `skipSchemaValidation`, `subNotes`, `enableDns`, `disableOpenApiValidation`, `hideSecret`, `postRenderer`, `guardrails` |
| | `previewRollback(RollbackPreviewRequest)` | `previewRollback` | `targetRevision`, `guardrails` |
| | `previewUninstall(UninstallPreviewRequest)` | `previewUninstall` | `guardrails` |
| | `previewServerSideUpgrade(ServerSideUpgradePreviewRequest)` | `previewServerSideUpgrade` | `valuesPolicy`, `fieldManager`, `forceConflicts`, `disableHooks`, `skipCrds`, `skipSchemaValidation`, `subNotes`, `enableDns`, `disableOpenApiValidation`, `postRenderer`, `guardrails`; returns generation-pinned `planSha256` |
| | `upgradeServerSide(ServerSideUpgradeRequest)` | `upgradeServerSide` | `preview`, `expectedPlanSha256`, `waitStrategy`, `waitForJobs`, `rollbackOnFailure`, `cleanupOnFail`, `maxHistory`, `description`, `labels`; returns `ServerSideUpgradeResult` incl. `notes()` |

### `GuardrailPolicy`

Supports presets (`namedConfigMapsOnly()`, `strictApplicationProfile()`), `builder()`, and independent `toBuilder()` cloning:

| Rule | Semantics |
| --- | --- |
| `requireSupportedKubeVersion(boolean)` | Opt-in strict Kubernetes `1.34–1.37` gate (default `false`) |
| `allowedKinds(Collection<String>)` | Allowlist of `apiVersion/Kind` entries |
| `maxResources(int)` | Maximum rendered resource count |
| `requireSameResourceSet(boolean)` | Upgrade/rollback must preserve exact resource identities |
| `disallowExternalServiceExposure(boolean)` | Forbids `NodePort`, `LoadBalancer`, `ExternalName`, `externalIPs` |
| `disallowHooks(boolean)` / `testHookPolicy(...)` | Hook restrictions |
| `disallowCrds(boolean)` | Forbids chart CRDs |
| `expectedLatestRevision(int)` / `expectedManifestSha256(String)` / `expectedTargetManifestSha256(String)` | Optimistic concurrency pins (SHA-256 digests must be lowercase 64-character hex strings; validated on both Java and Go sides) |
| `requireHelmOwnership(boolean)` | Existing live objects must carry Helm ownership labels/annotations |
| `forbiddenAnnotationKeys` / `forbiddenLabelKeys` (`add*` / collection setters) | Exact keys or trailing `prefix/*` wildcards (max 128 patterns); rejected on **both** rendered manifests and existing live cluster objects |

---

## 5. Classic Repositories (`com.luhuiguo.helm.repository`)

### `RepositoryConnection`
- `builder(URI baseUrl)`, `authentication(RepositoryAuthentication)`, `caCertificatePem(String)`, `clientCertificate(String certPem, String keyPem)` (mTLS), `insecureSkipVerify(boolean)`, `allowInsecureHttp(boolean)`, `allowRedirects(boolean)`, `addAllowedArtifactOrigin(URI)`, `proxyUrl(URI)`, `timeout(Duration)`.
- `baseUrl` and `allowedArtifactOrigins` reject embedded userinfo credentials, query strings, fragments, and missing hosts at construction time; `toString()` omits credentials. Mirror retries advance on transport/HTTP failures but fail closed immediately on SHA-256 digest mismatch or corrupt archives.

### `RepositoryClient` (all abstract methods accept an optional trailing `CancelToken`)

Ergonomic `default` convenience overloads (all callback overloads accept `UnaryOperator<*.Builder>` and reject null or foreign builder returns): `search()`, `search(query)`, `search(UnaryOperator<...>)`, `resolve(chartName[, configurer])`, `pull(chartName[, configurer])`, and `pullAndVerify(pullRequest, configurer)`.

| Method | Wire Operation | Description |
| --- | --- | --- |
| `search(SearchRepositoryChartsRequest)` | `searchRepositoryCharts` | Search freshly fetched `index.yaml` (supports gzip, up to 16 MiB / 100k versions) |
| `resolve(ResolveRepositoryChartRequest)` | `resolveRepositoryChart` | Resolve exact or SemVer-constrained chart entry |
| `pull(PullRepositoryChartRequest)` | `pullRepositoryChart` | Download verified archive (plus optional `.prov` via `fetchProvenance(true)`) |
| `pullAndVerify(PullAndVerifyRepositoryChartRequest)` | `pullRepositoryChart` + `verifyProvenance` | One-step download and OpenPGP provenance verification |

---

## 6. OCI Registries (`com.luhuiguo.helm.oci`)

### `OciRegistryConnection`
- `builder(URI registryUrl, String repository)`, `authentication(RepositoryAuthentication)`, `caCertificatePem(String)`, `clientCertificate(String certPem, String keyPem)` (mTLS), `insecureSkipVerify(boolean)`, `authRealm(URI)`, `allowInsecureHttp(boolean)`, `allowBlobRedirects(boolean)`, `addAllowedBlobOrigin(URI)`, `proxyUrl(URI)`, `timeout(Duration)`.
- `registryUrl`, `authRealm`, and `allowedBlobOrigins` reject embedded userinfo credentials, fragments, and missing hosts at construction time (`registryUrl` also rejects query strings); `toString()` omits credentials.

### `OciClient` (all abstract methods accept an optional trailing `CancelToken`)

Ergonomic `default` convenience overloads: `listTags()`, `resolve(selector[, configurer])`, `pull(selector[, configurer])`, `push(chart[, configurer])`, `pullAndVerify(chartRequest, configurer)`, `pullArtifact(reference[, configurer])`, `pushArtifact(tag, artifactType, payload[, configurer])`, and `listReferrers(subjectDigest[, configurer])`.

| Method | Wire Operation | Key Options & Result Fields |
| --- | --- | --- |
| `listTags(int limit)` | `listOciTags` | Paginated repository tags |
| `resolve(OciChartRequest)` | `resolveOciChart` | `OciChartDescriptor` including manifest `annotations()` |
| `pull(OciChartRequest)` | `pullOciChart` | Verified archive, descriptor (with `annotations()`), and attached `.prov` bytes |
| `push(PushOciChartRequest)` | `pushOciChart` | `tag`, `allowTagOverwrite`, `provenance`, `addAnnotation`/`annotations` (merged over Helm-derived `org.opencontainers.image.*` + `Chart.yaml.annotations`; immutable `title`/`version` protected), `creationTime(Instant)` |
| `pullAndVerify(PullAndVerifyOciChartRequest)` | `pullOciChart` + `verifyProvenance` | One-step OCI pull and OpenPGP provenance verification |
| `pullArtifact(PullOciArtifactRequest)` | `pullOciArtifact` | Generic OCI 1.1 artifact payload, `annotations()`, and `subjectDigest()` |
| `pushArtifact(PushOciArtifactRequest)` | `pushOciArtifact` | Tagged (`builder(tag, artifactType, payload)`) or tagless OCI 1.1 referrer (`builderForSubject(subjectDigest, artifactType, payload)`), `mediaType`, `annotations`, `allowTagOverwrite`; result includes `subjectDigest()` |
| `listReferrers(ListOciReferrersRequest)` | `listOciReferrers` | OCI 1.1 Referrers API + automatic tag-schema fallback; optional `artifactType` filter and `limit` |

---

## 7. Dependencies (`com.luhuiguo.helm.dependency`)

### `DependencyClient` (all abstract methods accept an optional trailing `CancelToken`)

Ergonomic `default` convenience overloads: `buildLocked(source[, configurer])` and `update(source[, configurer])`.

| Method | Wire Operation | Description |
| --- | --- | --- |
| `list(ChartSource)` | `listDependencies` | Lists declared dependencies and vendored status |
| `buildLocked(DependencyRequest)` | `buildLockedDependencies` | Assembles dependencies matching `Chart.lock` from local artifacts and/or explicit repo/OCI connections (`strictPins` rejects unused candidate artifacts while allowing shared repo/OCI connection tables; `timeout` range `1ms..300s`) |
| `update(DependencyRequest)` | `updateDependencies` | Resolves constraints, updates `Chart.lock`, and assembles archive in memory without mutating caller disk files |

---

## 8. Provenance (`com.luhuiguo.helm.provenance`)

### `ProvenanceClient` (all abstract methods accept an optional trailing `CancelToken`)

Ergonomic `default` convenience overloads: `verify(chart, expectedFileName, configurer)`, `sign(chart, expectedFileName, configurer)`, and `packageAndSign(packageRequest | chartPath, configurer)`.

| Method | Wire Operation | Key Capabilities |
| --- | --- | --- |
| `verify(VerifyProvenanceRequest)` | `verifyProvenance` | Verifies `.prov` against legacy binary keyrings, concatenated multi-block ASCII-armored keyrings, or GnuPG 2.1+ `.kbx` keyboxes; returns `VerifyProvenanceResult` including `signerIdentities()` |
| `sign(SignChartRequest)` | `signChart` | Signs archive using primary key or explicit `FlagSign` signing subkey (including offline GNU dummy primary) with self-verification and best-effort Go heap private-key scrubbing (RSA/ECDSA/EdDSA/Ed25519/Ed448; Go `string` request fields remain subject to GC) |
| `packageAndSign(PackageAndSignRequest)` | `package` + `signChart` | One-step in-memory package and sign |

---

## 9. `0.1.0` → `0.1.1` Source Compatibility

All additive `record` extensions (`OciChartDescriptor`, `PushOciArtifactResult`, `ShowResult`, `InstallResult`, `UpgradeResult`, `ServerSideUpgradeResult`, `VerifyProvenanceResult`) and `PullOciArtifactResult` retain overloaded constructors matching their exact `0.1.0` parameter lists. Existing `0.1.0` builder and method calls remain source-compatible; note that `OciClient`, `RepositoryClient`, `DependencyClient`, and `HelmClient` are SDK-owned interfaces that gained new `CancelToken` overloads (and `OciClient.listReferrers`).
