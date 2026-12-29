# Helm SDK Java

General-purpose Java 22+ bindings for the official [Helm Go SDK](https://helm.sh/docs/sdk/gosdk/) (`helm.sh/helm/v4` **v4.3.3**) via the stable Foreign Function & Memory (FFM) API. Zero runtime dependencies (internal Jackson 3 is shaded and relocated), no Helm CLI subprocess, no JNA, and no runtime binary downloads.

[中文说明](README.zh-CN.md) · [Architecture](docs/architecture.md) · [Capability coverage](docs/helm-go-sdk-coverage.md) · [Acceptance](docs/acceptance.md) · [Publishing](docs/publishing.md)

**Pre-release candidate:** `0.1.0-SNAPSHOT`, not yet published. Exposes **45 named protocol operations** over C ABI v1 (`helm_sdk_abi_version() == 1`) organized into focused modular subpackages, combining a general-purpose Helm v4 SDK core with an optional composable `GuardrailPolicy` layer.

## Capability summary

| Domain client | Highlights |
| --- | --- |
| `helm.charts()` | `show`, `template`, `packageChart`, `lint`, `coalesceValues`, `validateValues`, `createChart` (`helm create` / `--starter`); supports unpacked directories, `.tgz` paths, and in-memory `.tgz` byte arrays (`ChartSource.fromPackage(...)`); layered `ValuesInput` (YAML + `Map` + `--set`/`--set-string`/`--set-json`/`--set-literal`); declarative in-process `PostRenderer` (`COMBINED`/`SEPARATE`/`NO_HOOKS`); `strict`, `enableDns`, `subNotes`, optional read-only cluster `lookup` rendering; `lint` with `withSubcharts` & `skipSchemaValidation`; sanitized actionable lint & template file/line diagnostics. |
| `helm.clusterCapabilities(...)` & `helm.releases(conn)` | Explicit `ClusterConnection` (Bearer, mTLS client cert, Basic auth, explicit kubeconfig YAML/path with exec disabled, path-prefixed API servers, proxy, `ClusterImpersonation`, `SECRET`/`CONFIGMAP`/`SQL` storage drivers); `list`, `history`, `get`, `getMetadata`, `getValues`, `getContent`, `status`, full-workload `kstatus` `readiness`, `diffRevisions`; general `install` (incl. `replace`, `generateName`, `nameTemplate`, `postRenderer`), `upgrade` (incl. `installIfMissing`, `postRenderer`), `rollback`, `uninstall`, `test` (with optional log capture); read-only previews (`OFFLINE_RENDER`, `HELM_CLUSTER_PREVIEW`, `SERVER_DRY_RUN`); generation-pinned Server-Side Apply preview & upgrade; optional composable `GuardrailPolicy`. |
| `helm.repositories(conn)` & `helm.generateRepositoryIndex(...)` | Classic HTTP(S) `search`, `resolve`, `pull` (with optional `.prov` fetch), one-step `pullAndVerify`, and offline `generateRepositoryIndex` (`helm repo index` / incremental `--merge`); gzipped `index.yaml` up to 16 MiB / 100k versions; controlled 3xx redirects stripping cross-origin `Authorization`; explicit CA & integrity pins. |
| `helm.oci(conn)` | Isolated ORAS client (zero ambient Docker/Helm creds); `listTags`, `resolve`, `pull` (returns attached `.prov` bytes), `push` (create-only or `allowTagOverwrite`, optional provenance layer), one-step `pullAndVerify`, and generic OCI 1.1 artifacts (`pullArtifact`/`pushArtifact` for SBOMs/attestations); GCR/GAR `/v2/token` realm and blob redirects. |
| `helm.dependencies()` | `list`, `buildLocked`, and `update` supporting zero-network offline assembly (classic, `oci://`, and `file://` local subchart directories) as well as controlled online resolution via explicit per-repository `RepositoryConnection` / `OciRegistryConnection` bindings (zero ambient config). |
| `helm.provenance()` | Explicit OpenPGP `verify`, `sign`, and in-memory one-step `packageAndSign` supporting primary signing keys, Certify-only primaries with Signing subkeys, offline GNU dummy primaries, multi-cert keyrings, optional `verificationTime`, and heap key zeroing. |

Windows amd64 and Linux amd64 pass native, C ABI, FFM, and standalone classpath/JPMS packaged-JAR gates against local synthetic fixtures, and Linux amd64 packaged JARs also passed a 12-phase live Kubernetes acceptance suite against a disposable local k3s `v1.37.4+k3s1` cluster. Live PostgreSQL SQL storage, out-of-window Kubernetes versions, real external registries/repositories, the remaining four OS/architecture CI platforms, and minimum JDK 22 runtime execution remain separate verification gates recorded in [acceptance](docs/acceptance.md).

## Maven dependencies

Planned release coordinates (`0.1.0` illustrative until published). The core JAR has **zero runtime transitive dependencies** and declares `Automatic-Module-Name: com.luhuiguo.helm`; each native companion declares `Automatic-Module-Name: com.luhuiguo.helm.runtime.<os>.<arch>` to prevent JPMS collisions.

```xml
<dependency>
  <groupId>com.luhuiguo.helm</groupId>
  <artifactId>helm-sdk-java</artifactId>
  <version>0.1.0</version>
</dependency>
<dependency>
  <groupId>com.luhuiguo.helm</groupId>
  <artifactId>helm-sdk-java</artifactId>
  <version>0.1.0</version>
  <classifier>native-linux-amd64</classifier>
</dependency>
```

| Runtime | Classifier | JPMS module name | Current acceptance |
| --- | --- | --- | --- |
| Linux x86-64 | `native-linux-amd64` | `com.luhuiguo.helm.runtime.linux.amd64` | Native, FFM, classpath & JPMS JAR smoke verified |
| Linux ARM64 | `native-linux-arm64` | `com.luhuiguo.helm.runtime.linux.arm64` | Mapping only; native CI pending |
| Windows x86-64 | `native-windows-amd64` | `com.luhuiguo.helm.runtime.windows.amd64` | Native, FFM, classpath & JPMS JAR smoke verified |
| Windows ARM64 | `native-windows-arm64` | `com.luhuiguo.helm.runtime.windows.arm64` | Mapping only; native CI pending |
| macOS Intel | `native-darwin-amd64` | `com.luhuiguo.helm.runtime.darwin.amd64` | Mapping only; native CI pending |
| macOS Apple Silicon | `native-darwin-arm64` | `com.luhuiguo.helm.runtime.darwin.arm64` | Mapping only; native CI pending |

## Quick start

```java
import com.luhuiguo.helm.ChartSource;
import com.luhuiguo.helm.HelmClient;
import com.luhuiguo.helm.HelmLoadOptions;
import com.luhuiguo.helm.ValuesInput;
import com.luhuiguo.helm.chart.LintRequest;
import com.luhuiguo.helm.chart.PackageRequest;
import com.luhuiguo.helm.chart.ShowRequest;
import com.luhuiguo.helm.chart.ShowSection;
import com.luhuiguo.helm.chart.TemplateRequest;
import com.luhuiguo.helm.cluster.ClusterConnection;
import com.luhuiguo.helm.release.GuardrailPolicy;
import com.luhuiguo.helm.release.InstallRequest;
import com.luhuiguo.helm.release.ReleaseRef;
import java.nio.file.Path;
import java.util.Map;

var helm = HelmClient.load();
var chartDir = Path.of("/absolute/path/to/chart");

// 1. Package once into memory and reuse directly without disk temp-file round-trips
var pkg = helm.charts().packageChart(
    PackageRequest.builder(chartDir).sourceDateEpochSeconds(1700000000L).build());
ChartSource chart = ChartSource.fromPackage(pkg);

// 2. Layered values (YAML + Map + --set) and offline render
var values = ValuesInput.builder()
    .addYaml("replicaCount: 2\n")
    .values(Map.of("image", Map.of("tag", "1.4.0")))
    .set("service.port=8080")
    .build();
var rendered = helm.charts().template(
    TemplateRequest.builder(chart, "demo", "sandbox")
        .values(values)
        .kubeVersion("v1.36.0")
        .includeCrds(true)
        .build());

var lint = helm.charts().lint(LintRequest.builder(chart, "sandbox").strict(true).build());
var show = helm.charts().show(ShowRequest.of(chart, ShowSection.ALL));

// 3. Explicit cluster connection + optional compliance guardrails
var conn = ClusterConnection.fromKubeconfig(kubeconfigYaml).build();
var installed = helm.releases(conn).install(
    InstallRequest.builder(ReleaseRef.of("sandbox", "demo"), chart)
        .values(values)
        .guardrails(GuardrailPolicy.strictApplicationProfile()) // optional!
        .build());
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
- `mise run quality` runs Python script tests, SPDX checks, Go formatting/module verification/tests/vet, and Maven `verify` (unit tests, shaded core JAR, Spotless, Checkstyle, SpotBugs).
- Build and verify the current host native library with `sh scripts/build-native.sh` (or `scripts/build-native.ps1 -CompilerPath <gcc.exe>`), stage with `python scripts/prepare-native-artifacts.py --platform <os>-<arch>`, and run real FFM verification with `mvn clean verify -Pnative-local -Dhelm.sdk.native.platform=<os>-<arch> -Dhelm.sdk.native.library=<abs-path>`.

## License

Apache-2.0. Authored source carries `SPDX-License-Identifier: Apache-2.0`. Companion classifier JARs bundle third-party native Go module and C runtime notices (`META-INF/THIRD-PARTY-NOTICES.txt` and `META-INF/dependency-metadata.json`).
