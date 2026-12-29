// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm;

import java.util.Objects;

/**
 * A UTF-8 text file extracted from a Helm chart (such as a README or CRD manifest). File contents
 * are redacted in {@link #toString()}.
 *
 * @param path chart-relative POSIX path
 * @param text UTF-8 file contents
 */
public record ChartFile(String path, String text) {
  /** Validates non-null path and text. */
  public ChartFile {
    Objects.requireNonNull(path, "path");
    Objects.requireNonNull(text, "text");
    if (path.isBlank()) {
      throw new IllegalArgumentException("ChartFile path must not be blank");
    }
  }

  @Override
  public String toString() {
    return "ChartFile[path=" + path + ", text=<redacted>]";
  }
}
