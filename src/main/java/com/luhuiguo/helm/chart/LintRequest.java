// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.chart;

import com.luhuiguo.helm.ChartSource;
import com.luhuiguo.helm.ValuesInput;
import java.util.Objects;
import java.util.Optional;
import java.util.function.UnaryOperator;

/** Request to run official Helm lint rules against a chart source. */
public final class LintRequest {
  private final ChartSource source;
  private final String namespace;
  private final ValuesInput values;
  private final boolean strict;
  private final String kubeVersion;
  private final boolean withSubcharts;
  private final boolean skipSchemaValidation;

  private LintRequest(Builder builder) {
    this.source = Objects.requireNonNull(builder.source, "source");
    Objects.requireNonNull(builder.namespace, "namespace");
    if (builder.namespace.isBlank()) {
      throw new IllegalArgumentException("namespace must not be blank");
    }
    this.namespace = builder.namespace;
    this.values = builder.values == null ? ValuesInput.empty() : builder.values;
    this.strict = builder.strict;
    this.kubeVersion = builder.kubeVersion;
    this.withSubcharts = builder.withSubcharts;
    this.skipSchemaValidation = builder.skipSchemaValidation;
  }

  /**
   * Starts a builder for linting a chart source.
   *
   * @param source chart source (directory, archive path, or in-memory archive bytes)
   * @param namespace target namespace context
   * @return lint request builder
   */
  public static Builder builder(ChartSource source, String namespace) {
    return new Builder(source, namespace);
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
   * Returns the namespace.
   *
   * @return namespace
   */
  public String namespace() {
    return namespace;
  }

  /**
   * Returns values overrides for template linting.
   *
   * @return values input
   */
  public ValuesInput values() {
    return values;
  }

  /**
   * Whether warnings fail the lint check.
   *
   * @return strict mode flag
   */
  public boolean strict() {
    return strict;
  }

  /**
   * Optional simulated Kubernetes version for lint validation.
   *
   * @return optional Kubernetes version
   */
  public Optional<String> kubeVersion() {
    return Optional.ofNullable(kubeVersion);
  }

  /**
   * Whether to recursively lint vendored subcharts under {@code charts/}.
   *
   * @return withSubcharts flag
   */
  public boolean withSubcharts() {
    return withSubcharts;
  }

  /**
   * Whether to skip JSON schema validation during linting.
   *
   * @return skipSchemaValidation flag
   */
  public boolean skipSchemaValidation() {
    return skipSchemaValidation;
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (!(obj instanceof LintRequest other)) {
      return false;
    }
    return strict == other.strict
        && withSubcharts == other.withSubcharts
        && skipSchemaValidation == other.skipSchemaValidation
        && source.equals(other.source)
        && namespace.equals(other.namespace)
        && values.equals(other.values)
        && Objects.equals(kubeVersion, other.kubeVersion);
  }

  @Override
  public int hashCode() {
    return Objects.hash(
        source, namespace, values, strict, kubeVersion, withSubcharts, skipSchemaValidation);
  }

  @Override
  public String toString() {
    return "LintRequest[source=" + source + ", namespace=" + namespace + ", strict=" + strict + "]";
  }

  /** Fluent builder for {@link LintRequest}. */
  public static final class Builder {
    private final ChartSource source;
    private final String namespace;
    private ValuesInput values = ValuesInput.empty();
    private boolean strict;
    private String kubeVersion;
    private boolean withSubcharts;
    private boolean skipSchemaValidation;

    private Builder(ChartSource source, String namespace) {
      this.source = Objects.requireNonNull(source, "source");
      this.namespace = Objects.requireNonNull(namespace, "namespace");
    }

    /**
     * Replaces values overrides for linting.
     *
     * @param values values input
     * @return this builder
     */
    public Builder values(ValuesInput values) {
      this.values = Objects.requireNonNull(values, "values");
      return this;
    }

    /**
     * Replaces values overrides with a single YAML string.
     *
     * @param valuesYaml YAML text
     * @return this builder
     */
    public Builder valuesYaml(String valuesYaml) {
      this.values = ValuesInput.ofYaml(valuesYaml);
      return this;
    }

    /**
     * Incrementally modifies layered values overrides starting from the current {@link ValuesInput}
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
     * Sets strict mode (warnings fail lint).
     *
     * @param strict strict flag
     * @return this builder
     */
    public Builder strict(boolean strict) {
      this.strict = strict;
      return this;
    }

    /**
     * Sets optional Kubernetes version for kubeVersion compatibility checks.
     *
     * @param kubeVersion version string such as {@code v1.35.0}
     * @return this builder
     */
    public Builder kubeVersion(String kubeVersion) {
      this.kubeVersion = kubeVersion;
      return this;
    }

    /**
     * Enables recursive linting of vendored subcharts under {@code charts/}.
     *
     * @param withSubcharts flag
     * @return this builder
     */
    public Builder withSubcharts(boolean withSubcharts) {
      this.withSubcharts = withSubcharts;
      return this;
    }

    /**
     * Skips JSON schema validation during linting.
     *
     * @param skipSchemaValidation flag
     * @return this builder
     */
    public Builder skipSchemaValidation(boolean skipSchemaValidation) {
      this.skipSchemaValidation = skipSchemaValidation;
      return this;
    }

    /**
     * Builds the immutable {@link LintRequest}.
     *
     * @return lint request
     */
    public LintRequest build() {
      return new LintRequest(this);
    }
  }
}
