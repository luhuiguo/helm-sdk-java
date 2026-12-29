// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.dependency;

import com.luhuiguo.helm.repository.RepositoryConnection;
import java.util.Objects;

/**
 * Explicit classic HTTP(S) chart repository binding for controlled online dependency resolution
 * (zero ambient {@code repositories.yaml}).
 *
 * @param declaredUrl repository URL as written in {@code Chart.yaml} dependencies
 * @param connection explicit connection (TLS CA, auth, redirects, timeout)
 */
public record DependencyRepositorySource(String declaredUrl, RepositoryConnection connection) {
  /** Validates required fields. */
  public DependencyRepositorySource {
    Objects.requireNonNull(declaredUrl, "declaredUrl");
    Objects.requireNonNull(connection, "connection");
    if (declaredUrl.isBlank()) {
      throw new IllegalArgumentException("declaredUrl must not be blank");
    }
  }

  /**
   * Binds a repository connection whose {@code baseUrl} matches {@code Chart.yaml}.
   *
   * @param connection explicit repository connection
   * @return dependency repository source
   */
  public static DependencyRepositorySource of(RepositoryConnection connection) {
    Objects.requireNonNull(connection, "connection");
    return new DependencyRepositorySource(connection.baseUrl().toString(), connection);
  }
}
