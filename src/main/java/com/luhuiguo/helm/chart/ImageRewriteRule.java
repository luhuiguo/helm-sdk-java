// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.chart;

import java.util.Objects;

/**
 * Container image prefix rewrite rule applied by a declarative {@link PostRenderer}.
 *
 * @param fromPrefix non-blank image reference prefix to match (e.g., {@code docker.io/library/})
 * @param toPrefix replacement prefix (e.g., {@code mirror.internal/docker/})
 */
public record ImageRewriteRule(String fromPrefix, String toPrefix) {
  /** Validates rule fields. */
  public ImageRewriteRule {
    Objects.requireNonNull(fromPrefix, "fromPrefix");
    Objects.requireNonNull(toPrefix, "toPrefix");
    if (fromPrefix.isBlank()) {
      throw new IllegalArgumentException("fromPrefix must not be blank");
    }
  }
}
