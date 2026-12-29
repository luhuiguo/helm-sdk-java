// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.chart;

import com.luhuiguo.helm.ChartSource;
import java.util.Objects;

/**
 * Request to inspect metadata, values, README, or CRDs of a chart source without rendering
 * templates.
 *
 * @param source local directory, archive path, or in-memory archive bytes
 * @param section selected chart section
 */
public record ShowRequest(ChartSource source, ShowSection section) {
  /** Validates required inputs. */
  public ShowRequest {
    Objects.requireNonNull(source, "source");
    Objects.requireNonNull(section, "section");
  }

  /**
   * Convenience factory.
   *
   * @param source chart source
   * @param section section to inspect
   * @return show request
   */
  public static ShowRequest of(ChartSource source, ShowSection section) {
    return new ShowRequest(source, section);
  }
}
