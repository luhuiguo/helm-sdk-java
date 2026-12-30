// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.cluster;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.function.UnaryOperator;

/**
 * Explicit, immutable Kubernetes cluster connection configuration supporting Bearer tokens, mTLS
 * client certificates, HTTP Basic auth, explicit kubeconfig YAML/paths, path-prefixed API servers,
 * explicit proxies, custom CA PEM or system trust store, and storage driver selection.
 *
 * <p>No ambient {@code ~/.kube/config} or environment variables are read implicitly. Sensitive
 * material is redacted in {@link #toString()}.
 */
public final class ClusterConnection {
  private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(60);
  private static final Duration MAX_TIMEOUT = Duration.ofSeconds(600);

  private final URI serverUrl;
  private final String caCertificatePem;
  private final boolean useSystemTrustStore;
  private final boolean insecureSkipVerify;
  private final ClusterAuthType authType;
  private final String bearerToken;
  private final String clientCertificatePem;
  private final String clientKeyPem;
  private final String username;
  private final String password;
  private final String kubeconfigYaml;
  private final Path kubeconfigPath;
  private final String kubeContext;
  private final URI proxyUrl;
  private final Duration timeout;
  private final int qps;
  private final int burst;
  private final StorageDriver storageDriver;
  private final String sqlConnectionString;
  private final ClusterImpersonation impersonation;

  private ClusterConnection(Builder b) {
    this.serverUrl = b.serverUrl;
    this.caCertificatePem = b.caCertificatePem;
    this.useSystemTrustStore = b.useSystemTrustStore;
    this.insecureSkipVerify = b.insecureSkipVerify;
    this.authType = Objects.requireNonNull(b.authType, "authType");
    this.bearerToken = b.bearerToken;
    this.clientCertificatePem = b.clientCertificatePem;
    this.clientKeyPem = b.clientKeyPem;
    this.username = b.username;
    this.password = b.password;
    this.kubeconfigYaml = b.kubeconfigYaml;
    this.kubeconfigPath = b.kubeconfigPath;
    this.kubeContext = b.kubeContext;
    this.proxyUrl = b.proxyUrl;
    this.timeout = b.timeout == null ? DEFAULT_TIMEOUT : b.timeout;
    if (this.timeout.compareTo(Duration.ofMillis(1)) < 0
        || this.timeout.compareTo(MAX_TIMEOUT) > 0) {
      throw new IllegalArgumentException("timeout must be between 1ms and 600s");
    }
    if (b.qps < 0 || b.qps > 1000) {
      throw new IllegalArgumentException("qps must be in 0..1000");
    }
    if (b.burst < 0 || b.burst > 2000) {
      throw new IllegalArgumentException("burst must be in 0..2000");
    }
    this.qps = b.qps;
    this.burst = b.burst;
    this.storageDriver = b.storageDriver == null ? StorageDriver.SECRET : b.storageDriver;
    this.sqlConnectionString = b.sqlConnectionString;
    this.impersonation = b.impersonation;
    validate();
  }

  private void validate() {
    validateStorage();
    if (authType == ClusterAuthType.KUBECONFIG) {
      validateKubeconfig();
      return;
    }
    if (serverUrl == null || !"https".equalsIgnoreCase(serverUrl.getScheme())) {
      throw new IllegalArgumentException("Explicit HTTPS serverUrl is required");
    }
    if (!insecureSkipVerify && !useSystemTrustStore && isBlank(caCertificatePem)) {
      throw new IllegalArgumentException(
          "Provide caCertificatePem, useSystemTrustStore(true), or insecureSkipVerify(true)");
    }
    validateDirectAuth();
  }

  private void validateStorage() {
    if (storageDriver == StorageDriver.SQL && isBlank(sqlConnectionString)) {
      throw new IllegalArgumentException(
          "sqlConnectionString is required when storageDriver is SQL");
    }
    if (storageDriver != StorageDriver.SQL && !isBlank(sqlConnectionString)) {
      throw new IllegalArgumentException(
          "sqlConnectionString is only permitted when storageDriver is SQL");
    }
  }

  private void validateKubeconfig() {
    if (isBlank(kubeconfigYaml) && kubeconfigPath == null) {
      throw new IllegalArgumentException("KUBECONFIG auth requires kubeconfigYaml or path");
    }
    if (kubeconfigYaml != null && kubeconfigPath != null) {
      throw new IllegalArgumentException(
          "Specify either kubeconfigYaml or kubeconfigPath, not both");
    }
  }

  private void validateDirectAuth() {
    switch (authType) {
      case BEARER_TOKEN -> {
        if (isBlank(bearerToken)) {
          throw new IllegalArgumentException("bearerToken is required for BEARER_TOKEN auth");
        }
      }
      case CLIENT_CERTIFICATE -> {
        if (isBlank(clientCertificatePem) || isBlank(clientKeyPem)) {
          throw new IllegalArgumentException(
              "clientCertificatePem and clientKeyPem are required for CLIENT_CERTIFICATE auth");
        }
      }
      case BASIC_AUTH -> {
        if (isBlank(username) || password == null || password.isEmpty()) {
          throw new IllegalArgumentException("username and password are required for BASIC_AUTH");
        }
      }
      default -> {}
    }
  }

  private static boolean isBlank(String s) {
    return s == null || s.isBlank();
  }

  /**
   * Starts a builder for a direct HTTPS API server connection (supports path-prefixed endpoints
   * such as Rancher {@code https://host/k8s/clusters/c-xxx}).
   *
   * @param serverUrl explicit HTTPS API server URI
   * @return connection builder
   */
  public static Builder builder(URI serverUrl) {
    return new Builder(Objects.requireNonNull(serverUrl, "serverUrl"));
  }

  /**
   * Starts a builder from explicit kubeconfig YAML content (never reads {@code ~/.kube/config}).
   *
   * @param kubeconfigYaml kubeconfig YAML text
   * @return connection builder
   */
  public static Builder fromKubeconfig(String kubeconfigYaml) {
    return new Builder(Objects.requireNonNull(kubeconfigYaml, "kubeconfigYaml"), null);
  }

  /**
   * Builds a connection from explicit kubeconfig YAML content with default options (never reads
   * {@code ~/.kube/config}).
   *
   * @param kubeconfigYaml kubeconfig YAML text
   * @return cluster connection
   */
  public static ClusterConnection ofKubeconfig(String kubeconfigYaml) {
    return fromKubeconfig(kubeconfigYaml).build();
  }

  /**
   * Starts a builder from an explicit kubeconfig file path on the default host filesystem.
   *
   * @param kubeconfigPath absolute path to a kubeconfig file
   * @return connection builder
   */
  public static Builder fromKubeconfigFile(Path kubeconfigPath) {
    return new Builder(null, Objects.requireNonNull(kubeconfigPath, "kubeconfigPath"));
  }

  /**
   * Builds a connection from an explicit kubeconfig file path with default options (never reads
   * {@code ~/.kube/config}).
   *
   * @param kubeconfigPath absolute path to a kubeconfig file
   * @return cluster connection
   */
  public static ClusterConnection ofKubeconfigFile(Path kubeconfigPath) {
    return fromKubeconfigFile(kubeconfigPath).build();
  }

  /**
   * Returns the optional explicit server URI.
   *
   * @return optional server URI
   */
  public Optional<URI> serverUrl() {
    return Optional.ofNullable(serverUrl);
  }

  /**
   * Returns the optional explicit CA certificate PEM bundle.
   *
   * @return optional CA PEM
   */
  public Optional<String> caCertificatePem() {
    return Optional.ofNullable(caCertificatePem);
  }

  /**
   * Whether the OS system trust store is enabled for TLS verification.
   *
   * @return system trust store flag
   */
  public boolean useSystemTrustStore() {
    return useSystemTrustStore;
  }

  /**
   * Whether TLS server certificate verification is explicitly skipped (development only).
   *
   * @return insecure skip verify flag
   */
  public boolean insecureSkipVerify() {
    return insecureSkipVerify;
  }

  /**
   * Returns the authentication mode.
   *
   * @return auth type
   */
  public ClusterAuthType authType() {
    return authType;
  }

  /**
   * Returns the optional bearer token.
   *
   * @return optional bearer token
   */
  public Optional<String> bearerToken() {
    return Optional.ofNullable(bearerToken);
  }

  /**
   * Returns the optional mTLS client certificate PEM.
   *
   * @return optional client cert PEM
   */
  public Optional<String> clientCertificatePem() {
    return Optional.ofNullable(clientCertificatePem);
  }

  /**
   * Returns the optional mTLS client private key PEM.
   *
   * @return optional client key PEM
   */
  public Optional<String> clientKeyPem() {
    return Optional.ofNullable(clientKeyPem);
  }

  /**
   * Returns the optional Basic auth username.
   *
   * @return optional username
   */
  public Optional<String> username() {
    return Optional.ofNullable(username);
  }

  /**
   * Returns the optional Basic auth password.
   *
   * @return optional password
   */
  public Optional<String> password() {
    return Optional.ofNullable(password);
  }

  /**
   * Returns the optional explicit kubeconfig YAML text.
   *
   * @return optional kubeconfig YAML
   */
  public Optional<String> kubeconfigYaml() {
    return Optional.ofNullable(kubeconfigYaml);
  }

  /**
   * Returns the optional explicit kubeconfig file path.
   *
   * @return optional kubeconfig path
   */
  public Optional<Path> kubeconfigPath() {
    return Optional.ofNullable(kubeconfigPath);
  }

  /**
   * Returns the optional kubeconfig context override.
   *
   * @return optional kubeconfig context
   */
  public Optional<String> kubeContext() {
    return Optional.ofNullable(kubeContext);
  }

  /**
   * Returns the optional explicit HTTP/HTTPS proxy URI.
   *
   * @return optional proxy URI
   */
  public Optional<URI> proxyUrl() {
    return Optional.ofNullable(proxyUrl);
  }

  /**
   * Returns the bounded operation timeout.
   *
   * @return timeout duration
   */
  public Duration timeout() {
    return timeout;
  }

  /**
   * Returns configured Kubernetes client QPS (0 uses SDK default 50).
   *
   * @return QPS limit
   */
  public int qps() {
    return qps;
  }

  /**
   * Returns configured Kubernetes client burst (0 uses SDK default 100).
   *
   * @return burst limit
   */
  public int burst() {
    return burst;
  }

  /**
   * Returns the selected Helm release storage driver.
   *
   * @return storage driver
   */
  public StorageDriver storageDriver() {
    return storageDriver;
  }

  /**
   * Optional explicit PostgreSQL connection string when {@link #storageDriver()} is {@link
   * StorageDriver#SQL}.
   *
   * @return optional SQL connection string
   */
  public Optional<String> sqlConnectionString() {
    return Optional.ofNullable(sqlConnectionString);
  }

  /**
   * Optional Kubernetes user impersonation configuration.
   *
   * @return optional impersonation settings
   */
  public Optional<ClusterImpersonation> impersonation() {
    return Optional.ofNullable(impersonation);
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (!(obj instanceof ClusterConnection other)) {
      return false;
    }
    return scalarFieldsEqual(other)
        && credentialsEqual(other)
        && Objects.equals(serverUrl, other.serverUrl)
        && Objects.equals(caCertificatePem, other.caCertificatePem)
        && Objects.equals(proxyUrl, other.proxyUrl)
        && Objects.equals(timeout, other.timeout)
        && Objects.equals(sqlConnectionString, other.sqlConnectionString)
        && Objects.equals(impersonation, other.impersonation);
  }

  private boolean scalarFieldsEqual(ClusterConnection other) {
    return useSystemTrustStore == other.useSystemTrustStore
        && insecureSkipVerify == other.insecureSkipVerify
        && qps == other.qps
        && burst == other.burst
        && authType == other.authType
        && storageDriver == other.storageDriver;
  }

  private boolean credentialsEqual(ClusterConnection other) {
    return Objects.equals(bearerToken, other.bearerToken)
        && Objects.equals(clientCertificatePem, other.clientCertificatePem)
        && Objects.equals(clientKeyPem, other.clientKeyPem)
        && Objects.equals(username, other.username)
        && Objects.equals(password, other.password)
        && Objects.equals(kubeconfigYaml, other.kubeconfigYaml)
        && Objects.equals(kubeconfigPath, other.kubeconfigPath)
        && Objects.equals(kubeContext, other.kubeContext);
  }

  @Override
  public int hashCode() {
    return Objects.hash(
        serverUrl,
        caCertificatePem,
        useSystemTrustStore,
        insecureSkipVerify,
        authType,
        bearerToken,
        clientCertificatePem,
        clientKeyPem,
        username,
        password,
        kubeconfigYaml,
        kubeconfigPath,
        kubeContext,
        proxyUrl,
        timeout,
        qps,
        burst,
        storageDriver,
        sqlConnectionString,
        impersonation);
  }

  @Override
  public String toString() {
    return "ClusterConnection[authType="
        + authType
        + ", storageDriver="
        + storageDriver
        + ", timeout="
        + timeout
        + ", credentials=<redacted>]";
  }

  /** Fluent builder for {@link ClusterConnection}. */
  public static final class Builder {
    private URI serverUrl;
    private String caCertificatePem;
    private boolean useSystemTrustStore;
    private boolean insecureSkipVerify;
    private ClusterAuthType authType;
    private String bearerToken;
    private String clientCertificatePem;
    private String clientKeyPem;
    private String username;
    private String password;
    private String kubeconfigYaml;
    private Path kubeconfigPath;
    private String kubeContext;
    private URI proxyUrl;
    private Duration timeout = DEFAULT_TIMEOUT;
    private int qps;
    private int burst;
    private StorageDriver storageDriver = StorageDriver.SECRET;
    private String sqlConnectionString;
    private ClusterImpersonation impersonation;

    private Builder(URI serverUrl) {
      this.serverUrl = serverUrl;
      this.authType = ClusterAuthType.BEARER_TOKEN;
    }

    private Builder(String kubeconfigYaml, Path kubeconfigPath) {
      this.kubeconfigYaml = kubeconfigYaml;
      this.kubeconfigPath = kubeconfigPath;
      this.authType = ClusterAuthType.KUBECONFIG;
    }

    /**
     * Configures explicit CA certificate PEM roots.
     *
     * @param pem X.509 certificate PEM bundle
     * @return this builder
     */
    public Builder caCertificatePem(String pem) {
      this.caCertificatePem = pem;
      return this;
    }

    /**
     * Enables system trust store verification (for publicly trusted cloud API endpoints).
     *
     * @param useSystemTrustStore flag
     * @return this builder
     */
    public Builder useSystemTrustStore(boolean useSystemTrustStore) {
      this.useSystemTrustStore = useSystemTrustStore;
      return this;
    }

    /**
     * Explicitly disables TLS verification (for local development clusters only).
     *
     * @param insecure flag
     * @return this builder
     */
    public Builder insecureSkipVerify(boolean insecure) {
      this.insecureSkipVerify = insecure;
      return this;
    }

    /**
     * Configures Bearer token authentication.
     *
     * @param token RFC 6750 bearer token
     * @return this builder
     */
    public Builder bearerToken(String token) {
      this.authType = ClusterAuthType.BEARER_TOKEN;
      this.bearerToken = Objects.requireNonNull(token, "token");
      return this;
    }

    /**
     * Configures mutual TLS client certificate authentication.
     *
     * @param certPem client certificate PEM
     * @param keyPem client private key PEM
     * @return this builder
     */
    public Builder clientCertificate(String certPem, String keyPem) {
      this.authType = ClusterAuthType.CLIENT_CERTIFICATE;
      this.clientCertificatePem = Objects.requireNonNull(certPem, "certPem");
      this.clientKeyPem = Objects.requireNonNull(keyPem, "keyPem");
      return this;
    }

    /**
     * Configures HTTP Basic authentication.
     *
     * @param username username
     * @param password password
     * @return this builder
     */
    public Builder basicAuth(String username, String password) {
      this.authType = ClusterAuthType.BASIC_AUTH;
      this.username = Objects.requireNonNull(username, "username");
      this.password = Objects.requireNonNull(password, "password");
      return this;
    }

    /**
     * Selects a specific kubeconfig context name.
     *
     * @param context kubeconfig context name
     * @return this builder
     */
    public Builder kubeContext(String context) {
      this.kubeContext = context;
      return this;
    }

    /**
     * Configures an explicit HTTP/HTTPS proxy URL.
     *
     * @param proxyUrl proxy URI
     * @return this builder
     */
    public Builder proxyUrl(URI proxyUrl) {
      this.proxyUrl = proxyUrl;
      return this;
    }

    /**
     * Sets operation timeout (1ms through 600s).
     *
     * @param timeout duration
     * @return this builder
     */
    public Builder timeout(Duration timeout) {
      this.timeout = Objects.requireNonNull(timeout, "timeout");
      return this;
    }

    /**
     * Sets client-go QPS and burst rate limits.
     *
     * @param qps queries per second (1..1000)
     * @param burst burst size (1..2000)
     * @return this builder
     */
    public Builder rateLimit(int qps, int burst) {
      this.qps = qps;
      this.burst = burst;
      return this;
    }

    /**
     * Selects Helm release storage driver ({@link StorageDriver#SECRET}, {@link
     * StorageDriver#CONFIGMAP}, or {@link StorageDriver#SQL}).
     *
     * @param driver storage driver
     * @return this builder
     */
    public Builder storageDriver(StorageDriver driver) {
      this.storageDriver = Objects.requireNonNull(driver, "driver");
      return this;
    }

    /**
     * Configures the Helm SQL release storage backend (PostgreSQL) with an explicit DSN and selects
     * {@link StorageDriver#SQL}.
     *
     * @param connectionString explicit PostgreSQL DSN (redacted in {@code toString()})
     * @return this builder
     */
    public Builder sqlStorage(String connectionString) {
      this.storageDriver = StorageDriver.SQL;
      this.sqlConnectionString = Objects.requireNonNull(connectionString, "connectionString");
      return this;
    }

    /**
     * Replaces or clears ({@code null}) explicit Kubernetes user impersonation headers for all
     * cluster API calls.
     *
     * @param impersonation impersonation settings, or {@code null} to clear
     * @return this builder
     */
    public Builder impersonation(ClusterImpersonation impersonation) {
      this.impersonation = impersonation;
      return this;
    }

    /**
     * Replaces Kubernetes user impersonation headers for {@code userName} using a lambda builder
     * operator.
     *
     * @param userName Kubernetes username to impersonate
     * @param configurer impersonation builder operator that must return the supplied builder
     *     instance
     * @return this builder
     */
    public Builder impersonation(
        String userName, UnaryOperator<ClusterImpersonation.Builder> configurer) {
      Objects.requireNonNull(configurer, "configurer");
      ClusterImpersonation.Builder builder = ClusterImpersonation.builder(userName);
      ClusterImpersonation.Builder updated =
          Objects.requireNonNull(configurer.apply(builder), "configurer returned null builder");
      if (updated != builder) {
        throw new IllegalArgumentException(
            "configurer must return the supplied builder instance; use impersonation(...) to"
                + " replace it");
      }
      this.impersonation = updated.build();
      return this;
    }

    /**
     * Builds the immutable {@link ClusterConnection}.
     *
     * @return cluster connection
     */
    public ClusterConnection build() {
      return new ClusterConnection(this);
    }
  }
}
