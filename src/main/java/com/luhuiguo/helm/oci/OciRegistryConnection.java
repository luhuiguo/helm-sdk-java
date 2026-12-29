// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.oci;

import com.luhuiguo.helm.repository.RepositoryAuthentication;
import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Explicit OCI chart registry connection configuration. Uses isolated per-request ORAS credentials
 * with zero ambient Docker or Helm credential-store fallback, supports GCR/GAR {@code /v2/token}
 * auth realms, and follows controlled 3xx blob redirects without forwarding {@code Authorization}
 * headers.
 */
public final class OciRegistryConnection {
  private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(60);
  private static final Duration MAX_TIMEOUT = Duration.ofSeconds(120);

  private final URI registryUrl;
  private final String repository;
  private final RepositoryAuthentication authentication;
  private final String caCertificatePem;
  private final URI authRealm;
  private final boolean allowInsecureHttp;
  private final boolean allowBlobRedirects;
  private final Set<URI> allowedBlobOrigins;
  private final URI proxyUrl;
  private final Duration timeout;

  private OciRegistryConnection(Builder b) {
    this.registryUrl = Objects.requireNonNull(b.registryUrl, "registryUrl");
    String scheme = registryUrl.getScheme();
    if (!"https".equalsIgnoreCase(scheme)
        && !("http".equalsIgnoreCase(scheme) && b.allowInsecureHttp)) {
      throw new IllegalArgumentException(
          "registryUrl must use https unless allowInsecureHttp(true) is set");
    }
    Objects.requireNonNull(b.repository, "repository");
    if (b.repository.isBlank()) {
      throw new IllegalArgumentException("repository must not be blank");
    }
    this.repository = b.repository.trim();
    this.authentication =
        b.authentication == null ? RepositoryAuthentication.anonymous() : b.authentication;
    this.caCertificatePem = b.caCertificatePem;
    this.authRealm = b.authRealm;
    this.allowInsecureHttp = b.allowInsecureHttp;
    this.allowBlobRedirects = b.allowBlobRedirects;
    this.allowedBlobOrigins = Set.copyOf(b.allowedBlobOrigins);
    this.proxyUrl = b.proxyUrl;
    this.timeout = b.timeout == null ? DEFAULT_TIMEOUT : b.timeout;
    if (this.timeout.toMillis() < 1 || this.timeout.compareTo(MAX_TIMEOUT) > 0) {
      throw new IllegalArgumentException("timeout must be 1ms..120s");
    }
  }

  /**
   * Starts a builder for an OCI chart repository connection.
   *
   * @param registryUrl registry base URI (e.g., {@code https://ghcr.io})
   * @param repository repository path (e.g., {@code org/charts/demo})
   * @return connection builder
   */
  public static Builder builder(URI registryUrl, String repository) {
    return new Builder(registryUrl, repository);
  }

  /**
   * Returns registry base URI.
   *
   * @return registry URI
   */
  public URI registryUrl() {
    return registryUrl;
  }

  /**
   * Returns OCI repository path.
   *
   * @return repository path
   */
  public String repository() {
    return repository;
  }

  /**
   * Returns explicit authentication.
   *
   * @return authentication
   */
  public RepositoryAuthentication authentication() {
    return authentication;
  }

  /**
   * Returns optional CA certificate PEM bundle.
   *
   * @return optional CA PEM
   */
  public Optional<String> caCertificatePem() {
    return Optional.ofNullable(caCertificatePem);
  }

  /**
   * Returns optional pinned Bearer token realm URI (e.g., {@code https://gcr.io/v2/token}).
   *
   * @return optional auth realm
   */
  public Optional<URI> authRealm() {
    return Optional.ofNullable(authRealm);
  }

  /**
   * Whether plaintext HTTP is permitted (local/test registries).
   *
   * @return insecure HTTP flag
   */
  public boolean allowInsecureHttp() {
    return allowInsecureHttp;
  }

  /**
   * Whether 3xx CDN/object-storage blob redirects are followed (default {@code true}).
   *
   * @return blob redirect flag
   */
  public boolean allowBlobRedirects() {
    return allowBlobRedirects;
  }

  /**
   * Optional allowlist restricting blob redirect target origins (empty permits any HTTPS redirect
   * target without forwarding credentials).
   *
   * @return immutable set of allowed origins
   */
  public Set<URI> allowedBlobOrigins() {
    return allowedBlobOrigins;
  }

  /**
   * Optional HTTP/HTTPS proxy URI.
   *
   * @return optional proxy URI
   */
  public Optional<URI> proxyUrl() {
    return Optional.ofNullable(proxyUrl);
  }

  /**
   * Returns operation timeout.
   *
   * @return timeout duration
   */
  public Duration timeout() {
    return timeout;
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (!(obj instanceof OciRegistryConnection other)) {
      return false;
    }
    return allowInsecureHttp == other.allowInsecureHttp
        && allowBlobRedirects == other.allowBlobRedirects
        && registryUrl.equals(other.registryUrl)
        && repository.equals(other.repository)
        && authentication.equals(other.authentication)
        && Objects.equals(caCertificatePem, other.caCertificatePem)
        && Objects.equals(authRealm, other.authRealm)
        && allowedBlobOrigins.equals(other.allowedBlobOrigins)
        && Objects.equals(proxyUrl, other.proxyUrl)
        && timeout.equals(other.timeout);
  }

  @Override
  public int hashCode() {
    return Objects.hash(
        registryUrl,
        repository,
        authentication,
        caCertificatePem,
        authRealm,
        allowInsecureHttp,
        allowBlobRedirects,
        allowedBlobOrigins,
        proxyUrl,
        timeout);
  }

  @Override
  public String toString() {
    return "OciRegistryConnection[registryUrl="
        + registryUrl
        + ", repository="
        + repository
        + ", auth="
        + authentication
        + ", allowBlobRedirects="
        + allowBlobRedirects
        + "]";
  }

  /** Fluent builder for {@link OciRegistryConnection}. */
  public static final class Builder {
    private final URI registryUrl;
    private final String repository;
    private RepositoryAuthentication authentication = RepositoryAuthentication.anonymous();
    private String caCertificatePem;
    private URI authRealm;
    private boolean allowInsecureHttp;
    private boolean allowBlobRedirects = true;
    private final Set<URI> allowedBlobOrigins = new LinkedHashSet<>();
    private URI proxyUrl;
    private Duration timeout = DEFAULT_TIMEOUT;

    private Builder(URI registryUrl, String repository) {
      this.registryUrl = Objects.requireNonNull(registryUrl, "registryUrl");
      this.repository = Objects.requireNonNull(repository, "repository");
    }

    /**
     * Sets registry authentication.
     *
     * @param authentication auth configuration
     * @return this builder
     */
    public Builder authentication(RepositoryAuthentication authentication) {
      this.authentication = Objects.requireNonNull(authentication, "authentication");
      return this;
    }

    /**
     * Sets custom CA certificate PEM.
     *
     * @param pem CA certificate PEM
     * @return this builder
     */
    public Builder caCertificatePem(String pem) {
      this.caCertificatePem = pem;
      return this;
    }

    /**
     * Pins an explicit HTTPS Bearer token realm (supports {@code /v2/token} endpoints such as
     * GCR/GAR).
     *
     * @param realm HTTPS realm URI
     * @return this builder
     */
    public Builder authRealm(URI realm) {
      this.authRealm = realm;
      return this;
    }

    /**
     * Permits plaintext HTTP for local/test registries.
     *
     * @param allow flag
     * @return this builder
     */
    public Builder allowInsecureHttp(boolean allow) {
      this.allowInsecureHttp = allow;
      return this;
    }

    /**
     * Enables or disables following 3xx blob redirects (default {@code true}).
     *
     * @param allow flag
     * @return this builder
     */
    public Builder allowBlobRedirects(boolean allow) {
      this.allowBlobRedirects = allow;
      return this;
    }

    /**
     * Restricts 3xx blob redirects to explicitly listed HTTPS origins.
     *
     * @param origin allowed origin URI
     * @return this builder
     */
    public Builder addAllowedBlobOrigin(URI origin) {
      this.allowedBlobOrigins.add(Objects.requireNonNull(origin, "origin"));
      return this;
    }

    /**
     * Configures an explicit HTTP/HTTPS proxy.
     *
     * @param proxyUrl proxy URI
     * @return this builder
     */
    public Builder proxyUrl(URI proxyUrl) {
      this.proxyUrl = proxyUrl;
      return this;
    }

    /**
     * Sets timeout (1ms through 120s).
     *
     * @param timeout timeout duration
     * @return this builder
     */
    public Builder timeout(Duration timeout) {
      this.timeout = Objects.requireNonNull(timeout, "timeout");
      return this;
    }

    /**
     * Builds the immutable connection.
     *
     * @return OCI registry connection
     */
    public OciRegistryConnection build() {
      return new OciRegistryConnection(this);
    }
  }
}
