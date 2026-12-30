// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import java.util.Objects;

/**
 * Request to read stored supplied or computed values from a Helm release revision.
 *
 * @param release target release reference
 * @param revision specific revision number, or {@code 0} for latest
 * @param mode {@link ReleaseValuesMode#SUPPLIED} or {@link ReleaseValuesMode#COMPUTED}
 */
public record GetReleaseValuesRequest(ReleaseRef release, int revision, ReleaseValuesMode mode) {
  /** Validates parameters. */
  public GetReleaseValuesRequest {
    Objects.requireNonNull(release, "release");
    Objects.requireNonNull(mode, "mode");
    if (revision < 0) {
      throw new IllegalArgumentException("revision must be >= 0");
    }
  }

  /**
   * Reads supplied values of the latest release revision.
   *
   * @param release target release
   * @return values request
   */
  public static GetReleaseValuesRequest supplied(ReleaseRef release) {
    return new GetReleaseValuesRequest(release, 0, ReleaseValuesMode.SUPPLIED);
  }

  /**
   * Reads computed values of the latest release revision.
   *
   * @param release target release
   * @return values request
   */
  public static GetReleaseValuesRequest computed(ReleaseRef release) {
    return new GetReleaseValuesRequest(release, 0, ReleaseValuesMode.COMPUTED);
  }

  /**
   * Reads supplied or computed values of the latest release revision.
   *
   * @param release target release
   * @param mode {@link ReleaseValuesMode#SUPPLIED} or {@link ReleaseValuesMode#COMPUTED}
   * @return values request
   */
  public static GetReleaseValuesRequest latest(ReleaseRef release, ReleaseValuesMode mode) {
    return new GetReleaseValuesRequest(release, 0, mode);
  }

  /**
   * Reads supplied or computed values of a specific release revision.
   *
   * @param release target release
   * @param revision positive revision number
   * @param mode {@link ReleaseValuesMode#SUPPLIED} or {@link ReleaseValuesMode#COMPUTED}
   * @return values request
   */
  public static GetReleaseValuesRequest revision(
      ReleaseRef release, int revision, ReleaseValuesMode mode) {
    if (revision <= 0) {
      throw new IllegalArgumentException("revision must be positive");
    }
    return new GetReleaseValuesRequest(release, revision, mode);
  }
}
