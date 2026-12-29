// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.chart;

import java.util.Objects;

/**
 * Targeted JSON Merge Patch (RFC 7396) or JSON Patch (RFC 6902) rule applied by a declarative
 * {@link PostRenderer}.
 *
 * @param target resource selector controlling which rendered objects receive the patch
 * @param patchJson JSON object (for merge patch) or JSON array of patch operations (for JSON patch)
 */
public record ManifestPatchRule(ManifestPatchTarget target, String patchJson) {
  /** Validates required fields. */
  public ManifestPatchRule {
    Objects.requireNonNull(target, "target");
    Objects.requireNonNull(patchJson, "patchJson");
    if (patchJson.isBlank()) {
      throw new IllegalArgumentException("patchJson must not be blank");
    }
  }

  /**
   * Creates a patch rule matching all rendered resources.
   *
   * @param patchJson JSON patch document
   * @return patch rule
   */
  public static ManifestPatchRule forAll(String patchJson) {
    return new ManifestPatchRule(ManifestPatchTarget.all(), patchJson);
  }
}
