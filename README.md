# Helm SDK Java

[![CI](https://github.com/luhuiguo/helm-sdk-java/actions/workflows/ci.yml/badge.svg)](https://github.com/luhuiguo/helm-sdk-java/actions/workflows/ci.yml)
[![Maven Central](https://img.shields.io/maven-central/v/com.luhuiguo.helm/helm-sdk-java)](https://central.sonatype.com/artifact/com.luhuiguo.helm/helm-sdk-java)
[![License](https://img.shields.io/badge/License-Apache--2.0-blue.svg)](LICENSE)
[![Java](https://img.shields.io/badge/Java-22%2B-orange.svg)](https://openjdk.org/projects/jdk/22/)
[![Helm Go SDK](https://img.shields.io/badge/Helm%20SDK-v4.3.3-0f1689.svg)](https://helm.sh/docs/sdk/gosdk/)

General-purpose Java 22+ bindings for the official [Helm Go SDK](https://helm.sh/docs/sdk/gosdk/) (`helm.sh/helm/v4` **v4.3.3**) via the stable Foreign Function & Memory (FFM) API. Zero runtime dependencies (built-in strict RFC 8259 internal JSON codec, no Jackson shading), no Helm CLI subprocess, no JNA, and no runtime binary downloads.

[中文说明](README.zh-CN.md) · [Usage Guide](docs/usage.md) · [中文使用指南](docs/usage.zh-CN.md) · [API Reference](docs/api-reference.md) · [Architecture](docs/architecture.md) · [Capability coverage](docs/helm-go-sdk-coverage.md) · [Acceptance](docs/acceptance.md) · [Publishing](docs/publishing.md)

**Release status:** `0.1.1` (core, all six native platform classifiers, and `helm-sdk-java-all`) is published on Maven Central ([CI Run 52723671171](https://github.com/luhuiguo/helm-sdk-java/actions/runs/52723671171), [Release Run 52762630893](https://github.com/luhuiguo/helm-sdk-java/actions/runs/52762630893), [Aggregate POM Run 52775348297](https://github.com/luhuiguo/helm-sdk-java/actions/runs/52775348297)). Exposes **46 named protocol operations** over C ABI v1 (`helm_sdk_abi_version() == 1`) organized into focused modular subpackages, combining a general-purpose Helm v4 SDK core with an optional composable `GuardrailPolicy` layer.

## Capability summary

| Domain client | Highlights |
| --- | --- |
| `helm.charts()` | `show` (including structured `ChartMetadata`), `template` (including `skipTests` and glob `showOnly`), `packageChart`, `lint`, `coalesceValues`, `validateValues`, `createChart` (`helm create` / `--starter`); supports unpacked directories, `.tgz` paths, and in-memory `.tgz` byte arrays (`ChartSource.fromPackage(...)`); layered `ValuesInput` (YAML, `addYamlFile`, `Map`, typed `set`/`setString`/`setLiteral`/`setFile`, and `--set-json` including root JSON objects); declarative in-process `PostRenderer` (`COMBINED`/`SEPARATE`/`NO_HOOKS`); `strict`, `enableDns`, `subNotes`, optional read-only cluster `lookup` rendering; `lint` with `withSubcharts` & `skipSchemaValidation`; sanitized actionable lint & template file/line diagnostics. |
| `helm.clusterCapabilities(...)` & `helm.releases(conn)` | Explicit `ClusterConnection` (Bearer, mTLS client cert, Basic auth, explicit kubeconfig YAML/path with exec disabled, path-prefixed API servers, proxy, `ClusterImpersonation`, `SECRET`/`CONFIGMAP`/`SQL` storage drivers); `list` (exact `PENDING_INSTALL`/`PENDING_UPGRADE`/`PENDING_ROLLBACK` state masks), `history`, `get`, `getMetadata`, `getValues`, `getContent`, `status`, full-workload `kstatus` `readiness`, `diffRevisions`; general `install` (incl. `replace`, `generateName`, `nameTemplate`, `fieldManager`, dry-run `hideSecret`, `notes`, `postRenderer`), `upgrade` (incl. `installIfMissing` with `keepHistory` reinstall, `fieldManager`, dry-run `hideSecret`, `notes`, `postRenderer`), `rollback` (incl. `fieldManager`), `uninstall`, `test` (with optional log capture); read-only previews (`OFFLINE_RENDER`, `HELM_CLUSTER_PREVIEW`, `SERVER_DRY_RUN` with `disableHooks`/`skipCrds`/`skipSchemaValidation`/`subNotes`/`enableDns`/`hideSecret`); generation-pinned Server-Side Apply preview & upgrade (with `disableHooks`/`skipCrds`/`rollbackOnFailure`/`cleanupOnFail`/`notes`); optional composable `GuardrailPolicy` (including `forbiddenAnnotationKeys` & `forbiddenLabelKeys` on rendered and live objects). |
| `helm.repositories(conn)` & `helm.generateRepositoryIndex(...)` | Classic HTTP(S) `search`, `resolve`, `pull` (with optional `.prov` fetch), one-step `pullAndVerify` (all with `CancelToken` overloads), and offline `generateRepositoryIndex` (`helm repo index` / incremental `--merge`); gzipped `index.yaml` up to 16 MiB / 100k versions; controlled 3xx redirects stripping cross-origin `Authorization`; explicit CA, mTLS client certificates, optional `insecureSkipVerify`, and integrity pins. |
| `helm.oci(conn)` | Isolated ORAS client (zero ambient Docker/Helm creds) with `CancelToken` overloads; `listTags`, `resolve` (returning manifest `annotations`), `pull` (returns attached `.prov` bytes), `push` (official `org.opencontainers.image.*` derivation + `Chart.yaml.annotations` + custom `annotations` + deterministic `creationTime`, create-only or `allowTagOverwrite`, optional provenance layer), one-step `pullAndVerify`, generic OCI 1.1 artifacts (`pullArtifact`/`pushArtifact` supporting `subjectDigest` and tagless referrers), and `listReferrers` (OCI 1.1 Referrers API + automatic tag-schema fallback); mTLS client certificates, optional `insecureSkipVerify`, GCR/GAR `/v2/token` realm, and blob redirects. |
| `helm.dependencies()` | `list`, `buildLocked`, and `update` (with `CancelToken` overloads) supporting zero-network offline assembly (classic, `oci://`, and `file://` local subchart directories) as well as controlled online resolution via explicit per-repository `RepositoryConnection` / `OciRegistryConnection` bindings (zero ambient config). |
| `helm.provenance()` | Explicit OpenPGP `verify`, `sign`, and in-memory one-step `packageAndSign` supporting primary signing keys, Certify-only primaries with Signing subkeys, offline GNU dummy primaries, legacy binary keyrings, concatenated multi-block ASCII-armored keyrings, GnuPG 2.1+ `.kbx` keyboxes, `signerIdentities`, optional `verificationTime`, and heap key zeroing. |

All six OS/architecture platforms pass GitHub Actions CI native build, C ABI smoke, real Java FFM tests, and standalone classpath/JPMS packaged-JAR gates on `v0.1.1` ([Run 52723671171](https://github.com/luhuiguo/helm-sdk-java/actions/runs/52723671171)), including minimum **JDK 22** runtime verification on `linux-amd64` packaged JARs. Linux amd64 packaged JARs also passed a 14-phase live Kubernetes acceptance suite against a disposable local k3s `v1.37.4+k3s1` cluster, and Windows amd64 packaged JARs passed a 12-phase live out-of-window Kubernetes `v1.32.9` acceptance suite. Live PostgreSQL SQL storage, newer out-of-window Kubernetes clusters (`1.38+`), and real external registries/repositories remain separate verification gates recorded in [acceptance](docs/acceptance.md).

## Maven dependencies

Maven coordinates (`0.1.1`). The core JAR has **zero runtime transitive dependencies** (~415 KB unshaded) and declares `Automatic-Module-Name: com.luhuiguo.helm`; each native companion declares `Automatic-Module-Name: com.luhuiguo.helm.runtime.<os>.<arch>` to prevent JPMS collisions.

There are **two ways to declare dependencies**:

### Option 1: Core + specific platform classifier(s) (recommended for production)

Smallest image/deployment footprint—bundle only the runtime(s) you deploy to:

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

### Option 2: Convenience aggregate POM (`helm-sdk-java-all`)

Automatically pulls the core JAR plus all six native companion JARs (no duplicate native binaries). Useful for local development or multi-platform desktop/CLI tools:

```xml
<dependency>
  <groupId>com.luhuiguo.helm</groupId>
  <artifactId>helm-sdk-java-all</artifactId>
  <version>0.1.1</version>
  <type>pom</type>
</dependency>
```

| Runtime | Classifier | JPMS module name | Current acceptance (`v0.1.1`) |
| --- | --- | --- | --- |
| Linux x86-64 | `native-linux-amd64` | `com.luhuiguo.helm.runtime.linux.amd64` | CI native, FFM, classpath/JPMS & JDK 22 JAR smoke + live k3s `v1.37.4` |
| Linux ARM64 | `native-linux-arm64` | `com.luhuiguo.helm.runtime.linux.arm64` | CI native, FFM, classpath & JPMS JAR smoke verified |
| Windows x86-64 | `native-windows-amd64` | `com.luhuiguo.helm.runtime.windows.amd64` | CI native, FFM, classpath & JPMS JAR smoke + live K8s `v1.32.9` |
| Windows ARM64 | `native-windows-arm64` | `com.luhuiguo.helm.runtime.windows.arm64` | CI native, FFM, classpath & JPMS JAR smoke verified |
| macOS Intel | `native-darwin-amd64` | `com.luhuiguo.helm.runtime.darwin.amd64` | CI native, FFM, classpath & JPMS JAR smoke verified |
| macOS Apple Silicon | `native-darwin-arm64` | `com.luhuiguo.helm.runtime.darwin.arm64` | CI native, FFM, classpath & JPMS JAR smoke verified |

## Quick start

Every domain client supports **two API call styles**—pick whichever fits each call site:

| Style | Best for | Example pattern |
| --- | --- | --- |
| **Concise lambda / direct `default` overloads** | Everyday calls, quick inline DSL | `helm.charts().template(chart, "demo", "sandbox", req -> req.strict(true))` |
| **Explicit immutable `*Request` builders** | Request reuse, auditability, `CancelToken` cancellation | `var req = TemplateRequest.builder(chart, "demo", "sandbox").strict(true).build();` |

See the [Usage Guide](docs/usage.md) ([中文](docs/usage.zh-CN.md)) for end-to-end examples of both styles across every domain client:

```java
import com.luhuiguo.helm.ChartSource;
import com.luhuiguo.helm.HelmClient;
import com.luhuiguo.helm.chart.ShowSection;
import com.luhuiguo.helm.cluster.ClusterConnection;
import com.luhuiguo.helm.release.GuardrailPolicy;
import com.luhuiguo.helm.release.ReleaseRef;
import java.nio.file.Path;
import java.util.Map;

var helm = HelmClient.load();
var chartDir = Path.of("/absolute/path/to/chart");

// 1. Package once into memory and reuse directly without disk temp-file round-trips
var pkg = helm.charts().packageChart(chartDir, req -> req.sourceDateEpochSeconds(1700000000L));
ChartSource chart = pkg.toChartSource();

// 2. Layered values (YAML + Map + --set) and offline render / lint / show
var rendered = helm.charts().template(chart, "demo", "sandbox", req -> req
    .configureValues(v -> v
        .addYaml("replicaCount: 2\n")
        .values(Map.of("image", Map.of("tag", "1.4.0")))
        .set("service.port", 8080))
    .kubeVersion("v1.36.0")
    .includeCrds(true));

var lint = helm.charts().lint(chart, "sandbox", req -> req.strict(true));
var show = helm.charts().show(chart, ShowSection.ALL);

// 3. Explicit cluster connection + optional compliance guardrails
var conn = ClusterConnection.ofKubeconfig(kubeconfigYaml);
var releases = helm.releases(conn);
var installed = releases.install(ReleaseRef.of("sandbox", "demo"), chart, req -> req
    .configureValues(v -> v.addYaml("replicaCount: 2\n").set("service.port", 8080))
    .guardrails(GuardrailPolicy.strictApplicationProfile()) // optional!
    .configureGuardrails(g -> g.maxResources(20))); // incrementally refines the policy above
```

### Runtime notes

- **JVM flags:** Pass `--enable-native-access=ALL-UNNAMED` on classpath, or `--enable-native-access=com.luhuiguo.helm` on `--module-path`.
- **Packaging layouts:** `HelmClient.load()` supports ordinary companion JARs, Spring Boot nested JARs (`jar:nested:` and `BOOT-INF/lib/`), and verified shaded/uber JARs.
- **Extraction & caching:** On Windows, verified DLLs are cached by SHA-256 under `%LOCALAPPDATA%\helm-sdk-java\cache\<version>\<sha256>\` with NTFS owner-SID ACLs to prevent repeated temp DLL leaks. On hardened Linux containers with `noexec` `/tmp`, configure a writable executable directory via `HelmLoadOptions.builder().extractDirectory(path)` or `-Dhelm.sdk.native.extractDir=/path`.
- **Virtual threads & cancellation:** To avoid pinning virtual-thread carriers during native network I/O, configure `HelmLoadOptions.builder().nativeCallExecutor(platformExecutor)`. Pass a `CancelToken` to cooperatively cancel in-flight native calls via `helm_sdk_cancel`.
- **Kubernetes compatibility (warn-only by default):** Helm v4.3.3's official tested Kubernetes window is **1.34–1.37**, used as a diagnostic reference rather than a hard connection gate. Operations against older or newer clusters (e.g. 1.24–1.33 or 1.38+) proceed by default and return non-blocking diagnostics in `ClusterVersionInfo` (`compatibilityWarning()`, `serverWarnings()` captured from Kubernetes API `Warning` headers, and `allWarnings()`). For older clusters, callers may set `disableOpenApiValidation(true)` (< 1.27) or `serverSideApply(false)` / `ServerSideApplyMode.FALSE` (< 1.22). Hard version-window rejection only occurs when explicitly opted in via `GuardrailPolicy.builder().requireSupportedKubeVersion(true)` (not enabled by default, including in `strictApplicationProfile()`), or when a chart itself declares an incompatible `Chart.yaml` `kubeVersion` constraint.
- **Error handling:** Failures throw `HelmException` carrying typed `HelmErrorCode`, optional `MutationOutcome` (`NOT_ATTEMPTED` / `INDETERMINATE`), optional HTTP status and Kubernetes `StatusReason`, and safe non-sensitive diagnostic `details()`.

## Development

- Toolchains: Java 22+ (development JDK 27), Maven 3.10.3, Go 1.27.5, matching C compiler, Python 3.11+. See `mise.toml` and `mise tasks`.
- `mise run quality` runs Python script tests, SPDX checks, Go formatting/module verification/tests/vet, and Maven `verify` (unit tests, core JAR packaging, Spotless, Checkstyle, SpotBugs).
- Build and verify the current host native library with `sh scripts/build-native.sh` (or `scripts/build-native.ps1 -CompilerPath <gcc.exe>`), stage with `python scripts/prepare-native-artifacts.py --platform <os>-<arch>`, and run real FFM verification with `mvn clean verify -Pnative-local -Dhelm.sdk.native.platform=<os>-<arch> -Dhelm.sdk.native.library=<abs-path>`.

## License

Apache-2.0. Authored source carries `SPDX-License-Identifier: Apache-2.0`. Companion classifier JARs bundle third-party native Go module and C runtime notices (`META-INF/THIRD-PARTY-NOTICES.txt` and `META-INF/dependency-metadata.json`).
