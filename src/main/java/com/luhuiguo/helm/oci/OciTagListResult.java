// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.oci;

import java.util.List;
import java.util.Objects;

/**
 * Result of listing tags in an OCI chart repository.
 *
 * @param tags immutable list of repository tags
 */
public record OciTagListResult(List<String> tags) {
  /** Snapshots tags defensively. */
  public OciTagListResult {
    tags = List.copyOf(Objects.requireNonNull(tags, "tags"));
  }
}
