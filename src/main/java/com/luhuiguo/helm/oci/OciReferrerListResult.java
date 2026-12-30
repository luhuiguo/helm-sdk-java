// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.oci;

import java.util.List;
import java.util.Objects;

/**
 * Result of listing OCI 1.1 referrers attached to a subject manifest digest.
 *
 * @param subjectDigest canonical subject manifest digest
 * @param referrers immutable list of referrer descriptors
 */
public record OciReferrerListResult(String subjectDigest, List<OciReferrerDescriptor> referrers) {

  /** Validates fields and copies referrers defensively. */
  public OciReferrerListResult {
    Objects.requireNonNull(subjectDigest, "subjectDigest");
    referrers = List.copyOf(Objects.requireNonNull(referrers, "referrers"));
  }
}
