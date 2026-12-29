// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import java.util.Objects;

/**
 * Explicit Kubernetes namespace and Helm release name tuple.
 *
 * @param namespace target Kubernetes namespace
 * @param name Helm release name
 */
public record ReleaseRef(String namespace, String name) {
  /** Validates non-blank namespace and release name. */
  public ReleaseRef {
    Objects.requireNonNull(namespace, "namespace");
    Objects.requireNonNull(name, "name");
    if (namespace.isBlank()) {
      throw new IllegalArgumentException("namespace must not be blank");
    }
    if (name.isBlank()) {
      throw new IllegalArgumentException("name must not be blank");
    }
  }

  /**
   * Convenience factory for a release reference.
   *
   * @param namespace target Kubernetes namespace
   * @param name Helm release name
   * @return release reference
   */
  public static ReleaseRef of(String namespace, String name) {
    return new ReleaseRef(namespace, name);
  }
}
