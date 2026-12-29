// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Stored Helm hook metadata and manifest from a release revision.
 *
 * @param name hook name
 * @param kind Kubernetes resource kind
 * @param path template source path
 * @param manifest rendered hook YAML manifest
 * @param manifestSha256 SHA-256 hex digest of {@code manifest}
 * @param events Helm hook lifecycle events
 * @param weight Helm hook execution weight
 * @param deletePolicies Helm hook deletion policies
 * @param lastRunPhase optional last recorded hook execution phase
 */
public record ReleaseHook(
    String name,
    String kind,
    String path,
    String manifest,
    String manifestSha256,
    List<String> events,
    int weight,
    List<String> deletePolicies,
    Optional<String> lastRunPhase) {
  /** Validates fields and copies lists. */
  public ReleaseHook {
    Objects.requireNonNull(name, "name");
    Objects.requireNonNull(kind, "kind");
    Objects.requireNonNull(path, "path");
    Objects.requireNonNull(manifest, "manifest");
    Objects.requireNonNull(manifestSha256, "manifestSha256");
    events = List.copyOf(Objects.requireNonNull(events, "events"));
    deletePolicies = List.copyOf(Objects.requireNonNull(deletePolicies, "deletePolicies"));
    lastRunPhase = lastRunPhase == null ? Optional.empty() : lastRunPhase;
  }
}
