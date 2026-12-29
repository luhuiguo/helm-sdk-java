// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.oci;

import java.util.Objects;

/**
 * Selects an OCI chart artifact by exact tag, SemVer version constraint, or manifest digest.
 *
 * @param kind selector kind
 * @param value tag, SemVer constraint, or {@code sha256:...} digest
 */
public record OciChartSelector(Kind kind, String value) {
  /** Supported OCI chart selector kinds. */
  public enum Kind {
    /** Exact OCI tag. */
    TAG,
    /** SemVer constraint resolved against repository tags. */
    VERSION_CONSTRAINT,
    /** Immutable manifest digest ({@code sha256:<64-hex>}). */
    DIGEST
  }

  /** Validates non-blank value. */
  public OciChartSelector {
    Objects.requireNonNull(kind, "kind");
    Objects.requireNonNull(value, "value");
    if (value.isBlank()) {
      throw new IllegalArgumentException("selector value must not be blank");
    }
  }

  /**
   * Selects by exact tag.
   *
   * @param tag OCI tag
   * @return tag selector
   */
  public static OciChartSelector tag(String tag) {
    return new OciChartSelector(Kind.TAG, tag);
  }

  /**
   * Selects the highest tag satisfying a SemVer version constraint.
   *
   * @param constraint SemVer constraint (e.g., {@code ^1.0.0})
   * @return constraint selector
   */
  public static OciChartSelector versionConstraint(String constraint) {
    return new OciChartSelector(Kind.VERSION_CONSTRAINT, constraint);
  }

  /**
   * Selects by immutable manifest digest.
   *
   * @param digest {@code sha256:<64-hex>} digest
   * @return digest selector
   */
  public static OciChartSelector digest(String digest) {
    return new OciChartSelector(Kind.DIGEST, digest);
  }
}
