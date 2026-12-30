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
  private final String clientCertificatePem;
  private final String clientKeyPem;
  private final boolean insecureSkipVerify;
  private final URI authRealm;
  private final boolean allowInsecureHttp;
  private final boolean allowBlobRedirects;
  private final Set<URI> allowedBlobOrigins;
  private final URI proxyUrl;
  private final Duration timeout;

  private OciRegistryConnection(Builder b) {
    this.registryUrl = validateRegistryUri(b.registryUrl, "registryUrl", b.allowInsecureHttp);
    Objects.requireNonNull(b.repository, "repository");
    if (b.repository.isBlank()) {
      throw new IllegalArgumentException("repository must not be blank");
    }
    this.repository = b.repository.trim();
    this.authentication =
        b.authentication == null ? RepositoryAuthentication.anonymous() : b.authentication;
    this.caCertificatePem = b.caCertificatePem;
    boolean hasCert = b.clientCertificatePem != null && !b.clientCertificatePem.isBlank();
    boolean hasKey = b.clientKeyPem != null && !b.clientKeyPem.isBlank();
    if (hasCert != hasKey) {
      throw new IllegalArgumentException(
          "clientCertificatePem and clientKeyPem must be provided together");
    }
    this.clientCertificatePem = hasCert ? b.clientCertificatePem : null;
    this.clientKeyPem = hasKey ? b.clientKeyPem : null;
    this.insecureSkipVerify = b.insecureSkipVerify;
    this.authRealm =
        b.authRealm == null ? null : validateHttpsOriginOrEndpoint(b.authRealm, "authRealm");
    this.allowInsecureHttp = b.allowInsecureHttp;
    this.allowBlobRedirects = b.allowBlobRedirects;
    for (URI origin : b.allowedBlobOrigins) {
      validateHttpsOriginOrEndpoint(origin, "allowedBlobOrigins");
    }
    this.allowedBlobOrigins = Set.copyOf(b.allowedBlobOrigins);
    this.proxyUrl = b.proxyUrl;
    this.timeout = b.timeout == null ? DEFAULT_TIMEOUT : b.timeout;
    if (this.timeout.toMillis() < 1 || this.timeout.compareTo(MAX_TIMEOUT) > 0) {
      throw new IllegalArgumentException("timeout must be 1ms..120s");
    }
  }

  private static URI validateRegistryUri(URI uri, String field, boolean allowInsecureHttp) {
    Objects.requireNonNull(uri, field);
    String scheme = uri.getScheme();
    if (!"https".equalsIgnoreCase(scheme)
        && !("http".equalsIgnoreCase(scheme) && allowInsecureHttp)) {
      throw new IllegalArgumentException(
          field + " must use https unless allowInsecureHttp(true) is set");
    }
    if (uri.getHost() == null || uri.getHost().isBlank()) {
      throw new IllegalArgumentException(field + " must include a non-empty host");
    }
    if (uri.getRawUserInfo() != null) {
      throw new IllegalArgumentException(
          field + " must not embed userinfo credentials; use RepositoryAuthentication instead");
    }
    if (uri.getRawQuery() != null || uri.getRawFragment() != null) {
      throw new IllegalArgumentException(field + " must not contain query or fragment components");
    }
    return uri;
  }

  private static URI validateHttpsOriginOrEndpoint(URI uri, String field) {
    Objects.requireNonNull(uri, field);
    if (!"https".equalsIgnoreCase(uri.getScheme())) {
      throw new IllegalArgumentException(field + " must use https");
    }
    if (uri.getHost() == null || uri.getHost().isBlank()) {
      throw new IllegalArgumentException(field + " must include a non-empty host");
    }
    if (uri.getRawUserInfo() != null) {
      throw new IllegalArgumentException(field + " must not embed userinfo credentials");
    }
    if (uri.getRawFragment() != null) {
      throw new IllegalArgumentException(field + " must not contain a fragment component");
    }
    return uri;
  }

  private static String safeUriSummary(URI uri) {
    StringBuilder sb = new StringBuilder();
    sb.append(uri.getScheme()).append("://").append(uri.getHost());
    if (uri.getPort() != -1) {
      sb.append(':').append(uri.getPort());
    }
    if (uri.getRawPath() != null) {
      sb.append(uri.getRawPath());
    }
    return sb.toString();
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
   * Returns optional mTLS client certificate PEM.
   *
   * @return optional client certificate PEM
   */
  public Optional<String> clientCertificatePem() {
    return Optional.ofNullable(clientCertificatePem);
  }

  /**
   * Returns optional mTLS client private key PEM.
   *
   * @return optional client key PEM
   */
  public Optional<String> clientKeyPem() {
    return Optional.ofNullable(clientKeyPem);
  }

  /**
   * Whether TLS server certificate verification is explicitly skipped (non-production/test only).
   *
   * @return insecureSkipVerify flag
   */
  public boolean insecureSkipVerify() {
    return insecureSkipVerify;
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
        && insecureSkipVerify == other.insecureSkipVerify
        && allowBlobRedirects == other.allowBlobRedirects
        && registryUrl.equals(other.registryUrl)
        && repository.equals(other.repository)
        && authentication.equals(other.authentication)
        && Objects.equals(caCertificatePem, other.caCertificatePem)
        && Objects.equals(clientCertificatePem, other.clientCertificatePem)
        && Objects.equals(clientKeyPem, other.clientKeyPem)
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
        clientCertificatePem,
        clientKeyPem,
        insecureSkipVerify,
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
        + safeUriSummary(registryUrl)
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
    private String clientCertificatePem;
    private String clientKeyPem;
    private boolean insecureSkipVerify;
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
     * Configures mutual TLS (mTLS) client certificate and private key PEM material.
     *
     * @param certPem client certificate PEM
     * @param keyPem client private key PEM
     * @return this builder
     */
    public Builder clientCertificate(String certPem, String keyPem) {
      this.clientCertificatePem = Objects.requireNonNull(certPem, "certPem");
      this.clientKeyPem = Objects.requireNonNull(keyPem, "keyPem");
      return this;
    }

    /**
     * Explicitly skips TLS server certificate verification (test/isolated environments only).
     *
     * @param insecure flag
     * @return this builder
     */
    public Builder insecureSkipVerify(boolean insecure) {
      this.insecureSkipVerify = insecure;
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
