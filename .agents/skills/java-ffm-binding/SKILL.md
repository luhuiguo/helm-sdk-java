---
name: java-ffm-binding
description: Change Java public API, native FFM downcalls, C ABI, JSON wire protocol, memory lifetime, errors or concurrency.
---
# Java FFM binding

Compile for Java 22, not developer-JDK-only or preview APIs. Read `native/include/helm_sdk.h`, `NativeBridge.java`, `Protocol.java`, `HelmClient.java` and matching tests.

- Verify the ABI before the first call. Use explicit C types including platform `size_t`, UTF-8 JSON, bounded NUL-terminated results and documented ownership; do not pass Go objects directly.
- Requests are owned by the Java arena; validate response length before reading, copy into Java values, and call the exported free exactly once on all paths. Reject NULL, malformed UTF-8/JSON or oversized results; no out-of-bounds scans or panic propagation across ABI.
- Go runtime/native library lifetime is process-scoped; never unload it while Go threads may exist. Reuse a single safely initialized client. Native calls may block: Java interruption is not proof the Go operation stopped.
- Expose typed DTOs and typed errors, not internal JSON codec or FFM implementation details. Keep Javadoc, README and tests in sync. Test ABI mismatch, error envelopes, memory ownership and repeated/concurrent calls, including the actual native library.
- If changing platform loading, read [native-build-packaging](../native-build-packaging/SKILL.md).
