// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import java.util.Objects;

/**
 * Request to read metadata, live resource presence, or Deployment readiness for a release.
 *
 * @param release target release reference
 * @param revision specific revision number, or {@code 0} for the latest revision
 */
public record GetReleaseRequest(ReleaseRef release, int revision) {
  /** Validates release reference and revision. */
  public GetReleaseRequest {
    Objects.requireNonNull(release, "release");
    if (revision < 0) {
      throw new IllegalArgumentException("revision must be >= 0");
    }
  }

  /**
   * Targets the latest revision of a release.
   *
   * @param release target release
   * @return request for latest revision
   */
  public static GetReleaseRequest latest(ReleaseRef release) {
    return new GetReleaseRequest(release, 0);
  }

  /**
   * Targets a specific revision number.
   *
   * @param release target release
   * @param revision positive revision number
   * @return request for revision
   */
  public static GetReleaseRequest revision(ReleaseRef release, int revision) {
    if (revision <= 0) {
      throw new IllegalArgumentException("revision must be positive");
    }
    return new GetReleaseRequest(release, revision);
  }
}
