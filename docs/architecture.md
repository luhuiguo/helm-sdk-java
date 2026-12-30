# Architecture

## Principles

Helm SDK Java is a general-purpose Java 22+ library that delegates Helm chart, release, repository, OCI, dependency, and provenance semantics to the pinned official Helm v4 Go SDK (`helm.sh/helm/v4` v4.3.3) through the stable Foreign Function & Memory (FFM) API. It does not invoke a Helm CLI subprocess, use JNA, or download native binaries at runtime.

The architecture cleanly separates two layers:

1. **General-purpose Helm SDK Core:** Exposes official Helm v4 behavior across modular Java subpackages (`com.luhuiguo.helm`, `.chart`, `.cluster`, `.release`, `.repository`, `.oci`, `.dependency`, `.provenance`) covering **46 named protocol operations** without arbitrary resource-kind or field allowlists. Supports in-memory `.tgz` `ChartSource` byte arrays, layered `ValuesInput` (incl. `addYamlFile`, `setFile`, typed overrides, and root `--set-json` objects), structured `ChartMetadata` in `show`, `template` `skipTests` and glob `showOnly`, declarative in-process `PostRenderer` (`COMBINED`/`SEPARATE`/`NO_HOOKS`), `createChart` scaffolding, cluster-aware read-only `lookup` rendering, explicit `ClusterConnection` (Bearer, mTLS, Basic, explicit kubeconfig YAML/path, `ClusterImpersonation`, path-prefixed API servers, proxy, `SECRET`/`CONFIGMAP`/`SQL` storage drivers), full lifecycle operations (`install` incl. `replace`/`generateName`/`nameTemplate`/`fieldManager`/dry-run `hideSecret`/`notes`, `upgrade` incl. `installIfMissing` with `keepHistory` reinstall/`fieldManager`/dry-run `hideSecret`/`notes`, `rollback` incl. `fieldManager`, `uninstall`, `testRelease`), `getMetadata`, full-workload `kstatus` `readiness`, `diffRevisions`, read-only previews and plan-pinned Server-Side Apply (with full option passthrough and `rollbackOnFailure`/`cleanupOnFail`/`notes`), classic HTTP(S) repositories (incl. mTLS, `insecureSkipVerify`, offline `generateRepositoryIndex`, `.prov` fetch, `pullAndVerify`), OCI registries (incl. mTLS, `insecureSkipVerify`, chart OCI annotations + `creationTime`, blob redirects, provenance layers, `pullAndVerify`, generic OCI 1.1 artifacts with `subjectDigest`/tagless referrers, and `listOciReferrers` with automatic tag-schema fallback), offline & controlled-online dependency builds/updates (classic, `oci://`, and `file://` local subcharts), and OpenPGP `verify`/`sign`/`packageAndSign` (including signing subkeys, multi-block ASCII-armored keyrings, `.kbx` keyboxes, and `signerIdentities`).
2. **Optional Composable Guardrail Layer (`GuardrailPolicy`):** Enterprise callers can attach an optional `GuardrailPolicy` (custom or presets such as `GuardrailPolicy.namedConfigMapsOnly()` / `strictApplicationProfile()`) to enforce allowed kinds, resource count limits, same-resource-set updates, Service exposure restrictions, hook/CRD restrictions, forbidden annotation/label key patterns (`forbiddenAnnotationKeys` / `forbiddenLabelKeys`, exact or `prefix/*`, enforced on both rendered manifests and existing live cluster objects), optimistic revision/manifest pins, and opt-in Kubernetes version-window gating (`requireSupportedKubeVersion`, disabled by default so older/newer clusters warn via `ClusterVersionInfo` rather than hard-failing) without restricting general SDK users.

Application-level approval workflows, audit logging, identity federation, single-writer serialization, and durable reconciliation remain the embedding application's responsibility.

## C ABI v1

The versioned C ABI (`native/include/helm_sdk.h`, `helm_sdk_abi_version() == 1`) exports exactly five symbols (enforced on Linux via the ELF linker version script `native/helm_sdk.version`):

- `int32_t helm_sdk_abi_version(void)` — returns `1`, verified before the first downcall.
- `char *helm_sdk_call(const char *request_json, size_t request_len)` — executes one single-pass UTF-8 JSON envelope (`{"operation", "callId", "request"}`) up to 16 MiB and returns a Go-allocated, NUL-terminated UTF-8 JSON response.
- `int32_t helm_sdk_cancel(uint64_t call_id)` — cooperatively cancels an active in-flight Go `context.Context` associated with `call_id`.
- `size_t helm_sdk_response_length(const char *response)` — returns the exact UTF-8 byte length excluding the trailing NUL.
- `void helm_sdk_free(char *response)` — releases the native response buffer; Java guarantees calling it exactly once on all paths.

### Memory, Concurrency, and Diagnostics

- **Buffer zeroing:** Java zeroes both the transient serialized UTF-8 request `byte[]` and the confined off-heap `MemorySegment` in `finally` blocks after every downcall. Native OpenPGP signing zeroes decrypted private keys and passphrases in `defer` blocks.
- **Process-scoped lifetime:** The shared Go runtime is loaded in `Arena.global()` and never unloaded while Go threads may exist. Callers using Java virtual threads can configure a platform-thread `Executor` via `HelmLoadOptions.Builder#nativeCallExecutor(Executor)` to prevent carrier-thread pinning during native network I/O.
- **Structured safe diagnostics:** Native Go `log`, `slog`, and `klog` loggers are silenced inside the shared runtime so raw chart values, Secrets, tokens, or private keys never leak to stdout/stderr. `HelmException` exposes typed `HelmErrorCode`, optional `MutationOutcome` (`NOT_ATTEMPTED` / `INDETERMINATE`), HTTP status, Kubernetes `StatusReason`, and sanitized non-sensitive diagnostic details (such as template file/line or sanitized lint rule explanations).

## Packaging and Module Compatibility

- **Zero-dependency core JAR:** The FFM wire protocol uses an internal, strict RFC 8259 JSON parser/serializer (`com.luhuiguo.helm.internal.JsonCodec`), eliminating third-party JSON dependencies and shading overhead so consumers have zero runtime transitive dependencies and a compact ~415 KB core JAR.
- **JPMS compatibility:** Core declares `Automatic-Module-Name: com.luhuiguo.helm`; each platform companion declares a distinct `Automatic-Module-Name: com.luhuiguo.helm.runtime.<os>.<arch>` to prevent split-package or module-name collisions on `--module-path`.
- **Runtime loading:** `HelmClient.load()` verifies exact single local JAR origin, coordinate/version/classifier markers, and SHA-256 checksums across ordinary companion JARs, Spring Boot nested JARs (`jar:nested:` and `BOOT-INF/lib/`), and verified shaded/uber JARs. On Windows, verified DLLs are stored in a content-addressed owner-SID ACL cache (`%LOCALAPPDATA%\helm-sdk-java\cache\<version>\<sha256>\helm_sdk.dll`) to eliminate repeated temporary DLL leaks. On Linux/macOS, libraries extract to a private `0700` directory (configurable via `HelmLoadOptions` or `-Dhelm.sdk.native.extractDir` for `noexec` `/tmp`) and unlink immediately after `dlopen`.

## Verification Boundaries

Windows amd64 and Linux amd64 native builds, C ABI smoke tests, real FFM integration tests, and standalone classpath + JPMS packaged-JAR smoke tests pass against local synthetic HTTP/HTTPS/OCI/Kubernetes fixtures; Linux amd64 packaged JARs passed a 14-phase live Kubernetes acceptance run against a disposable local k3s `v1.37.4+k3s1` cluster, and Windows amd64 packaged JARs passed a 12-phase live out-of-window Kubernetes `v1.32.9` acceptance run. Live PostgreSQL SQL storage, newer out-of-window Kubernetes clusters (`1.38+`), real external registries, the other four OS/architecture runners (`linux-arm64`, `windows-arm64`, `darwin-amd64`, `darwin-arm64`), and minimum JDK 22 runtime execution remain separate acceptance gates tracked in [acceptance](acceptance.md).
