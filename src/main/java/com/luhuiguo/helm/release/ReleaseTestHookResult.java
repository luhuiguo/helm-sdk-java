// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import java.util.Objects;

/**
 * Execution status of a single Helm test hook.
 *
 * @param name hook name
 * @param kind resource kind (typically {@code Pod})
 * @param phase recorded Helm hook phase (e.g., {@code Succeeded}, {@code Failed})
 * @param weight hook weight
 */
public record ReleaseTestHookResult(String name, String kind, String phase, int weight) {
  /** Validates fields. */
  public ReleaseTestHookResult {
    Objects.requireNonNull(name, "name");
    Objects.requireNonNull(kind, "kind");
    Objects.requireNonNull(phase, "phase");
  }
}
