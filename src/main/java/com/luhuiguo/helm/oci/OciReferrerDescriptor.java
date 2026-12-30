// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.oci;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * OCI 1.1 referrer descriptor returned by {@link OciClient#listReferrers(ListOciReferrersRequest)}.
 *
 * @param mediaType referrer manifest media type
 * @param digest canonical referrer manifest digest
 * @param size referrer manifest size in bytes
 * @param artifactType optional OCI 1.1 artifact type
 * @param annotations immutable map of referrer descriptor annotations
 */
public record OciReferrerDescriptor(
    String mediaType,
    String digest,
    long size,
    Optional<String> artifactType,
    Map<String, String> annotations) {

  /** Validates fields and copies annotations defensively. */
  public OciReferrerDescriptor {
    Objects.requireNonNull(mediaType, "mediaType");
    Objects.requireNonNull(digest, "digest");
    artifactType = artifactType == null ? Optional.empty() : artifactType;
    annotations = annotations == null ? Map.of() : Map.copyOf(annotations);
  }
}
