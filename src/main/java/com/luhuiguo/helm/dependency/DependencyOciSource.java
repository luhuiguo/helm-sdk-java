// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.dependency;

import com.luhuiguo.helm.oci.OciRegistryConnection;
import java.util.Objects;

/**
 * Explicit OCI registry binding for controlled online {@code oci://} dependency resolution (zero
 * ambient Docker/Helm credentials).
 *
 * @param declaredUrl {@code oci://...} repository URL as declared in {@code Chart.yaml}
 * @param connection explicit OCI registry connection (CA, auth, realm, redirects, timeout)
 */
public record DependencyOciSource(String declaredUrl, OciRegistryConnection connection) {
  /** Validates required fields. */
  public DependencyOciSource {
    Objects.requireNonNull(declaredUrl, "declaredUrl");
    Objects.requireNonNull(connection, "connection");
    if (declaredUrl.isBlank()) {
      throw new IllegalArgumentException("declaredUrl must not be blank");
    }
  }
}
