// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.repository;

import java.util.Objects;
import java.util.Optional;

/**
 * Explicit, immutable authentication configuration for classic chart repositories and OCI
 * registries. Credentials are redacted in {@link #toString()}.
 */
public final class RepositoryAuthentication {
  /** Supported authentication kinds. */
  public enum Kind {
    /** Anonymous (unauthenticated) access. */
    ANONYMOUS,
    /** HTTP Basic username and password. */
    BASIC,
    /** Static Bearer token. */
    BEARER
  }

  private static final RepositoryAuthentication ANONYMOUS =
      new RepositoryAuthentication(Kind.ANONYMOUS, null, null, null);

  private final Kind kind;
  private final String username;
  private final String password;
  private final String token;

  private RepositoryAuthentication(Kind kind, String username, String password, String token) {
    this.kind = Objects.requireNonNull(kind, "kind");
    this.username = username;
    this.password = password;
    this.token = token;
  }

  /**
   * Returns anonymous authentication.
   *
   * @return anonymous auth instance
   */
  public static RepositoryAuthentication anonymous() {
    return ANONYMOUS;
  }

  /**
   * Creates HTTP Basic authentication.
   *
   * @param username non-blank username
   * @param password non-null password
   * @return Basic auth instance
   */
  public static RepositoryAuthentication basic(String username, String password) {
    Objects.requireNonNull(username, "username");
    Objects.requireNonNull(password, "password");
    if (username.isBlank()) {
      throw new IllegalArgumentException("username must not be blank");
    }
    return new RepositoryAuthentication(Kind.BASIC, username, password, null);
  }

  /**
   * Creates Bearer token authentication.
   *
   * @param token non-blank bearer token
   * @return Bearer auth instance
   */
  public static RepositoryAuthentication bearer(String token) {
    Objects.requireNonNull(token, "token");
    if (token.isBlank()) {
      throw new IllegalArgumentException("token must not be blank");
    }
    return new RepositoryAuthentication(Kind.BEARER, null, null, token);
  }

  /**
   * Returns the authentication kind.
   *
   * @return auth kind
   */
  public Kind kind() {
    return kind;
  }

  /**
   * Returns the optional Basic username.
   *
   * @return optional username
   */
  public Optional<String> username() {
    return Optional.ofNullable(username);
  }

  /**
   * Returns the optional Basic password.
   *
   * @return optional password
   */
  public Optional<String> password() {
    return Optional.ofNullable(password);
  }

  /**
   * Returns the optional Bearer token.
   *
   * @return optional token
   */
  public Optional<String> token() {
    return Optional.ofNullable(token);
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (!(obj instanceof RepositoryAuthentication other)) {
      return false;
    }
    return kind == other.kind
        && Objects.equals(username, other.username)
        && Objects.equals(password, other.password)
        && Objects.equals(token, other.token);
  }

  @Override
  public int hashCode() {
    return Objects.hash(kind, username, password, token);
  }

  @Override
  public String toString() {
    return "RepositoryAuthentication[kind=" + kind + ", credentials=<redacted>]";
  }
}
