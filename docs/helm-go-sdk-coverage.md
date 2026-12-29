# Helm Go SDK capability coverage

Status snapshot: 2026-12-29. Scope: the official [Helm v4.3.3 Go SDK](https://github.com/helm/helm/tree/v4.3.3/pkg), exposed through a clean, modular Java 22+ FFM library (`com.luhuiguo.helm.*`) with **45 named protocol operations** over C ABI v1.

## Status legend

- **V** — Implemented and verified against actual Windows amd64 and Linux amd64 native libraries, C ABI smoke tests, real Java 22+ FFM integration tests, and standalone classpath + JPMS packaged JAR smoke tests using local synthetic fixtures (see [acceptance](acceptance.md)).
- **P** — External runtime acceptance pending (e.g., live PostgreSQL server, remote external registries, four remaining CI OS/architectures, JDK 22 runtime).
- **X** — Intentionally excluded (CLI presentation, ambient profile mutation, arbitrary plugin execution, or raw non-Helm Kubernetes CRUD).

## Architecture: General-purpose SDK Core + Optional Guardrails

The library separates general-purpose Helm v4 SDK execution from optional compliance guardrails:

- **Core:** Supports arbitrary Kubernetes resource kinds and manifests, in-memory `.tgz` archives (`ChartSource.archive(byte[])` / `ChartSource.fromPackage(...)`), layered values (`ValuesInput` combining YAML documents, `Map<String, Object>`, and `--set`/`--set-string`/`--set-json`/`--set-literal`), declarative in-process `PostRenderer` (`COMBINED`/`SEPARATE`/`NO_HOOKS`), explicit cluster auth (Bearer, mTLS client certificates, Basic auth, explicit kubeconfig YAML/path with exec/auth-provider blocked), Kubernetes `ClusterImpersonation`, `SECRET`/`CONFIGMAP`/`SQL` release storage drivers, cooperative cancellation (`CancelToken` -> `helm_sdk_cancel`), and optional virtual-thread platform executor offload.
- **Optional Guardrails (`GuardrailPolicy`):** Callers may attach custom rules or presets (`GuardrailPolicy.namedConfigMapsOnly()`, `GuardrailPolicy.strictApplicationProfile()`) to lifecycle and preview calls to enforce allowed kinds, max resources, same-resource-set upgrades, no external Service exposure, hook/CRD restrictions, optimistic revision/manifest pins, and opt-in Kubernetes version-window gating.

## A. Charts, values, rendering, packaging, lint, scaffold

| Java entry point (`HelmClient.charts()`) | Official Go SDK v4.3.3 mapping | Status / notes |
| --- | --- | --- |
| `version()`, `capabilities()` | `debug.ReadBuildInfo`, ABI v1 capability list | V. Reports linked Helm version, ABI v1, 45 operations, storage drivers (`SECRET`/`CONFIGMAP`/`SQL`), and feature flags. |
| `show(ShowRequest)` | `pkg/chart/v2/loader`, Metadata/Raw/Files/CRDs | V. Directory, archive path, or in-memory archive bytes; `CHART`/`VALUES`/`README`/`CRDS`/`ALL`. |
| `template(TemplateRequest[, CancelToken])` | `pkg/chart/v2/util.ProcessDependencies`, `pkg/chart/common/util.ToRenderValues`, `pkg/engine.Engine` / `engine.New(restConfig)`, `pkg/postrenderer`, `pkg/release/v1/util.SortManifests` | V. Supports layered `ValuesInput`, custom `kubeVersion`/`apiVersions`, `isUpgrade`, `revision`, `includeCrds`, `skipSchemaValidation`, `strict`, `enableDns`, `subNotes`, optional read-only `ClusterConnection` for `{{ lookup ... }}`, declarative `PostRenderer`, `showOnly`, structured `{manifest, hooks, notes, crds, cluster}`, and template file/line error details. |
| `packageChart(PackageRequest)` | `pkg/chart/v2/util.Save`, `StampModTimes`, reload verification | V. Private scratch, optional reproducible `sourceDateEpochSeconds`, optional `version`/`appVersion` overrides, in-memory `PackageResult`. |
| `lint(LintRequest)` | `pkg/chart/v2/lint.RunAll` + `WithKubeVersion` + `WithSkipSchemaValidation` + subchart traversal | V. Returns scratch-path-sanitized actionable Helm lint findings, `withSubcharts`, `skipSchemaValidation`, and strict/non-strict pass status. |
| `coalesceValues(CoalesceValuesRequest)` | `pkg/chart/common/util.CoalesceValues` | V. Returns coalesced map and YAML using official Helm merge semantics. |
| `validateValues(ValidateValuesRequest)` | `pkg/chart/common/util.ValidateAgainstSchema` | V. Validates coalesced values against `values.schema.json` with sanitized violation details. |
| `createChart(CreateChartRequest)` | `pkg/chart/v2/util.Create` / `CreateFrom` | V. Scaffolds a default or custom-starter Helm v2 chart in private scratch and returns both verified `.tgz` archive and UTF-8 files. |

## B. Cluster discovery, release reads, full readiness, and revision diff

| Java entry point (`HelmClient.clusterCapabilities` / `HelmClient.releases(conn)`) | Official Go SDK v4.3.3 mapping | Status / notes |
| --- | --- | --- |
| `clusterCapabilities(ClusterConnection)` | `client-go` Discovery `ServerVersion` & `ServerGroupsAndResources` + `rest.ImpersonationConfig` | V (synthetic HTTPS). Classifies Helm 4.3.x's tested window (Kubernetes 1.34–1.37) while properly accepting EKS/GKE/ACK/TKE/K3s suffixes; emits non-blocking `compatibilityWarning` and captures Kubernetes API `Warning` headers into `serverWarnings`. |
| `list(ListReleasesRequest)` | `pkg/action.NewList` | V (synthetic HTTPS). Single-namespace or `allNamespaces`, filters, statuses, deterministic sorting (`NAME_ASC`/`NAME_DESC`/`DATE_ASC`/`DATE_DESC`), pagination. Supports `SECRET`, `CONFIGMAP`, and `SQL` (PostgreSQL, live PG server pending). |
| `history(HistoryRequest)` | `pkg/action.NewHistory` | V (synthetic HTTPS). Newest revision first, bounded `max`. |
| `get(GetReleaseRequest)` | `pkg/action.NewGet` | V (synthetic HTTPS). Latest or explicit revision summary. |
| `getMetadata(GetReleaseRequest)` | `pkg/action.NewGetMetadata` | V (synthetic HTTPS). Lightweight release metadata including `Chart.yaml` annotations, storage labels, and chart dependencies. |
| `getValues(GetReleaseValuesRequest)` | `pkg/action.NewGetValues` | V (synthetic HTTPS). `SUPPLIED` or `COMPUTED` values; redacted `toString()`. |
| `getContent(GetReleaseContentRequest)` | `pkg/action.NewGet` | V (synthetic HTTPS). `MANIFEST`, `NOTES`, or `HOOKS`. |
| `status(GetReleaseRequest)` | `pkg/action.NewStatus` + dynamic client GET | V (synthetic HTTPS). Live presence/absence/forbidden observations across arbitrary manifest resources. |
| `readiness(GetReleaseRequest)` | `pkg/action.NewGet` + `kstatus/status.Compute` across all manifest resources + `AppsV1().Deployments().Get` | V (synthetic HTTPS). Full-workload `kstatus` readiness (`allReady`, `resources[]` covering Deployments, StatefulSets, DaemonSets, Jobs, Pods, Services, PVCs, Ingresses, ConfigMaps, CRDs) alongside detailed Deployment projections (`PENDING_STATUS`, HPA nil `spec.replicas`). |
| `diffRevisions(DiffReleaseRevisionsRequest)` | `pkg/action.NewGet` + stable normalized projection diff | V (synthetic HTTPS). Structured diff between any two release revisions (`CREATE`/`UPDATE`/`DELETE`/`NO_CHANGE`, `chartChanged`, `valuesChanged`, optional normalized `fromYaml`/`toYaml`). |

## C. Release lifecycle, previews, and Server-Side Apply

| Java entry point (`HelmClient.releases(conn)`) | Official Go SDK v4.3.3 mapping | Status / notes |
| --- | --- | --- |
| `install(InstallRequest)` | `pkg/action.NewInstall` | V (synthetic HTTPS). General Helm v4 install (`createNamespace`, `replace`, `generateName`, `nameTemplate`, `serverSideApply`, `forceConflicts`, `forceReplace`, `takeOwnership`, `disableHooks`, `skipCrds`, `subNotes`, `enableDns`, `rollbackOnFailure`, `waitStrategy`, `waitForJobs`, `dryRunStrategy`, declarative `PostRenderer`, optional `GuardrailPolicy`). |
| `upgrade(UpgradeRequest)` | `pkg/action.NewUpgrade` | V (synthetic HTTPS). Supports `installIfMissing`, all `UpgradeValuesPolicy` modes (`DEFAULT`/`RESET`/`REUSE`/`RESET_THEN_REUSE`), `ServerSideApplyMode` (`AUTO`/`TRUE`/`FALSE`), `subNotes`, `enableDns`, `cleanupOnFail`, `rollbackOnFailure`, `maxHistory`, declarative `PostRenderer`, optional `GuardrailPolicy`. |
| `rollback(RollbackRequest)` | `pkg/action.NewRollback` | V (synthetic HTTPS). Explicit target revision or `0` (previous revision), SSA mode, wait strategy, optional `GuardrailPolicy`. |
| `uninstall(UninstallRequest)` | `pkg/action.NewUninstall` | V (synthetic HTTPS). `keepHistory`, `ignoreNotFound`, `disableHooks`, `deletionPropagation`, `dryRun`, optional `GuardrailPolicy`. |
| `test(ReleaseTestRequest)` | `pkg/action.NewReleaseTesting` (`Run` + `GetPodLogs`) | V (synthetic HTTPS). Runs stored test hooks with optional filters and optional bounded Pod log capture (`captureLogs`). |
| `previewInstall` / `previewUpgrade` / `previewRollback` / `previewUninstall` | Official dry-run actions + stable projection diff | V (synthetic HTTPS). Supports `OFFLINE_RENDER`, `HELM_CLUSTER_PREVIEW`, `SERVER_DRY_RUN` (`?dryRun=All`), and declarative `PostRenderer`. |
| `previewServerSideUpgrade` & `upgradeServerSide` | Official SSA dry-run + dynamic SSA `PATCH ?dryRun=All` + generation-pinned `planSha256` | V (synthetic HTTPS). Pins plans to resource UID + `metadata.generation` (resilient to controller status/`deployment.kubernetes.io/revision` ticks), supporting declarative `PostRenderer`. |

## D. Classic repositories, OCI registries, and dependencies

| Java entry point | Official Go SDK v4.3.3 mapping | Status / notes |
| --- | --- | --- |
| `repositories(conn).search` / `resolve` / `pull` / `pullAndVerify` | `pkg/repo/v1.IndexFile`, official chart archive loader + OpenPGP provenance | V (synthetic HTTP/HTTPS). Supports 16 MiB / 100k versions, gzipped `index.yaml`, controlled 3xx redirects stripping cross-origin `Authorization`, optional `.prov` fetching & one-step verification, and `REQUIRE_PIN` / `VERIFY_IF_PRESENT`. |
| `generateRepositoryIndex(GenerateRepositoryIndexRequest)` | `pkg/repo/v1` (`NewIndexFile`, `MustAdd`, `Merge`, `SortEntries`) | V (offline). Generates or incrementally merges classic repository `index.yaml` from packaged `.tgz` archives with optional deterministic timestamps and annotations. |
| `oci(conn).listTags` / `resolve` / `pull` / `push` / `pullAndVerify` / `pullArtifact` / `pushArtifact` | Isolated `oras.land/oras-go/v2` + Helm `pkg/registry` media types + OCI 1.1 artifacts | V (synthetic HTTP/HTTPS). Zero ambient Docker/Helm credentials, GCR/GAR `/v2/token` realm support, controlled 3xx blob redirects stripping credentials, public-read/private-write push challenge handling, create-only vs `allowTagOverwrite`, provenance layer push/pull/verify, and generic OCI 1.1 artifacts (SBOMs/attestations). |
| `dependencies().list` / `buildLocked` / `update` | `pkg/downloader.Manager` + `pkg/chart/v2/util` | V (local, in-memory, and synthetic HTTP/OCI). Supports zero-network offline assembly (`http(s)://`, `oci://`, and `file://` local subchart directories materialized safely inside private scratch) plus controlled online resolution via explicit per-repository `RepositoryConnection` / `OciRegistryConnection` bindings. |

## E. Provenance

| Java entry point (`HelmClient.provenance()`) | Official Go SDK v4.3.3 mapping | Status / notes |
| --- | --- | --- |
| `verify` / `sign` / `packageAndSign` | `pkg/provenance.ParseMessageBlock` + `go-crypto/openpgp/clearsign` + `pkg/chart/v2/util.Save` | V (ephemeral synthetic keys). Inline bytes or host paths, multi-cert keyrings, primary keys, Certify-only primaries with Signing subkeys, offline GNU dummy primaries, optional `verificationTime`, in-memory `packageAndSign`, and heap key zeroing. |

## Kubernetes compatibility & pending real-cluster acceptance

The pinned `native/go.mod` uses Helm **v4.3.3** and Kubernetes clients **v0.37.2**, whose official upstream tested compatibility window is **Kubernetes 1.34.x–1.37.x**. The SDK treats this window as a **non-blocking diagnostic/warning reference by default** rather than a hard connection gate: calls against older (e.g., 1.24–1.33) or newer (1.38+) clusters proceed normally and populate `ClusterVersionInfo.compatibilityWarning()` alongside any deduplicated Kubernetes API server `Warning` HTTP headers (`serverWarnings()`). On older clusters, callers can set `disableOpenApiValidation(true)` (< 1.27) or `serverSideApply(false)` / `ServerSideApplyMode.FALSE` (< 1.22) as needed. Strict version-window rejection only applies when explicitly enabled via `GuardrailPolicy.builder().requireSupportedKubeVersion(true)` (disabled by default, including in `strictApplicationProfile()`), while chart-declared `Chart.yaml` `kubeVersion` constraints continue to be enforced per standard Helm semantics. All repository, OCI, provenance, and PostgreSQL SQL checks run against local fixtures/unit checks; packaged Linux amd64 JARs also passed an isolated 12-phase live Kubernetes acceptance suite against local WSL k3s `v1.37.4+k3s1` (see [acceptance](acceptance.md)). Live PostgreSQL SQL storage, older/newer out-of-window Kubernetes clusters (e.g., 1.26–1.33 / 1.38+), real external OCI registries (GHCR/ECR/GAR/ACR/Harbor), the remaining four OS/architecture CI hosts, and minimum JDK 22 runtime verification remain separate pending gates tracked in [acceptance](acceptance.md).
