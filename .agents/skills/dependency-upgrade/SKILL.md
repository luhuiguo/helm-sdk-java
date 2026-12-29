---
name: dependency-upgrade
description: Check and upgrade Helm Go SDK, Go/JDK/Maven toolchains, Java dependencies or plugins; maintain locks, native artifacts and compatibility evidence.
---
# Dependency upgrades

Read `mise.toml`, `pom.xml`, `all/pom.xml`, `native/go.mod` and `native/go.sum`. Verify official stable release metadata (Go module proxy/Maven Central), distinguish previews and major upgrades, preserve the minimum Java 22 target.

- Upgrade compatible families; Helm's Kubernetes client versions must match its official go.mod. Do not force incompatible dependencies solely for recency. Use `go mod tidy/verify`; keep checksums and pin Maven/plugin versions.
- Helm/Go/compiler changes require all advertised platform binaries rebuilt, actual C ABI/Java JAR tests and fresh SHA/third-party inventory. Never change a digest to hide a stale binary.
- Java-only dependencies: verify API behavior and runtime compatibility, `--release 22`, Maven packaging and POM metadata. Record exactly which platforms/JDKs were exercised. If unavailable, report rather than skip and claim success.
- Keep changes auditable; no automatic commit, push, publish or production cluster operation. Check the aggregate POM version/classifiers remain aligned with the root artifact.
