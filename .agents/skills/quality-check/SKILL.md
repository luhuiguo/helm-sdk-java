---
name: quality-check
description: Test, review and validate Helm SDK Java changes, actual FFM/native libraries, platform classifier JARs and release readiness with evidence.
---
# Quality check

Read [acceptance](../../../docs/acceptance.md), relevant source and tests. Start with scoped tests then expand to real packaging. Report actual, fixture and unverified results separately.

1. `git status --short`, `git diff --check`, UTF-8/LF new files. Use `mise run java:format` (Spotless with pinned Google Java Format) and `mise run native:format` (gofmt) intentionally; formatting checks never change files. Keep authored SPDX headers exact; Java uses Spotless and the non-Java gate is `mise run license:check`. Only explicitly run `mise run license:apply` to add missing owned headers; never rewrite upstream licenses or generated artifacts. Start with `mise run java:test` or scoped native tests, then run `mise run quality` for Go formatting/module verification/test/vet and Maven verify (Java unit tests, Spotless, structural Checkstyle including tests, SpotBugs for main bytecode). No concurrent writers to a build directory. Correct real violations; do not disable rules or add blanket suppressions. Any necessary false-positive exception must identify the exact rule, class/method and rationale. A release or classifier build must pass the same Maven verify checks.
2. Rebuild relevant platforms for ABI/toolchain/native changes; actual C ABI and JVM tests for valid and excessive/malformed inputs, UTF-8, concurrency, explicit errors and exactly-once release. A mock alone cannot certify native compatibility.
3. Inspect the generated core JAR and each companion JAR: no binary in core, correct platform binary/SHA/GAV marker and notices in companion. Use an isolated JVM with real JARs, including multiple platform classifiers; do not rely on `target/classes`. Verify unknown/missing/duplicate/wrong origin and wrong version fail as designed.
4. Future Kubernetes operations need explicit permission and disposable targets, verification of real APIs, timeouts and unknown results. No enterprise access or ambient kubeconfig. Clean only exact test-owned resources.
5. Release: verify the six actual binaries, source/Javadoc, metadata, signatures and license provenance. Review for secret material, unexpected files and paths before any push; [central-release](../central-release/SKILL.md) gates publication. Do not equate compile, CI trigger or uploaded state with a release.
