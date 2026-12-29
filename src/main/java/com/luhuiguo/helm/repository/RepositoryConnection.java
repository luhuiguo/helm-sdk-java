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
  private final boolean allowInsecureHttp;
  private final boolean allowRedirects;
  private final Set<URI> allowedArtifactOrigins;
  private final URI proxyUrl;
  private final Duration timeout;

  private RepositoryConnection(Builder b) {
    this.baseUrl = Objects.requireNonNull(b.baseUrl, "baseUrl");
    String scheme = baseUrl.getScheme();
    if (!"https".equalsIgnoreCase(scheme)
        && !("http".equalsIgnoreCase(scheme) && b.allowInsecureHttp)) {
      throw new IllegalArgumentException(
          "Repository baseUrl must use https unless allowInsecureHttp(true) is set");
    }
    this.authentication =
        b.authentication == null ? RepositoryAuthentication.anonymous() : b.authentication;
    this.caCertificatePem = b.caCertificatePem;
    this.allowInsecureHttp = b.allowInsecureHttp;
    this.allowRedirects = b.allowRedirects;
    this.allowedArtifactOrigins = Set.copyOf(b.allowedArtifactOrigins);
    this.proxyUrl = b.proxyUrl;
    this.timeout = b.timeout == null ? DEFAULT_TIMEOUT : b.timeout;
    if (this.timeout.toMillis() < 1 || this.timeout.compareTo(MAX_TIMEOUT) > 0) {
      throw new IllegalArgumentException("timeout must be 1ms..120s");
    }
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
        && allowRedirects == other.allowRedirects
        && baseUrl.equals(other.baseUrl)
        && authentication.equals(other.authentication)
        && Objects.equals(caCertificatePem, other.caCertificatePem)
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
        allowInsecureHttp,
        allowRedirects,
        allowedArtifactOrigins,
        proxyUrl,
        timeout);
  }

  @Override
  public String toString() {
    return "RepositoryConnection[baseUrl="
        + baseUrl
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
