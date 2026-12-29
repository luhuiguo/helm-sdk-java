# Quality and Acceptance Ledger

This ledger tracks verified build, native ABI, FFM, packaged-JAR, and live-cluster acceptance evidence for the `0.1.0` release candidate (`helm.sh/helm/v4` **v4.3.3**, C ABI v1 `helm_sdk_abi_version() == 1`, **45 named protocol operations**). It strictly separates locally verified artifacts, live-cluster checks, CI matrix results, and remaining pending release gates.

## Latest Post-Fix Verification (2026-12-29 · Commit `c96bf5f`)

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

## Remaining Pending Release Gates

The following verification gates are not yet complete and must be satisfied before any public release claim:

- **Remaining OS/architecture CI gate:** `darwin-arm64` native build, C ABI smoke, Java FFM tests, and standalone packaged-JAR smoke on a successful `macos-26` runner, plus a single green six-platform CI run for the exact `v0.1.0` tagged commit (required by `.github/workflows/release.yml`). `linux-amd64` (incl. JDK 22 runtime), `linux-arm64`, `windows-amd64`, `windows-arm64`, and `darwin-amd64` have already passed on commit `c96bf5f`.
- **Additional live infrastructure:** Live PostgreSQL server acceptance for `StorageDriver.SQL` (currently validated via unit/DSN/redaction tests), live Kubernetes clusters outside Helm 4.3.x's 1.34–1.37 window (e.g. 1.26–1.33 / 1.38+), and real external classic chart repositories / OCI registries (GHCR, ECR, GAR, ACR, Harbor).
- **Release signing & Central Portal publication:** GPG key setup, protected GitHub `central` environment secrets, six-platform `--release` staging (`autoPublish=false`), Maven Central namespace verification, manual Portal validation/publication, and separate `helm-sdk-java-all` aggregate POM deployment (see [publishing](publishing.md)).
