# Native Implementation

This Go module links the pinned official `helm.sh/helm/v4` Go SDK (`v4.3.3`) and builds a `c-shared` library implementing [include/helm_sdk.h](include/helm_sdk.h) (C ABI v1, `helm_sdk_abi_version() == 1`). The `version` operation reports the Helm module version embedded in `debug.ReadBuildInfo`, never an external Helm CLI binary.

## Module Layout

- `bridge.c` / `main.go` / `include/helm_sdk.h` / `helm_sdk.version` — C ABI v1 exports (`helm_sdk_abi_version`, `helm_sdk_call`, `helm_sdk_cancel`, `helm_sdk_response_length`, `helm_sdk_free`), stripped with `-ldflags="-s -w"` (plus Linux ELF symbol hiding via `--version-script`) while preserving `.go.buildinfo`.
- `sdk/protocol.go` — Single-pass JSON outer envelope dispatcher (`{"operation","callId","request"}`), **46 named operations** (including `listOciReferrers`), uniform UTF-8/surrogate/NUL validation, `strictDecode`, cooperative `Cancel(callID)`, and structured `apiError` mapping.
- `sdk/chart_loader.go`, `sdk/chart_actions.go`, `sdk/postrenderer.go` — Unified `chartInput` (`DIRECTORY`, `ARCHIVE_PATH`, `ARCHIVE_BYTES` up to 8 MiB), layered `valuesInput` (YAML, YAML list, JSON map, Helm `strvals` including root `--set-json` objects), declarative in-process `PostRenderer` (`COMBINED`/`SEPARATE`/`NO_HOOKS`), `show` (including structured `metadata`), `template` (offline and cluster-aware `lookup`, `strict`/`enableDns`/`subNotes`/`skipTests`, exact or glob `showOnly`), `package`, `lint` (`withSubcharts`/`skipSchemaValidation`), `coalesceValues`, `validateValues`, and `createChart`.
- `sdk/cluster_conn.go`, `sdk/guardrails.go`, `sdk/release_reads.go`, `sdk/release_lifecycle.go` — Explicit `ClusterConnection` (Bearer, mTLS, Basic, explicit kubeconfig YAML/path with exec/auth-provider disabled, path-prefixed API servers, proxy, `ClusterImpersonation`, Keep-Alive transport, audited `RoundTripper`, `SECRET`/`CONFIGMAP`/`SQL` storage drivers), warn-only Kubernetes version classification plus RFC 7234 API `Warning` header capture, optional composable `guardrailPolicy` (including `forbiddenAnnotationKeys` / `forbiddenLabelKeys` on rendered manifests and live cluster objects), `clusterCapabilities`, stored/live release reads (`list` with exact `PENDING_*` state bitmasks, `getMetadata`, full-workload `kstatus` `readiness`, `diffRevisions`), general Helm v4 lifecycle (`install` incl. `replace`/`generateName`/`nameTemplate`/`fieldManager`/dry-run `hideSecret`/`notes`, `upgrade` incl. `installIfMissing` reinstalling `keepHistory` `UNINSTALLED` releases/`fieldManager`/dry-run `hideSecret`/`notes`, `rollback` incl. `fieldManager`, `uninstall`, `testRelease`, explicit `WaitOptions` with context & worker pool), read-only previews, and generation-pinned Server-Side Apply preview/upgrade (with `disableHooks`/`skipCrds`/`rollbackOnFailure`/`cleanupOnFail`/`notes`).
- `sdk/repository.go`, `sdk/oci.go`, `sdk/dependency.go`, `sdk/provenance.go` — Classic HTTP(S) repositories (gzipped `index.yaml`, 16 MiB / 100k versions, mTLS client certificates, explicit `insecureSkipVerify`, controlled redirects stripping cross-origin `Authorization`, optional `.prov` fetch, offline `generateRepositoryIndex`), isolated ORAS OCI client (zero ambient credentials, mTLS, `insecureSkipVerify`, official `org.opencontainers.image.*` chart annotations + `Chart.yaml.annotations` + custom `annotations` + `creationTime`, GCR/GAR `/v2/token` realm support, blob redirects, provenance layers, `listOciTags`, generic OCI 1.1 `pullOciArtifact`/`pushOciArtifact` with `subjectDigest`/tagless referrers, and `listOciReferrers` with automatic tag-schema fallback), offline & controlled-online dependency inspection/build/update (supporting classic, `oci://`, and `file://` local subchart directories), and OpenPGP signing/verification (supporting primary keys, Certify-only primaries with Signing subkeys, GNU dummy primaries, legacy binary keyrings, concatenated multi-block ASCII-armored keyrings, GnuPG 2.1+ `.kbx` keyboxes, `signerIdentities`, and heap key zeroing).
- `testdata/mockcluster` & `testdata/abi_smoke.py` — Disposable stateful HTTPS Kubernetes mock server and direct C ABI smoke/redaction verifier.

## Build and Test

- Build for the current host from the repository root with `sh scripts/build-native.sh` or `.\scripts\build-native.ps1 -CompilerPath <path-to-gcc.exe>` using Go 1.27+ and a matching C compiler.
- Run `go mod verify`, `go test -count=1 -mod=readonly ./...`, and `go vet -mod=readonly ./...` in `native/`.
- Build the optional synthetic HTTPS fixture with `go build -mod=readonly -trimpath -o build/<os>-<arch>/mockcluster ./testdata/mockcluster` (`.exe` on Windows) and verify the C ABI directly with `python native/testdata/abi_smoke.py <library-path> <mockcluster-path>`.
- Request and response JSON envelopes are bounded to 16 MiB; chart archives to 8 MiB; expanded chart trees to 32 MiB. Native Go `log`, `slog`, and `klog` defaults are silenced once at startup. In-process template execution is not a security sandbox for untrusted charts.

## Distribution and Notices

Build scripts emit a sibling `.sha256` file (64 lower-case hex characters followed by LF). Refresh checksums without recompiling using `--checksum-only` / `-ChecksumOnly`.

Generate per-platform third-party notices and exact build metadata with:

```sh
python scripts/generate-native-notices.py --platform <os>-<arch> --compiler <compiler-path>
python scripts/prepare-native-artifacts.py --platform <os>-<arch>
```

For release staging (`--release`), per-platform notices, single-platform `dependency-metadata.json`, and `nativeToolchain` provenance are mandatory; fallback to the root two-platform inventory is forbidden. Only a real build and JVM verification on a given OS/architecture is evidence of platform support.
