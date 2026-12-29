---
name: central-release
description: Prepare or verify Maven Central versions, namespace, signing, Portal token, SCM, source disclosure and release artifacts. External upload/publish require authorization.
---
# Central release

Read [publishing](../../../docs/publishing.md), [acceptance](../../../docs/acceptance.md), both POMs and `central-release` profiles. Central Portal replaces obsolete OSSRH. Verify current namespace entitlement; a historical artifact does not prove account access.

- Inspect only presence/uniqueness of the local Maven `central` server; one Portal user token, no old OSSRH credentials. No tokens, private GPG key, passphrase or sensitive environment data in logs, sources or Git. Use a protected GPG agent or approved CI secrets. A new public signing identity/email requires owner consent; do not overwrite an existing key.
- The owner confirmed open-source intent but requested local checks and review before push. Preserve that gate. Do not invent SCM/tag or change visibility. Central is public and versions immutable, and actual source JAR is publicly disclosed.
- Version sync root + aggregate POM, real SCM tag, six platform artifact hashes, each verified companion JAR, source/Javadoc, license/notice and signature before upload. Package core + six classifier attachments together; publish `helm-sdk-java-all` POM only after all exact core/classifier artifacts exist. No placeholders or skipped-platform claims.
- `release:stage` is external upload with explicit approval, `autoPublish=false`. Inspect validation results, use owner-authorized publish only then. Do not report VALIDATED/PUBLISHING as PUBLISHED. Verify from Central using isolated Maven cache/direct URL, not local artifacts alone. Avoid duplicate upload/retry in unknown state; communicate blockers.
