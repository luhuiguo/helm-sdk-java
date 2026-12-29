// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import java.util.Objects;

/**
 * Request to compute a structured resource diff between two historical revisions of a Helm release.
 *
 * @param release target release reference
 * @param fromRevision base historical revision ({@code >= 1})
 * @param toRevision target revision ({@code 0} compares against the latest stored revision)
 * @param includeYaml whether to include normalized per-resource YAML projections in each diff entry
 */
public record DiffReleaseRevisionsRequest(
    ReleaseRef release, int fromRevision, int toRevision, boolean includeYaml) {

  /** Validates revision numbers and release reference. */
  public DiffReleaseRevisionsRequest {
    Objects.requireNonNull(release, "release");
    if (fromRevision < 1) {
      throw new IllegalArgumentException("fromRevision must be >= 1");
    }
    if (toRevision < 0) {
      throw new IllegalArgumentException("toRevision must be >= 0 (0 means latest)");
    }
  }

  /**
   * Compares {@code fromRevision} against {@code toRevision} without returning per-resource YAML.
   *
   * @param release release reference
   * @param fromRevision base revision ({@code >= 1})
   * @param toRevision target revision ({@code 0} for latest)
   * @return diff request
   */
  public static DiffReleaseRevisionsRequest of(
      ReleaseRef release, int fromRevision, int toRevision) {
    return new DiffReleaseRevisionsRequest(release, fromRevision, toRevision, false);
  }

  /**
   * Compares {@code fromRevision} against the latest stored revision.
   *
   * @param release release reference
   * @param fromRevision base revision ({@code >= 1})
   * @return diff request
   */
  public static DiffReleaseRevisionsRequest againstLatest(ReleaseRef release, int fromRevision) {
    return new DiffReleaseRevisionsRequest(release, fromRevision, 0, false);
  }
}
