// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import java.util.Objects;
import java.util.Optional;

/**
 * Per-resource diff entry produced by {@link
 * ReleaseClient#diffRevisions(DiffReleaseRevisionsRequest)}.
 *
 * @param apiVersion Kubernetes {@code apiVersion}
 * @param kind Kubernetes {@code kind}
 * @param namespace target namespace
 * @param name resource name
 * @param action change classification ({@code CREATE}, {@code UPDATE}, {@code DELETE}, or {@code
 *     NO_CHANGE})
 * @param changeCount count of differing normalized fields
 * @param fromYaml optional normalized YAML from {@code fromRevision} (when {@code includeYaml=true}
 *     and resource existed in {@code fromRevision})
 * @param toYaml optional normalized YAML from {@code toRevision} (when {@code includeYaml=true} and
 *     resource exists in {@code toRevision})
 */
public record ResourceDiffEntry(
    String apiVersion,
    String kind,
    String namespace,
    String name,
    PreviewAction action,
    int changeCount,
    Optional<String> fromYaml,
    Optional<String> toYaml) {

  /** Validates required fields. */
  public ResourceDiffEntry {
    Objects.requireNonNull(apiVersion, "apiVersion");
    Objects.requireNonNull(kind, "kind");
    Objects.requireNonNull(namespace, "namespace");
    Objects.requireNonNull(name, "name");
    Objects.requireNonNull(action, "action");
    Objects.requireNonNull(fromYaml, "fromYaml");
    Objects.requireNonNull(toYaml, "toYaml");
  }

  @Override
  public String toString() {
    return "ResourceDiffEntry["
        + apiVersion
        + "/"
        + kind
        + " "
        + namespace
        + "/"
        + name
        + " action="
        + action
        + ", changes="
        + changeCount
        + "]";
  }
}
