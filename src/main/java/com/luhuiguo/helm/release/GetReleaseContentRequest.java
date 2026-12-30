// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import java.util.Objects;

/**
 * Request to read stored manifest, notes, or hooks from a Helm release revision.
 *
 * @param release target release reference
 * @param revision specific revision number, or {@code 0} for latest
 * @param section content section to retrieve
 */
public record GetReleaseContentRequest(
    ReleaseRef release, int revision, ReleaseContentSection section) {
  /** Validates parameters. */
  public GetReleaseContentRequest {
    Objects.requireNonNull(release, "release");
    Objects.requireNonNull(section, "section");
    if (revision < 0) {
      throw new IllegalArgumentException("revision must be >= 0");
    }
  }

  /**
   * Reads a section from the latest release revision.
   *
   * @param release target release
   * @param section content section
   * @return content request
   */
  public static GetReleaseContentRequest latest(ReleaseRef release, ReleaseContentSection section) {
    return new GetReleaseContentRequest(release, 0, section);
  }

  /**
   * Reads a section from a specific release revision.
   *
   * @param release target release
   * @param revision positive revision number
   * @param section content section
   * @return content request
   */
  public static GetReleaseContentRequest revision(
      ReleaseRef release, int revision, ReleaseContentSection section) {
    if (revision <= 0) {
      throw new IllegalArgumentException("revision must be positive");
    }
    return new GetReleaseContentRequest(release, revision, section);
  }
}
