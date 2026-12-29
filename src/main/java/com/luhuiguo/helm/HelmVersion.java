// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm;

import java.util.Objects;

/**
 * Version information for the pinned official Helm Go SDK linked into the native bridge.
 *
 * @param helmVersion semantic version of the linked {@code helm.sh/helm/v4} Go module
 */
public record HelmVersion(String helmVersion) {
  /** Validates that the reported Helm version is non-blank. */
  public HelmVersion {
    Objects.requireNonNull(helmVersion, "helmVersion");
    if (helmVersion.isBlank()) {
      throw new IllegalArgumentException("helmVersion must not be blank");
    }
  }
}
