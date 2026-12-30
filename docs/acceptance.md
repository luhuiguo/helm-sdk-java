# Quality and Acceptance Ledger

This ledger tracks verified build, native ABI, FFM, packaged-JAR, and live-cluster acceptance evidence for **`0.1.1`** (`helm.sh/helm/v4` **v4.3.3**, C ABI v1 `helm_sdk_abi_version() == 1`, **46 named protocol operations**, zero-dependency core JAR using internal RFC 8259 `JsonCodec`). It strictly separates locally verified artifacts, live-cluster checks, CI matrix results, and remaining pending release gates.

## Latest `0.1.1` Local Verification (2026-12-30 · Local Working Tree)

Following the `0.1.1` enhancements (OCI chart annotations + `creationTime`, preview/SSA option passthrough + `rollbackOnFailure`/`cleanupOnFail`, `GuardrailPolicy` `forbiddenAnnotationKeys`/`forbiddenLabelKeys` on rendered and live objects, `installIfMissing` reinstalling `keepHistory` `UNINSTALLED` releases, exact `PENDING_*` list bitmasks, explicit `WaitOptions`, OpenPGP multi-block armored keyrings + `.kbx` keyboxes + `signerIdentities`, OCI 1.1 `subjectDigest` referrers + `listOciReferrers` with tag-schema fallback, classic repo & OCI mTLS + `insecureSkipVerify`, `fieldManager`/`hideSecret`/`notes`/`skipTests`/glob `showOnly`/root `--set-json`, structured `ChartMetadata`, `ValuesInput` file/typed helpers, consistent `CancelToken` overloads, ergonomic Option B client/builder API with `UnaryOperator` callbacks and order-preserving `toBuilder()`, strict `mockcluster` CI/release enforcement, full static-review hardening across Go/Java/FFM/HTTP2/kubeconfig `proxy-url`/PostRenderer int64 precision/`getReleaseValues` wire deduplication/ProtonMail `go-crypto` key scrubbing, and zero-dependency internal RFC 8259 `JsonCodec` replacing shaded Jackson 3):

- **Python tooling & source hygiene:** `unittest discover` **25/25 passed** (incl. `test_verify_native.py` ensuring `NativeHelmIntegrationTest` is required and counted separately from stub suites); SPDX license check verified **41/41** owned non-Java files; Go format check verified **23/23** authored Go files; `git diff --check` clean.
- **Go SDK (`native/sdk`):** `go mod verify` passed; `go test -count=1 -mod=readonly ./...` (organized by domain across `sdk_charts_test.go`, `sdk_cluster_test.go`, `sdk_guardrails_test.go`, `sdk_distribution_test.go`, `sdk_extensions_test.go`, and `scratch_windows_test.go`, covering all `0.1.1` features and regression cases: layered explicit-`null` preservation via `loader.MergeMaps`, official Helm `--set-json` → `--set` → `--set-string` → `--set-file` → `--set-literal` precedence, `template` coalesced schema validation and `skipSchemaValidation`, guarded `replace`/`takeOwnership`/SSA preflight parity, Helm v4 `RELEASE_ALREADY_EXISTS` classification, 5 MiB `getReleaseValues` wire deduplication, `previewRollback` `targetRev < 1`, guarded `uninstall(ignoreNotFound=true)`, single-GET Deployment readiness, kubeconfig `proxy-url`, PostRenderer `int64 > 2^53` precision / passthrough / non-map error, query-preserving `.prov` URLs, OCI >1 MiB provenance `INPUT_LIMIT` / duplicate layers / tag validation / `listOciTags` bounds, dependency error-code passthrough / alias listing, `FAILED`-over-`DEPLOYED` upgrade baseline resolution, post-preview SSA TOCTOU, `rollbackOnFailure` candidate manifest/hook/live-hook preflight, `STORE_ONLY_TEST_HOOKS` / phase-scoped live hook preview-execution parity, effective hook-disable binding in SSA `planSha256`, and ProtonMail `go-crypto` ECDSA/EdDSA/Ed25519/Ed448 key scrubbing) and `go vet -mod=readonly ./...` passed.
- **Windows amd64 native build, C ABI v1, real FFM & standalone JAR gates (post-review rebuild):**
  - Toolchain: Go 1.27.5, pinned SHA-256-verified isolated w64devkit v2.9.1 (GCC 16.2.0 / MinGW-w64 14.0.0), Maven 3.10.3, JDK 27 (`javac --release 22`).
  - `helm_sdk.dll` (`61,779,456` B, linked `kernel32.dll`, `msvcrt.dll`) SHA-256: `92ca6973d081a8ee530a63d29cf32242b331ace49c37386c46b9517d115ecad2`; per-platform notices regenerated (120 Go modules, 99 distinct notice texts).
  - Direct C ABI v1 smoke (`native/testdata/abi_smoke.py` + `mockcluster.exe`): passed.
  - `mvn clean verify javadoc:jar -Pnative-local` with real `helm_sdk.dll`, `-Dhelm.sdk.mockcluster=.../mockcluster.exe`, and `-Dhelm.sdk.require.mockcluster=true`: **48/48 tests passed, 0 skipped** (`NativeHelmIntegrationTest` 13/13 — verified separately from 5 native ownership/stub tests by `scripts/verify-native.py ffm windows amd64`; `ErgonomicApiTest` 9/9 covering 74 client default-method exception proxies, 35 `UnaryOperator` null/identity guards, 18 negative `javac --release 22` compile fixtures, and live Markdown snippet compilation for `README.md`, `README.zh-CN.md`, and `docs/usage.md`; `ProtocolAndModelTest` 13/13 incl. cycle/depth guards, DAG subtree reuse, legacy `0.1.0` value encoding parity, connection URI validation, SHA-256 guardrail checks, `PostRenderer.imageRegistryPrefix("")` normalization, and wire `valuesJson`-omitted compatibility; `NativeOwnershipTest` 5/5 incl. `invokeFree` suppressed-exception preservation; `CompanionAndCacheTest` 4/4; `JsonCodecTest` 4/4 incl. strict ASCII `\uXXXX` hex digits, legacy `AtomicLong`/`byte[]`/`char[]` encoding, unknown `Number` rejection, and cycle guards); Spotless clean (185 Java + 2 POM), Checkstyle 0 violations, SpotBugs 0 bugs, Javadoc 0 errors.
  - Fresh packaged `0.1.1` verification artifacts (verified via `scripts/prepare-native-artifacts.py --platform windows-amd64 --verify-jars`; local verification hashes, not signed Central release assets):
    - `helm-sdk-java-0.1.1.jar`: **`425,050` B (`415.1 KB`)** (down 86.8% from `3.22 MB` shaded core in `0.1.0`; verified zero native binaries and zero Jackson/shaded classes), SHA-256 `d11a17612c8a3f12de2af7249575df032a19415549c0002a47e5ea527f2248f3`
    - `helm-sdk-java-0.1.1-native-windows-amd64.jar`: `18,906,421` B (`18.03 MB`), SHA-256 `d23667f93ab75dafbe22d056cb1faa8563982cf70b19d067855faf1d4985711d`
    - Standalone `BundledJarSmoke`: passed on both classpath (`helm=v4.3.3, abi=1, ops=46, module=null`) and JPMS `--module-path` (`helm=v4.3.3, abi=1, ops=46, module=com.luhuiguo.helm`).
  - **12-phase live out-of-window Kubernetes `0.1.1` acceptance on Windows amd64 (Kubernetes `v1.32.9`, namespace-scoped RBAC; executed on pre-review `0.1.1` packaged JARs `420,105` B / `18,897,923` B):** Compiled standalone acceptance client with `javac --release 22` against **only** `helm-sdk-java-0.1.1.jar` and executed on JPMS `--module-path` (`module=com.luhuiguo.helm`, `helm=v4.3.3`, `abi=1`, `ops=46`, zero `target/classes`, zero external runtime dependencies, zero container image pulls, namespace-only RBAC without `createNamespace`) against an explicitly authorized remote Kubernetes `v1.32.9` cluster (older than Helm 4.3.x's tested 1.34–1.37 window). **Passed 12/12 phases (Phases 0–11):**
    - Phase 0–3: JPMS Windows amd64 identity; `clusterCapabilities` reporting `v1.32.9`, `OUTSIDE_SUPPORTED_RANGE` (`isWithinSupportedRange=false`), 172 API versions, and non-blocking `compatibilityWarning`; hard rejection with `INCOMPATIBLE_KUBERNETES_VERSION` / `NOT_ATTEMPTED` and zero writes when `GuardrailPolicy.requireSupportedKubeVersion(true)` is enabled; rendered `forbiddenAnnotationKeys` zero-write rejection (`POLICY_VIOLATION` / `NOT_ATTEMPTED`).
    - Phase 4–6: `CLIENT` dry-run `install(hideSecret=true)` + `notes` and live `SERVER_DRY_RUN` admission preview propagating `OUTSIDE_SUPPORTED_RANGE`; live warn-only `install` (rev 1, `WATCHER`, `fieldManager` verified via `kubectl --show-managed-fields`, `NO_HOOKS` `PostRenderer` with label + JSON Patch, `strictApplicationProfile`, `notes`); online `{{ lookup }}` reading live JSON-patched `ConfigMap`, ergonomic reads, exact `PENDING_*` filter, `NO_HOOKS` preservation, `status=COMPLETE`, and `kstatus` `readiness` (`allReady=true`, 0-replica `Deployment=SCALED_TO_ZERO`).
    - Phase 7–9: `0.1.1` live-object `forbiddenAnnotationKeys` pre-write upgrade rejection (`POLICY_VIOLATION` / `NOT_ATTEMPTED`, rev stayed 1); `previewUpgrade`, live `upgrade` (rev 2, `notes`), structured `diffRevisions`; generation-pinned SSA on `v1.32.9` (`CONFLICT` HTTP 409 for foreign `fieldManager`, out-of-band Deployment `spec` patch triggering `PLAN_STALE` / `NOT_ATTEMPTED`, re-preview + forced `upgradeServerSide` with `rollbackOnFailure` + `cleanupOnFail` + `notes`, rev 3, SSA `fieldManager` verified in live `managedFields`).
    - Phase 10–11: Live `rollback` with custom `fieldManager` + `forceConflicts(true)` (rev 4, verified in live `managedFields`), `uninstall(keepHistory=true)` → `UNINSTALLED`, `0.1.1` `upgrade(installIfMissing=true)` reinstalling `keepHistory` `UNINSTALLED` release to rev 5 (`DEPLOYED`), final `uninstall`; `StorageDriver.CONFIGMAP` + Sprig `nameTemplate`; live `ClusterImpersonation` RBAC rejection (`CLUSTER_FORBIDDEN`, HTTP 403); verified zero leftover synthetic releases/resources and pre-existing namespace releases untouched.
- **Isolated WSL `linux-amd64` CI-layout, packaged-JAR & 14-phase live Kubernetes `0.1.1` acceptance (post-review rebuild):**
  - Toolchain: Go 1.27.5, Ubuntu GCC, Maven 3.10.3, JDK 27 (`javac --release 22`).
  - Clean CI layout verification (fresh `libhelm_sdk.so` linked `libc.so.6` + `mockcluster.exe` only): C ABI v1 smoke passed; `mvn clean verify javadoc:jar -Pnative-local` passed **45/45 tests, 0 skipped**; `scripts/verify-native.py ffm linux amd64` passed (**17 real FFM tests** across 2 reports); Spotless/Checkstyle/SpotBugs/Javadoc clean; `BundledJarSmoke` passed on both classpath and JPMS `--module-path`.
  - Fresh packaged `0.1.1` verification artifacts (verified via `scripts/prepare-native-artifacts.py --platform linux-amd64 --verify-jars`, 118 Go modules / 94 distinct notices; local verification hashes, not signed Central release assets):
    - `libhelm_sdk.so`: `74,019,824` B, SHA-256 `d5d41b0c90dff255d26f9236b81bcdf7892cf9b10343c313667e840c63416e53` (live k3s build) / `312045db7c008179e10907d190808664b4ff600ceef754b5b25fcd1c4a1bf67d` (CI gate build)
    - `helm-sdk-java-0.1.1.jar`: `423,033` B, SHA-256 `afa60e837f2d221aba1ccc90822dd5fb248231d1942062b3e655fb8f669d387f` (byte-identical across both Linux runs)
    - `helm-sdk-java-0.1.1-native-linux-amd64.jar`: `22,136,555` B, SHA-256 `2c1e85331cf51f768d1ae07bee380a1e735bf3c060a8c16704f336b502ca8e2d` (live k3s run) / `22,136,539` B, SHA-256 `d9c69368d94463a4b9cfc7ca1d976d81c1f35e77fe21ca6e8a05a7a8c431567a` (CI gate run)
  - **14-phase live Kubernetes `0.1.1` acceptance on disposable local WSL `k3s v1.37.4+k3s1` (`containerd://2.3.8-k3s1`, post-review):** Compiled standalone acceptance client with `javac --release 22` against **only** `helm-sdk-java-0.1.1.jar` and executed on JPMS `--module-path` (`module=com.luhuiguo.helm`, `helm=v4.3.3`, `abi=1`, `ops=46`, zero `target/classes`, zero external runtime dependencies, with HTTP/2 transport, wire-deduplicated `getValues`, and single-GET Deployment readiness). **Passed 14/14 phases (Phases 0–13):**
    - Phase 0–2: JPMS identity, live `clusterCapabilities` (`v1.37.4+k3s1`, `WITHIN_SUPPORTED_RANGE`, 151 API versions), `packageChart`, structured `ChartMetadata`, strict `lint`, layered `ValuesInput` (`addYamlFile`, `setFile`, root `--set-json`, 2-arg escaped `set`), `skipTests`, and glob `showOnly`.
    - Phase 3–4: `GuardrailPolicy.strictApplicationProfile()` + `configureGuardrails(forbiddenAnnotationKeys)` zero-write pre-create rejection (verified blocked namespace was never created); CLIENT dry-run `install` with `hideSecret(true)` + `notes`; offline `previewInstall` with `hideSecret(true)`.
    - Phase 5–7: Live ergonomic `install` (`createNamespace`, `WaitStrategy.WATCHER`, custom `fieldManager=helm-sdk-011-k3s` verified in live `kubectl --show-managed-fields`, `NO_HOOKS` `PostRenderer` with label + JSON Patch, `strictApplicationProfile` + `configureGuardrails`, `notes`); online cluster `{{ lookup }}` reading the live JSON-patched `ConfigMap`; ergonomic `listInNamespace`, exact `PENDING_*` filter, `history`, `get`, `getMetadata`, `getValues`, `getContent(HOOKS)` verifying `NO_HOOKS` preservation, `status` (`COMPLETE`), `kstatus` `readiness` (`allReady=true`, `Deployment=AVAILABLE`); live `test(captureLogs=true)` Pod (`busybox:1.37.0`) passing with captured logs.
    - Phase 8–10: `0.1.1` live-object `forbiddenAnnotationKeys` blocking upgrade pre-write (`POLICY_VIOLATION`/`NOT_ATTEMPTED`, rev stayed 1) after out-of-band `kubectl annotate`; `previewUpgrade`, live `upgrade` (rev 2, `notes`), structured `diffRevisions`; generation-pinned SSA `previewServerSideUpgrade` returning live HTTP 409 `CONFLICT` for foreign `fieldManager`, out-of-band Deployment `spec` patch triggering `PLAN_STALE`/`NOT_ATTEMPTED`, re-preview + forced `upgradeServerSide` (`rollbackOnFailure`, `cleanupOnFail`, `notes`, rev 3) with `ssa-011-mgr` verified in live `managedFields`.
    - Phase 11–13: Live `rollback` with custom `fieldManager=helm-sdk-011-rb` + `forceConflicts(true)` (rev 4, verified in live `managedFields`), `uninstall(keepHistory=true)` → `UNINSTALLED`, `0.1.1` `upgrade(installIfMissing=true)` reinstalling the `keepHistory` `UNINSTALLED` release to rev 5 (`DEPLOYED`), final `uninstall`; `StorageDriver.CONFIGMAP` + Sprig `nameTemplate` (`cm-011-k3s-demo`); live `ClusterImpersonation` RBAC rejection (`CLUSTER_FORBIDDEN`, HTTP 403); disposable namespace deleted cleanly and all 6 pre-existing namespaces verified 100% unchanged.
- **`v0.1.1` Release & Six-Platform CI Status (2026-12-30 · Tag `v0.1.1` / `ec95a0d867935c0b23c8d97235f788819c6a29b4`):**
  - **GitHub Actions CI ([Run 52723671171](https://github.com/luhuiguo/helm-sdk-java/actions/runs/52723671171)):** **6/6 platforms passed** (`linux-amd64` incl. JDK 22 packaged-JAR runtime smoke, `linux-arm64`, `windows-amd64`, `windows-arm64`, `darwin-amd64`, `darwin-arm64`).
  - **Maven Central publication:** Core + sources + javadoc + all 6 native classifiers ([Release Run 52762630893](https://github.com/luhuiguo/helm-sdk-java/actions/runs/52762630893)) and `helm-sdk-java-all:0.1.1` ([Run 52775348297](https://github.com/luhuiguo/helm-sdk-java/actions/runs/52775348297)) are published and live (HTTP 200) on `repo1.maven.org`.
  - **Still pending outside release gate:** live PostgreSQL SQL storage, newer out-of-window Kubernetes clusters (`1.38+`), and real external classic/OCI registries.

## Prior `0.1.0` Post-Fix Verification (2026-12-29 · Commit `c96bf5f`)

Following the four-round code review fixes (guardrail write-order enforcement via `guardrailPostRenderer` + `guardedStorageDriver`, `NO_HOOKS` hook validation without transforming hooks, `requireHelmOwnership`, per-request SSA `fieldManager`, stable `CREATE` SSA plan pins, `installIfMissing` restricted to `driver.ErrReleaseNotFound`, OCI overwrite check restricted to `errdef.ErrNotFound`, diagnostic value redaction, bounded TTL `pendingCancels`, SQL cache fail-closed, OCI metadata bounds, and `.gitattributes` LF checkout enforcement):

- **GitHub Actions CI matrix ([Run 52548758521](https://github.com/luhuiguo/helm-sdk-java/actions/runs/52548758521)):** **5/6 platforms passed** with full native builds, C ABI smoke, Java FFM tests, and standalone classpath + JPMS packaged-JAR smoke:
  - `linux-amd64` (`1m39s`, including minimum supported **JDK 22** runtime verification on exact packaged JARs)
  - `linux-arm64` (`1m22s`)
  - `windows-amd64` (`9m2s`)
  - `windows-arm64` (`9m7s`)
  - `darwin-amd64` (`5m9s`)
  - `darwin-arm64`: pending (GitHub-hosted `macos-15` runner capacity timeout after 15m; no code or test failure)
- **Local WSL `linux-amd64` build & FFM verification:** Go 1.27.5, GCC 15.2.0, JDK 27.0.1.1 (`javac --release 22`), Maven 3.10.3; `libhelm_sdk.so` SHA-256 `d09b3a95d975acb0ecbef130847c4f8e0ff6aed46c078b3f7d1a54ae83ffd26b`; `mvn -Pnative-local verify` **26/26 passed, 0 skipped** (12 real FFM tests), Spotless/Checkstyle/SpotBugs clean, `BundledJarSmoke` passed on both classpath and JPMS `--module-path`.
- **13-phase live Kubernetes acceptance on local WSL `k3s v1.37.4+k3s1` (`containerd://2.3.8-k3s1`, JPMS packaged JARs):** Passed 13/13 including `NO_HOOKS + disallowHooks + createNamespace` zero-write rejection (namespace verified not created), initial `requireSameResourceSet=true`, `NO_HOOKS` renderer scope preservation, live `{{ lookup }}`, `kstatus` readiness, `testRelease` with live `busybox:1.37.0` Pod logs, `requireHelmOwnership` upgrade + `diffRevisions`, custom SSA `fieldManager=k3s-accept-mgr` verified in live `managedFields`, `maxHistory=2` trimming, stable absent `CREATE` SSA preview, `StorageDriver.CONFIGMAP` + `nameTemplate`, and `ClusterImpersonation` + `installIfMissing` returning `CLUSTER_FORBIDDEN`. Disposable namespace deleted cleanly.

## Prior Baseline Verification (2026-12-29 · Commit `df8b546`)

### Build, Native ABI, FFM, and Dual-Classifier Packaged-JAR Gates

| Check | Windows amd64 | Linux amd64 |
| --- | --- | --- |
| Toolchain | Go 1.27.5, isolated w64devkit v2.9.1 (GCC 16.2.0 / MinGW-w64 14.0.0), Maven 3.10.3, JDK 27 (`javac --release 22`) | Go 1.27.5, Ubuntu GCC 15.2.0, Maven 3.10.3, JDK 27 (`javac --release 22`) |
| Go `mod verify`, `test -count=1 -mod=readonly ./...`, `vet ./...` | Pass (incl. Windows NTFS ACL & guarded-install persistence regressions) | Pass |
| Direct C ABI v1 smoke (`native/testdata/abi_smoke.py` + `mockcluster`) | Pass (offline + cluster lifecycle + cancellation + stderr redaction) | Pass (offline + cluster lifecycle + cancellation + stderr redaction) |
| Linked system libraries & exported symbols | `kernel32.dll`, `msvcrt.dll` | `libc.so.6` (exact 5 `helm_sdk_*` ELF exports via `native/helm_sdk.version`) |
| Maven `-Pnative-local verify` | **26/26 passed** (12 real FFM integration tests), 0 skipped, 0 failures/errors | **26/26 passed** (12 real FFM integration tests), 0 skipped, 0 failures/errors |
| Spotless / Checkstyle / SpotBugs / Javadoc | 165 Java + 2 POMs clean; 0 / 0 / 0 warnings | 165 Java + 2 POMs clean; 0 / 0 |
| Standalone classpath smoke (core + both classifiers, zero external runtime deps) | Pass (`helm=v4.3.3`, `abi=1`, `ops=45`, `module=null`) | Pass (`helm=v4.3.3`, `abi=1`, `ops=45`, `module=null`) |
| Standalone JPMS `--module-path` smoke (core + both classifiers) | Pass (`helm=v4.3.3`, `abi=1`, `ops=45`, `module=com.luhuiguo.helm`) | Pass (`helm=v4.3.3`, `abi=1`, `ops=45`, `module=com.luhuiguo.helm`) |
| Native shared library size & SHA-256 | `61,541,888` B, `42a9f4d14bb04c0a7adc4e2c8a84976c5259e4acfb621c8ea15da4d374925100` | `73,769,616` B, `964bd3e4d998fbbd70426061f2c45ce1bdbcc8e2638510fd5592f3f4f27ca87f` |
| Native companion JAR size & SHA-256 | `18,824,955` B, `4342bee3857e2d44f30c5e7ee0f7adc9e9ce725b33eef5e6c4f9b7d8f290c890` | `22,054,866` B, `8e6728b80e4c52a9fd347177c5071be5b13278d862d914a10aa0294dbe3c9c91` |
| Reproducible shaded core JAR size & SHA-256 | `3,220,249` B, `953a6809258a2e749f5f73e2f548d808aa9fc3c0398fcf8a58462f2fcda4f58f` | `3,220,249` B, `953a6809258a2e749f5f73e2f548d808aa9fc3c0398fcf8a58462f2fcda4f58f` (byte-identical) |

Additional verified tooling and artifacts:

- **Python tooling tests (`scripts/test_*.py`):** 20/20 passed (staging integrity, strict `--release` notice provenance, unrelocated Jackson rejection, `Automatic-Module-Name` enforcement, SPDX/gofmt checks).
- **Source hygiene:** SPDX header check verified 39/39 owned non-Java files; Go format check verified 22/22 authored Go files; `git diff --check` clean; UTF-8 without BOM and LF line endings verified across tracked text files (CRLF only for `.cmd`).
- **Third-party notices & metadata:** Regenerated per-platform (`windows-amd64`: 120 Go modules / 99 distinct notice texts; `linux-amd64`: 118 Go modules / 94 distinct texts) and combined inventory (`native/THIRD-PARTY-NOTICES.txt` & `native/dependency-metadata.json`: 121 Go modules / 101 distinct texts).
- **Packaged companion & documentation JARs:** `scripts/prepare-native-artifacts.py --verify-jars --platform linux-amd64 --platform windows-amd64` passed; Sources JAR `196,232` B (`1c4192ac36a1a635c4a79ac85ec79917a04f9bbbdd76705280540cc9e594df37`) and Javadoc JAR `1,525,344` B (`ecd8c7904b896d8942248f4b1e99f603fdc6ec583d16846b4258af88d9bd1baa`, zero warnings).

These hashes identify local verification artifacts, not signed or published Maven Central release assets.

### Live Kubernetes Acceptance (Disposable Local k3s `v1.37.4+k3s1`)

An isolated 12-phase live Kubernetes acceptance suite ran on JPMS `--module-path` (`module=com.luhuiguo.helm`) using **only** the packaged shaded core JAR plus both platform companion JARs (no `target/classes`, zero external runtime dependencies) against a disposable namespace on a local Linux k3s cluster (`v1.37.4+k3s1`, `containerd://2.3.8-k3s1`):

1. **`clusterCapabilities`:** Verified live `v1.37.4+k3s1` discovery (`WITHIN_SUPPORTED_RANGE`, 151 API versions).
2. **`install`:** Executed `createNamespace=true`, `WaitStrategy.WATCHER`, declarative `PostRenderer` (`NO_HOOKS` + resource/PodTemplate labels + targeted JSON Patch), `subNotes=true`, and `GuardrailPolicy.strictApplicationProfile()`; created live `ConfigMap`, `Service`, and `Deployment` with real Kubernetes UIDs and Pod readiness.
3. **`previewInstall`:** Executed `HELM_CLUSTER_PREVIEW` and `SERVER_DRY_RUN` live admission validation without persisting a release.
4. **Online `template` (`{{ lookup }}`):** Rendered against the live cluster and read values (including post-rendered JSON-patched keys) directly from the live `ConfigMap`.
5. **Stored/live release reads & `kstatus` readiness:** Verified `list`, `history`, `get`, `getMetadata`, `getValues`, `getContent` (`MANIFEST` and `HOOKS`, confirming `NO_HOOKS` left the test hook unmodified), `status` (`COMPLETE`, 3/3 live resources `PRESENT`), and full-workload `kstatus` `readiness` (`allReady=true`, `Deployment=AVAILABLE 1/1`, 3/3 resources `CURRENT`).
6. **`test` (`captureLogs=true`):** Scheduled and ran a live Helm test hook Pod on k3s, passed, and captured live Pod logs.
7. **`upgrade` & `diffRevisions`:** Upgraded to v1.1.0 (rev 2) and verified structured diff (`CREATE` + `UPDATE`) with normalized per-resource YAML.
8. **Generation-pinned Server-Side Apply (`previewServerSideUpgrade` → `upgradeServerSide`):** Verified live Kubernetes HTTP 409 `CONFLICT` when switching to a foreign `fieldManager` with `forceConflicts=false`, followed by forced generation-pinned SSA upgrade to rev 3.
9. **Lifecycle completion:** Verified `rollback` (rev 4), `uninstall(keepHistory=true)`, `install(replace=true)`, and final `uninstall`.
10. **`StorageDriver.CONFIGMAP` + `nameTemplate`:** Installed a dynamically named release stored in Kubernetes `ConfigMap` storage, verified `getMetadata`, and uninstalled cleanly.
11. **`ClusterImpersonation`:** Verified live k3s RBAC enforced impersonation headers by rejecting an unprivileged impersonated user with `CLUSTER_FORBIDDEN` (HTTP 403).
12. **Cleanup:** Deleted the disposable test namespace and verified all pre-existing cluster namespaces remained untouched.

## Reproduce Locally

Windows (PowerShell, using a matching MinGW-w64 C compiler):

```powershell
.\scripts\build-native.ps1 -CompilerPath <absolute-path-to-gcc.exe>
python scripts\generate-native-notices.py --platform windows-amd64 --compiler <absolute-path-to-gcc.exe>
python scripts\prepare-native-artifacts.py --platform windows-amd64
mvn clean verify -Pnative-local "-Dhelm.sdk.native.platform=windows-amd64" "-Dhelm.sdk.native.library=$((Resolve-Path native/build/windows-amd64/helm_sdk.dll).Path)"
```

Linux / macOS (matching Go and C compiler on `PATH`):

```sh
sh scripts/build-native.sh
python3 scripts/generate-native-notices.py --platform <os>-<arch> --compiler "$(command -v gcc)"
python3 scripts/prepare-native-artifacts.py --platform <os>-<arch>
mvn clean verify -Pnative-local -Dhelm.sdk.native.platform=<os>-<arch> -Dhelm.sdk.native.library="$(pwd)/native/build/<os>-<arch>/<library-file>"
```

## Remaining Pending Verification Items

The following verification items are outside the completed `v0.1.1` six-platform CI and Maven Central publication gates:

- **Completed for `v0.1.1`:** Six-platform CI matrix ([Run 52723671171](https://github.com/luhuiguo/helm-sdk-java/actions/runs/52723671171), incl. JDK 22 runtime check on `linux-amd64` packaged JARs), GPG signing, and Maven Central publication of core + 6 classifiers ([Run 52762630893](https://github.com/luhuiguo/helm-sdk-java/actions/runs/52762630893)) and `helm-sdk-java-all:0.1.1` ([Run 52775348297](https://github.com/luhuiguo/helm-sdk-java/actions/runs/52775348297)).
- **Additional live infrastructure:** Live PostgreSQL server acceptance for `StorageDriver.SQL` (currently validated via unit/DSN/redaction tests), newer out-of-window Kubernetes clusters (`1.38+`; older out-of-window `v1.32.9` is now live-verified on Windows amd64 packaged JARs), and real external classic chart repositories / OCI registries (GHCR, ECR, GAR, ACR, Harbor).
