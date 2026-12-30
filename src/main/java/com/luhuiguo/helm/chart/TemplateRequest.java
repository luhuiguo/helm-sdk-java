// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.chart;

import com.luhuiguo.helm.ChartSource;
import com.luhuiguo.helm.ValuesInput;
import com.luhuiguo.helm.cluster.ClusterConnection;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.UnaryOperator;

/**
 * Request to render a Helm chart (offline by default, or with read-only cluster {@code lookup} when
 * {@link #clusterConnection()} is provided) supporting layered values, simulated Kubernetes
 * capabilities, upgrade/revision simulation, CRD inclusion, {@code skipTests}, exact/glob {@code
 * showOnly} filtering, and declarative {@link PostRenderer} transformations.
 */
public final class TemplateRequest {
  private final ChartSource source;
  private final String releaseName;
  private final String namespace;
  private final ValuesInput values;
  private final String kubeVersion;
  private final List<String> apiVersions;
  private final boolean isUpgrade;
  private final int revision;
  private final boolean includeCrds;
  private final boolean skipSchemaValidation;
  private final boolean strict;
  private final boolean enableDns;
  private final boolean subNotes;
  private final boolean skipTests;
  private final List<String> showOnly;
  private final ClusterConnection clusterConnection;
  private final PostRenderer postRenderer;
  private final Duration timeout;

  private TemplateRequest(Builder builder) {
    this.source = Objects.requireNonNull(builder.source, "source");
    this.releaseName = requireNonBlank(builder.releaseName, "releaseName");
    this.namespace = requireNonBlank(builder.namespace, "namespace");
    this.values = builder.values == null ? ValuesInput.empty() : builder.values;
    this.kubeVersion = builder.kubeVersion;
    this.apiVersions = List.copyOf(builder.apiVersions);
    this.isUpgrade = builder.isUpgrade;
    if (builder.revision < 0) {
      throw new IllegalArgumentException("revision must be >= 0");
    }
    this.revision = builder.revision;
    this.includeCrds = builder.includeCrds;
    this.skipSchemaValidation = builder.skipSchemaValidation;
    this.strict = builder.strict;
    this.enableDns = builder.enableDns;
    this.subNotes = builder.subNotes;
    this.skipTests = builder.skipTests;
    this.showOnly = List.copyOf(builder.showOnly);
    this.clusterConnection = builder.clusterConnection;
    this.postRenderer = builder.postRenderer;
    if (builder.timeout != null
        && (builder.timeout.toMillis() < 1 || builder.timeout.toMillis() > 600_000)) {
      throw new IllegalArgumentException("timeout must be 1ms..600s");
    }
    this.timeout = builder.timeout;
  }

  private static String requireNonBlank(String value, String field) {
    Objects.requireNonNull(value, field);
    if (value.isBlank()) {
      throw new IllegalArgumentException(field + " must not be blank");
    }
    return value;
  }

  /**
   * Starts a builder with the required chart source, release name, and namespace.
   *
   * @param source chart source (directory, archive path, or in-memory archive bytes)
   * @param releaseName Helm release name
   * @param namespace Kubernetes namespace
   * @return template request builder
   */
  public static Builder builder(ChartSource source, String releaseName, String namespace) {
    return new Builder(source, releaseName, namespace);
  }

  /**
   * Returns the chart source.
   *
   * @return chart source
   */
  public ChartSource source() {
    return source;
  }

  /**
   * Returns the release name.
   *
   * @return release name
   */
  public String releaseName() {
    return releaseName;
  }

  /**
   * Returns the namespace.
   *
   * @return namespace
   */
  public String namespace() {
    return namespace;
  }

  /**
   * Returns the supplied values overrides.
   *
   * @return values input
   */
  public ValuesInput values() {
    return values;
  }

  /**
   * Returns optional simulated Kubernetes version (e.g., {@code v1.35.0}).
   *
   * @return optional Kubernetes version
   */
  public Optional<String> kubeVersion() {
    return Optional.ofNullable(kubeVersion);
  }

  /**
   * Returns additional simulated Kubernetes API versions for {@code .Capabilities.APIVersions}.
   *
   * @return immutable list of API versions
   */
  public List<String> apiVersions() {
    return apiVersions;
  }

  /**
   * Whether to render with {@code .Release.IsUpgrade=true}.
   *
   * @return upgrade flag
   */
  public boolean isUpgrade() {
    return isUpgrade;
  }

  /**
   * Simulated revision number (0 defaults to 1).
   *
   * @return revision number
   */
  public int revision() {
    return revision;
  }

  /**
   * Whether to include untemplated chart CRD files in the result.
   *
   * @return include CRDs flag
   */
  public boolean includeCrds() {
    return includeCrds;
  }

  /**
   * Whether to bypass {@code values.schema.json} validation.
   *
   * @return skip schema validation flag
   */
  public boolean skipSchemaValidation() {
    return skipSchemaValidation;
  }

  /**
   * Whether template rendering fails immediately when referencing an undefined variable.
   *
   * @return strict mode flag
   */
  public boolean strict() {
    return strict;
  }

  /**
   * Whether DNS lookups (such as {@code getHostByName}) are enabled during template rendering.
   *
   * @return enableDns flag
   */
  public boolean enableDns() {
    return enableDns;
  }

  /**
   * Whether subchart {@code NOTES.txt} files are concatenated into rendered notes.
   *
   * @return subNotes flag
   */
  public boolean subNotes() {
    return subNotes;
  }

  /**
   * Whether Helm test hooks are excluded from rendered hooks ({@code helm template --skip-tests}).
   *
   * @return skipTests flag
   */
  public boolean skipTests() {
    return skipTests;
  }

  /**
   * Optional read-only cluster connection enabling cluster-aware {@code lookup} template functions
   * and live cluster capability discovery.
   *
   * @return optional cluster connection
   */
  public Optional<ClusterConnection> clusterConnection() {
    return Optional.ofNullable(clusterConnection);
  }

  /**
   * Optional declarative post-renderer applied to rendered templates.
   *
   * @return optional post-renderer
   */
  public Optional<PostRenderer> postRenderer() {
    return Optional.ofNullable(postRenderer);
  }

  /**
   * Optional list of exact or glob template paths to render selectively (e.g., {@code
   * templates/workloads/*.yaml}).
   *
   * @return immutable list of template paths or glob patterns
   */
  public List<String> showOnly() {
    return showOnly;
  }

  /**
   * Optional per-call render timeout.
   *
   * @return optional timeout
   */
  public Optional<Duration> timeout() {
    return Optional.ofNullable(timeout);
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (!(obj instanceof TemplateRequest other)) {
      return false;
    }
    return flagsEqual(other)
        && source.equals(other.source)
        && releaseName.equals(other.releaseName)
        && namespace.equals(other.namespace)
        && values.equals(other.values)
        && Objects.equals(kubeVersion, other.kubeVersion)
        && apiVersions.equals(other.apiVersions)
        && showOnly.equals(other.showOnly)
        && Objects.equals(clusterConnection, other.clusterConnection)
        && Objects.equals(postRenderer, other.postRenderer)
        && Objects.equals(timeout, other.timeout);
  }

  private boolean flagsEqual(TemplateRequest other) {
    return isUpgrade == other.isUpgrade
        && revision == other.revision
        && includeCrds == other.includeCrds
        && skipSchemaValidation == other.skipSchemaValidation
        && strict == other.strict
        && enableDns == other.enableDns
        && subNotes == other.subNotes
        && skipTests == other.skipTests;
  }

  @Override
  public int hashCode() {
    return Objects.hash(
        source,
        releaseName,
        namespace,
        values,
        kubeVersion,
        apiVersions,
        isUpgrade,
        revision,
        includeCrds,
        skipSchemaValidation,
        strict,
        enableDns,
        subNotes,
        skipTests,
        showOnly,
        clusterConnection,
        postRenderer,
        timeout);
  }

  @Override
  public String toString() {
    return "TemplateRequest[source="
        + source
        + ", releaseName="
        + releaseName
        + ", namespace="
        + namespace
        + ", values="
        + values
        + "]";
  }

  /** Fluent builder for {@link TemplateRequest}. */
  public static final class Builder {
    private final ChartSource source;
    private final String releaseName;
    private final String namespace;
    private ValuesInput values = ValuesInput.empty();
    private String kubeVersion;
    private final List<String> apiVersions = new ArrayList<>();
    private boolean isUpgrade;
    private int revision;
    private boolean includeCrds;
    private boolean skipSchemaValidation;
    private boolean strict;
    private boolean enableDns;
    private boolean subNotes;
    private boolean skipTests;
    private final List<String> showOnly = new ArrayList<>();
    private ClusterConnection clusterConnection;
    private PostRenderer postRenderer;
    private Duration timeout;

    private Builder(ChartSource source, String releaseName, String namespace) {
      this.source = Objects.requireNonNull(source, "source");
      this.releaseName = Objects.requireNonNull(releaseName, "releaseName");
      this.namespace = Objects.requireNonNull(namespace, "namespace");
    }

    /**
     * Replaces structured/layered values overrides.
     *
     * @param values values input
     * @return this builder
     */
    public Builder values(ValuesInput values) {
      this.values = Objects.requireNonNull(values, "values");
      return this;
    }

    /**
     * Incrementally modifies values overrides starting from the current {@link ValuesInput}
     * snapshot (or an empty builder if none has been configured).
     *
     * @param configurer values builder operator that must return the supplied builder instance
     * @return this builder
     */
    public Builder configureValues(UnaryOperator<ValuesInput.Builder> configurer) {
      Objects.requireNonNull(configurer, "configurer");
      ValuesInput.Builder builder =
          this.values == null ? ValuesInput.builder() : this.values.toBuilder();
      ValuesInput.Builder updated =
          Objects.requireNonNull(configurer.apply(builder), "configurer returned null builder");
      if (updated != builder) {
        throw new IllegalArgumentException(
            "configurer must return the supplied builder instance; use values(...) to replace it");
      }
      this.values = updated.build();
      return this;
    }

    /**
     * Replaces values overrides with a single YAML string.
     *
     * @param yaml YAML string
     * @return this builder
     */
    public Builder valuesYaml(String yaml) {
      this.values = ValuesInput.ofYaml(yaml);
      return this;
    }

    /**
     * Replaces values overrides with a Java map.
     *
     * @param map values map
     * @return this builder
     */
    public Builder values(java.util.Map<String, Object> map) {
      this.values = ValuesInput.ofMap(map);
      return this;
    }

    /**
     * Sets simulated Kubernetes version.
     *
     * @param kubeVersion version string such as {@code v1.35.0}
     * @return this builder
     */
    public Builder kubeVersion(String kubeVersion) {
      this.kubeVersion = kubeVersion;
      return this;
    }

    /**
     * Adds a simulated Kubernetes API version.
     *
     * @param apiVersion API version string
     * @return this builder
     */
    public Builder addApiVersion(String apiVersion) {
      this.apiVersions.add(Objects.requireNonNull(apiVersion, "apiVersion"));
      return this;
    }

    /**
     * Sets simulated {@code .Release.IsUpgrade}.
     *
     * @param isUpgrade upgrade flag
     * @return this builder
     */
    public Builder isUpgrade(boolean isUpgrade) {
      this.isUpgrade = isUpgrade;
      return this;
    }

    /**
     * Sets simulated {@code .Release.Revision}.
     *
     * @param revision positive revision number
     * @return this builder
     */
    public Builder revision(int revision) {
      this.revision = revision;
      return this;
    }

    /**
     * Includes chart CRD files in the result.
     *
     * @param includeCrds whether to include CRDs
     * @return this builder
     */
    public Builder includeCrds(boolean includeCrds) {
      this.includeCrds = includeCrds;
      return this;
    }

    /**
     * Skips JSON Schema validation against {@code values.schema.json}.
     *
     * @param skip skip flag
     * @return this builder
     */
    public Builder skipSchemaValidation(boolean skip) {
      this.skipSchemaValidation = skip;
      return this;
    }

    /**
     * Fails rendering immediately when a template references an undefined variable.
     *
     * @param strict strict flag
     * @return this builder
     */
    public Builder strict(boolean strict) {
      this.strict = strict;
      return this;
    }

    /**
     * Enables DNS lookups during template rendering ({@code getHostByName}).
     *
     * @param enableDns enableDns flag
     * @return this builder
     */
    public Builder enableDns(boolean enableDns) {
      this.enableDns = enableDns;
      return this;
    }

    /**
     * Includes subchart {@code NOTES.txt} output alongside root chart notes.
     *
     * @param subNotes subNotes flag
     * @return this builder
     */
    public Builder subNotes(boolean subNotes) {
      this.subNotes = subNotes;
      return this;
    }

    /**
     * Excludes Helm test hooks from rendered hook output ({@code --skip-tests}).
     *
     * @param skipTests skipTests flag
     * @return this builder
     */
    public Builder skipTests(boolean skipTests) {
      this.skipTests = skipTests;
      return this;
    }

    /**
     * Supplies an optional explicit read-only cluster connection to enable {@code lookup} template
     * functions and live cluster capability discovery.
     *
     * @param clusterConnection explicit cluster connection
     * @return this builder
     */
    public Builder clusterConnection(ClusterConnection clusterConnection) {
      this.clusterConnection = clusterConnection;
      return this;
    }

    /**
     * Replaces or clears ({@code null}) the optional declarative post-renderer applied to rendered
     * manifests.
     *
     * @param postRenderer declarative post-renderer, or {@code null} to clear
     * @return this builder
     */
    public Builder postRenderer(PostRenderer postRenderer) {
      this.postRenderer = postRenderer;
      return this;
    }

    /**
     * Incrementally modifies the optional declarative post-renderer starting from the current
     * {@link PostRenderer} snapshot (or an empty builder if none has been configured).
     *
     * @param configurer post-renderer builder operator that must return the supplied builder
     *     instance
     * @return this builder
     */
    public Builder configurePostRenderer(UnaryOperator<PostRenderer.Builder> configurer) {
      Objects.requireNonNull(configurer, "configurer");
      PostRenderer.Builder builder =
          this.postRenderer == null ? PostRenderer.builder() : this.postRenderer.toBuilder();
      PostRenderer.Builder updated =
          Objects.requireNonNull(configurer.apply(builder), "configurer returned null builder");
      if (updated != builder) {
        throw new IllegalArgumentException(
            "configurer must return the supplied builder instance; use postRenderer(...) to replace"
                + " it");
      }
      this.postRenderer = updated.build();
      return this;
    }

    /**
     * Restricts rendering to a specific template path or glob pattern (e.g., {@code
     * templates/sub/*.yaml}).
     *
     * @param templatePath chart-relative template path or glob pattern
     * @return this builder
     */
    public Builder addShowOnly(String templatePath) {
      this.showOnly.add(Objects.requireNonNull(templatePath, "templatePath"));
      return this;
    }

    /**
     * Sets render timeout.
     *
     * @param timeout duration between 1ms and 600s
     * @return this builder
     */
    public Builder timeout(Duration timeout) {
      this.timeout = timeout;
      return this;
    }

    /**
     * Builds the immutable {@link TemplateRequest}.
     *
     * @return template request
     */
    public TemplateRequest build() {
      return new TemplateRequest(this);
    }
  }
}
