// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.chart;

import java.util.Optional;

/**
 * Chart maintainer metadata entry from {@code Chart.yaml}.
 *
 * @param name optional maintainer name
 * @param email optional maintainer email address
 * @param url optional maintainer URL
 */
public record ChartMaintainer(Optional<String> name, Optional<String> email, Optional<String> url) {

  /** Normalizes optional fields. */
  public ChartMaintainer {
    name = name == null ? Optional.empty() : name;
    email = email == null ? Optional.empty() : email;
    url = url == null ? Optional.empty() : url;
  }
}
