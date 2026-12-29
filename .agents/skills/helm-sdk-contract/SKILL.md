---
name: helm-sdk-contract
description: Design or extend Helm Go SDK operations, chart/values/release types and Kubernetes behavior. Use for Helm semantics, not Java FFM mechanics or publication.
---
# Helm SDK contract

Read the pinned official Helm module in `native/go.mod`, [architecture](../../../docs/architecture.md), [native README](../../../native/README.md), and the relevant `native/sdk` implementation and tests. Use public Go SDK APIs; do not implement Helm semantics anew or scrape CLI output.

- Define typed inputs, validation, result/error/unknown semantics before bridging Go and Java. Reject unsupported operations and unknown wire shapes; preserve stable error codes and omit raw secret-bearing diagnostics.
- Current template is offline, bounded, trusted standalone local chart-directory rendering. Do not extend this to arbitrary remote sources or implicit dependency downloads. Resource limits do not sandbox native template execution.
- Future cluster operations require an explicit endpoint, identity, namespace, release and deadline; never silently use ambient kubeconfig or current context. A timeout is not proof of no write. Do not automatically retry or roll back ambiguous writes. SDK success is not workload readiness; approval, idempotency, audit and reconciliation belong to callers.
- Test actual SDK behavior with synthetic charts, malformed input, missing data and limits. Real cluster changes require separately authorized disposable Kubernetes environments.
- A wire change must align `native/include/helm_sdk.h`, Go and Java API. Load [java-ffm-binding](../java-ffm-binding/SKILL.md) for ABI details.
