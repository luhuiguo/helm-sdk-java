// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.repository;

import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Explicit connection settings for a classic HTTP(S) Helm chart repository. Supports controlled 3xx
 * redirects (stripping credentials on cross-origin hops), same-origin chart URLs outside {@code
 * baseUrl}, gzipped {@code index.yaml}, explicit CA PEM, and optional proxy.
 */
public final class RepositoryConnection {
  private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(30);
  private static final Duration MAX_TIMEOUT = Duration.ofSeconds(120);

  private final URI baseUrl;
  private final RepositoryAuthentication authentication;
  private final String caCertificatePem;
  private final String clientCertificatePem;
  private final String clientKeyPem;
  private final boolean insecureSkipVerify;
  private final boolean allowInsecureHttp;
  private final boolean allowRedirects;
  private final Set<URI> allowedArtifactOrigins;
  private final URI proxyUrl;
  private final Duration timeout;

  private RepositoryConnection(Builder b) {
    this.baseUrl = validateHttpUri(b.baseUrl, "baseUrl", b.allowInsecureHttp, false);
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
    this.allowInsecureHttp = b.allowInsecureHttp;
    this.allowRedirects = b.allowRedirects;
    for (URI origin : b.allowedArtifactOrigins) {
      validateHttpUri(origin, "allowedArtifactOrigins", b.allowInsecureHttp, true);
    }
    this.allowedArtifactOrigins = Set.copyOf(b.allowedArtifactOrigins);
    this.proxyUrl = b.proxyUrl;
    this.timeout = b.timeout == null ? DEFAULT_TIMEOUT : b.timeout;
    if (this.timeout.toMillis() < 1 || this.timeout.compareTo(MAX_TIMEOUT) > 0) {
      throw new IllegalArgumentException("timeout must be 1ms..120s");
    }
  }

  private static URI validateHttpUri(
      URI uri, String field, boolean allowInsecureHttp, boolean originOnly) {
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
    if (originOnly
        && uri.getRawPath() != null
        && !uri.getRawPath().isEmpty()
        && !"/".equals(uri.getRawPath())) {
      throw new IllegalArgumentException(field + " must be an origin without a path");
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
   * Starts a builder for a classic Helm chart repository connection.
   *
   * @param baseUrl repository base URL hosting {@code index.yaml}
   * @return connection builder
   */
  public static Builder builder(URI baseUrl) {
    return new Builder(baseUrl);
  }

  /**
   * Returns the repository base URL.
   *
   * @return base URI
   */
  public URI baseUrl() {
    return baseUrl;
  }

  /**
   * Returns the explicit authentication setting.
   *
   * @return authentication
   */
  public RepositoryAuthentication authentication() {
    return authentication;
  }

  /**
   * Returns optional custom CA certificate PEM.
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
   * Whether plaintext HTTP is explicitly permitted (local/test use).
   *
   * @return insecure HTTP flag
   */
  public boolean allowInsecureHttp() {
    return allowInsecureHttp;
  }

  /**
   * Whether controlled 3xx redirects are followed (defaults to {@code true}; credentials are never
   * forwarded across origins).
   *
   * @return redirect flag
   */
  public boolean allowRedirects() {
    return allowRedirects;
  }

  /**
   * Returns explicitly permitted additional artifact download origins.
   *
   * @return immutable set of origins
   */
  public Set<URI> allowedArtifactOrigins() {
    return allowedArtifactOrigins;
  }

  /**
   * Returns optional proxy URI.
   *
   * @return optional proxy URI
   */
  public Optional<URI> proxyUrl() {
    return Optional.ofNullable(proxyUrl);
  }

  /**
   * Returns the network timeout.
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
    if (!(obj instanceof RepositoryConnection other)) {
      return false;
    }
    return allowInsecureHttp == other.allowInsecureHttp
        && insecureSkipVerify == other.insecureSkipVerify
        && allowRedirects == other.allowRedirects
        && baseUrl.equals(other.baseUrl)
        && authentication.equals(other.authentication)
        && Objects.equals(caCertificatePem, other.caCertificatePem)
        && Objects.equals(clientCertificatePem, other.clientCertificatePem)
        && Objects.equals(clientKeyPem, other.clientKeyPem)
        && allowedArtifactOrigins.equals(other.allowedArtifactOrigins)
        && Objects.equals(proxyUrl, other.proxyUrl)
        && timeout.equals(other.timeout);
  }

  @Override
  public int hashCode() {
    return Objects.hash(
        baseUrl,
        authentication,
        caCertificatePem,
        clientCertificatePem,
        clientKeyPem,
        insecureSkipVerify,
        allowInsecureHttp,
        allowRedirects,
        allowedArtifactOrigins,
        proxyUrl,
        timeout);
  }

  @Override
  public String toString() {
    return "RepositoryConnection[baseUrl="
        + safeUriSummary(baseUrl)
        + ", auth="
        + authentication
        + ", allowRedirects="
        + allowRedirects
        + ", timeout="
        + timeout
        + "]";
  }

  /** Fluent builder for {@link RepositoryConnection}. */
  public static final class Builder {
    private final URI baseUrl;
    private RepositoryAuthentication authentication = RepositoryAuthentication.anonymous();
    private String caCertificatePem;
    private String clientCertificatePem;
    private String clientKeyPem;
    private boolean insecureSkipVerify;
    private boolean allowInsecureHttp;
    private boolean allowRedirects = true;
    private final Set<URI> allowedArtifactOrigins = new LinkedHashSet<>();
    private URI proxyUrl;
    private Duration timeout = DEFAULT_TIMEOUT;

    private Builder(URI baseUrl) {
      this.baseUrl = Objects.requireNonNull(baseUrl, "baseUrl");
    }

    /**
     * Sets repository authentication.
     *
     * @param authentication auth setting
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
     * Explicitly permits plaintext HTTP (for local/test repositories).
     *
     * @param allow flag
     * @return this builder
     */
    public Builder allowInsecureHttp(boolean allow) {
      this.allowInsecureHttp = allow;
      return this;
    }

    /**
     * Enables or disables controlled 3xx redirect following. Defaults to {@code true}.
     *
     * @param allow flag
     * @return this builder
     */
    public Builder allowRedirects(boolean allow) {
      this.allowRedirects = allow;
      return this;
    }

    /**
     * Adds an explicitly allowed secondary artifact origin (e.g., CDN/releases host).
     *
     * @param origin scheme+host(+port) URI
     * @return this builder
     */
    public Builder addAllowedArtifactOrigin(URI origin) {
      this.allowedArtifactOrigins.add(Objects.requireNonNull(origin, "origin"));
      return this;
    }

    /**
     * Sets an explicit HTTP/HTTPS proxy.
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
     * Builds the immutable {@link RepositoryConnection}.
     *
     * @return repository connection
     */
    public RepositoryConnection build() {
      return new RepositoryConnection(this);
    }
  }
}
