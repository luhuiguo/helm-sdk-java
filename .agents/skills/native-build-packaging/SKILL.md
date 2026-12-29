---
name: native-build-packaging
description: Build and verify cgo shared libraries and native classifier JARs; change platform mapping, secure loading, checksums, build provenance or third-party notices.
---
# Native build and packaging

Read build scripts, `native/README.md`, `native/dependency-metadata.json`, `pom.xml`, `scripts/prepare-native-artifacts.py`, the native loader and [validation](../../../docs/acceptance.md).

- `go build -mod=readonly -trimpath -buildmode=c-shared` on a matching Go/C toolchain. Verify actual architecture and library type. Six intended targets: `linux-amd64`, `linux-arm64`, `windows-amd64`, `windows-arm64`, `darwin-amd64`, `darwin-arm64`; claim support only after real JVM tests. Do not install a global toolchain without permission or use emulation as a native acceptance substitute.
- The core JAR is Java-only. Each classifier `native-<goos>-<goarch>` includes binary, lowercase SHA-256+LF sidecar and precise GAV/classifier marker under `META-INF/helm-sdk/native/<platform>/`, plus LICENSE and native third-party notices/metadata. Staging verifies exact actual bytes, machine type and matching metadata. Never create placeholder classifier binaries or copy another platform's license evidence.
- Loader selects one matching ordinary local classpath companion JAR; binary, digest and marker must share its origin and match the core version and classifier. Reject duplicates/mixed origins; no ambient lookup or runtime download. Keep private extraction and ownership: Linux unlink after load; Windows may retain the locked DLL after exit. Unsupported/nested JAR loader fails explicitly; trusted absolute path API is the fallback.
- `scripts/generate-native-notices.py` uses exact Go buildInfo/module and C toolchain license evidence. Refresh and review notices on dependency/toolchain change; do not claim legal certification. The `all` POM aggregates dependencies rather than duplicating binaries.
- Validate actual library from a standalone JVM with core + companion JAR on each platform, including multiple different classifiers on the classpath. `native/build` and generated JARs are ignored; no secrets or platform binaries in Git.
