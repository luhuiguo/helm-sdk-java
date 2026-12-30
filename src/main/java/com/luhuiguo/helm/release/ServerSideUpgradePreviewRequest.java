// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import com.luhuiguo.helm.ChartSource;
import com.luhuiguo.helm.ValuesInput;
import com.luhuiguo.helm.chart.PostRenderer;
import java.util.Objects;
import java.util.Optional;
import java.util.function.UnaryOperator;

/**
 * Request for Kubernetes Server-Side Apply admission dry-run ({@code ?dryRun=All}) producing a
 * generation-pinned {@code planSha256} for {@link ServerSideUpgradeRequest}.
 */
public final class ServerSideUpgradePreviewRequest {
  private final ReleaseRef release;
  private final ChartSource chart;
  private final ValuesInput values;
  private final UpgradeValuesPolicy valuesPolicy;
  private final String fieldManager;
  private final boolean forceConflicts;
  private final boolean disableHooks;
  private final boolean skipCrds;
  private final boolean skipSchemaValidation;
  private final boolean subNotes;
  private final boolean enableDns;
  private final boolean disableOpenApiValidation;
  private final PostRenderer postRenderer;
  private final GuardrailPolicy guardrails;

  private ServerSideUpgradePreviewRequest(Builder b) {
    this.release = Objects.requireNonNull(b.release, "release");
    this.chart = Objects.requireNonNull(b.chart, "chart");
    this.values = b.values == null ? ValuesInput.empty() : b.values;
    this.valuesPolicy = b.valuesPolicy == null ? UpgradeValuesPolicy.DEFAULT : b.valuesPolicy;
    this.fieldManager = b.fieldManager;
    this.forceConflicts = b.forceConflicts;
    this.disableHooks = b.disableHooks;
    this.skipCrds = b.skipCrds;
    this.skipSchemaValidation = b.skipSchemaValidation;
    this.subNotes = b.subNotes;
    this.enableDns = b.enableDns;
    this.disableOpenApiValidation = b.disableOpenApiValidation;
    this.postRenderer = b.postRenderer;
    this.guardrails = b.guardrails;
  }

  /**
   * Starts a builder for a Server-Side Apply admission preview.
   *
   * @param release target release reference
   * @param chart target chart source
   * @return SSA preview builder
   */
  public static Builder builder(ReleaseRef release, ChartSource chart) {
    return new Builder(release, chart);
  }

  /**
   * Target release reference.
   *
   * @return release reference
   */
  public ReleaseRef release() {
    return release;
  }

  /**
   * Target chart source.
   *
   * @return chart source
   */
  public ChartSource chart() {
    return chart;
  }

  /**
   * Layered values overrides.
   *
   * @return values input
   */
  public ValuesInput values() {
    return values;
  }

  /**
   * Values merge policy.
   *
   * @return values policy
   */
  public UpgradeValuesPolicy valuesPolicy() {
    return valuesPolicy;
  }

  /**
   * Optional SSA field manager name (defaults to {@code helm}).
   *
   * @return optional field manager
   */
  public Optional<String> fieldManager() {
    return Optional.ofNullable(fieldManager);
  }

  /**
   * Whether to force SSA field conflicts.
   *
   * @return flag
   */
  public boolean forceConflicts() {
    return forceConflicts;
  }

  /**
   * Disables hook execution during SSA preview and upgrade (bound into {@code planSha256}).
   *
   * @return flag
   */
  public boolean disableHooks() {
    return disableHooks;
  }

  /**
   * Skips CRDs during SSA preview and upgrade (bound into {@code planSha256}).
   *
   * @return flag
   */
  public boolean skipCrds() {
    return skipCrds;
  }

  /**
   * Skips JSON schema validation on values.
   *
   * @return flag
   */
  public boolean skipSchemaValidation() {
    return skipSchemaValidation;
  }

  /**
   * Includes subchart {@code NOTES.txt} alongside root notes.
   *
   * @return flag
   */
  public boolean subNotes() {
    return subNotes;
  }

  /**
   * Enables DNS lookups during template rendering.
   *
   * @return flag
   */
  public boolean enableDns() {
    return enableDns;
  }

  /**
   * Disables OpenAPI validation.
   *
   * @return flag
   */
  public boolean disableOpenApiValidation() {
    return disableOpenApiValidation;
  }

  /**
   * Optional declarative post-renderer applied during SSA preview and upgrade.
   *
   * @return optional post-renderer
   */
  public Optional<PostRenderer> postRenderer() {
    return Optional.ofNullable(postRenderer);
  }

  /**
   * Optional compliance guardrail policy.
   *
   * @return optional guardrails
   */
  public Optional<GuardrailPolicy> guardrails() {
    return Optional.ofNullable(guardrails);
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (!(obj instanceof ServerSideUpgradePreviewRequest other)) {
      return false;
    }
    return flagsEqual(other)
        && release.equals(other.release)
        && chart.equals(other.chart)
        && values.equals(other.values)
        && valuesPolicy == other.valuesPolicy
        && Objects.equals(fieldManager, other.fieldManager)
        && Objects.equals(postRenderer, other.postRenderer)
        && Objects.equals(guardrails, other.guardrails);
  }

  private boolean flagsEqual(ServerSideUpgradePreviewRequest other) {
    return forceConflicts == other.forceConflicts
        && disableHooks == other.disableHooks
        && skipCrds == other.skipCrds
        && skipSchemaValidation == other.skipSchemaValidation
        && subNotes == other.subNotes
        && enableDns == other.enableDns
        && disableOpenApiValidation == other.disableOpenApiValidation;
  }

  @Override
  public int hashCode() {
    return Objects.hash(
        release,
        chart,
        values,
        valuesPolicy,
        fieldManager,
        forceConflicts,
        disableHooks,
        skipCrds,
        skipSchemaValidation,
        subNotes,
        enableDns,
        disableOpenApiValidation,
        postRenderer,
        guardrails);
  }

  /** Fluent builder for {@link ServerSideUpgradePreviewRequest}. */
  public static final class Builder {
    private final ReleaseRef release;
    private final ChartSource chart;
    private ValuesInput values = ValuesInput.empty();
    private UpgradeValuesPolicy valuesPolicy = UpgradeValuesPolicy.DEFAULT;
    private String fieldManager;
    private boolean forceConflicts;
    private boolean disableHooks;
    private boolean skipCrds;
    private boolean skipSchemaValidation;
    private boolean subNotes;
    private boolean enableDns;
    private boolean disableOpenApiValidation;
    private PostRenderer postRenderer;
    private GuardrailPolicy guardrails;

    private Builder(ReleaseRef release, ChartSource chart) {
      this.release = Objects.requireNonNull(release, "release");
      this.chart = Objects.requireNonNull(chart, "chart");
    }

    /**
     * Replaces layered values overrides.
     *
     * @param values values input
     * @return this builder
     */
    public Builder values(ValuesInput values) {
      this.values = Objects.requireNonNull(values, "values");
      return this;
    }

    /**
     * Replaces values overrides with a single YAML values string.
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
     * Sets values merge policy.
     *
     * @param valuesPolicy policy
     * @return this builder
     */
    public Builder valuesPolicy(UpgradeValuesPolicy valuesPolicy) {
      this.valuesPolicy = Objects.requireNonNull(valuesPolicy, "valuesPolicy");
      return this;
    }

    /**
     * Sets the SSA field manager identity.
     *
     * @param fieldManager field manager string
     * @return this builder
     */
    public Builder fieldManager(String fieldManager) {
      this.fieldManager = fieldManager;
      return this;
    }

    /**
     * Forces SSA field conflicts.
     *
     * @param forceConflicts flag
     * @return this builder
     */
    public Builder forceConflicts(boolean forceConflicts) {
      this.forceConflicts = forceConflicts;
      return this;
    }

    /**
     * Disables hook execution during preview and upgrade (bound into {@code planSha256}).
     *
     * @param disableHooks flag
     * @return this builder
     */
    public Builder disableHooks(boolean disableHooks) {
      this.disableHooks = disableHooks;
      return this;
    }

    /**
     * Skips CRDs during preview and upgrade (bound into {@code planSha256}).
     *
     * @param skipCrds flag
     * @return this builder
     */
    public Builder skipCrds(boolean skipCrds) {
      this.skipCrds = skipCrds;
      return this;
    }

    /**
     * Skips JSON schema validation on values.
     *
     * @param skipSchemaValidation flag
     * @return this builder
     */
    public Builder skipSchemaValidation(boolean skipSchemaValidation) {
      this.skipSchemaValidation = skipSchemaValidation;
      return this;
    }

    /**
     * Includes subchart {@code NOTES.txt} alongside root notes.
     *
     * @param subNotes flag
     * @return this builder
     */
    public Builder subNotes(boolean subNotes) {
      this.subNotes = subNotes;
      return this;
    }

    /**
     * Enables DNS lookups during template rendering.
     *
     * @param enableDns flag
     * @return this builder
     */
    public Builder enableDns(boolean enableDns) {
      this.enableDns = enableDns;
      return this;
    }

    /**
     * Disables OpenAPI validation.
     *
     * @param disable flag
     * @return this builder
     */
    public Builder disableOpenApiValidation(boolean disable) {
      this.disableOpenApiValidation = disable;
      return this;
    }

    /**
     * Replaces or clears ({@code null}) the optional declarative post-renderer.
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
     * Replaces or clears ({@code null}) the optional guardrail policy.
     *
     * @param guardrails policy, or {@code null} to clear
     * @return this builder
     */
    public Builder guardrails(GuardrailPolicy guardrails) {
      this.guardrails = guardrails;
      return this;
    }

    /**
     * Incrementally modifies the optional guardrail policy starting from the current {@link
     * GuardrailPolicy} snapshot (or a default builder if none has been configured).
     *
     * @param configurer guardrail policy builder operator that must return the supplied builder
     *     instance
     * @return this builder
     */
    public Builder configureGuardrails(UnaryOperator<GuardrailPolicy.Builder> configurer) {
      Objects.requireNonNull(configurer, "configurer");
      GuardrailPolicy.Builder builder =
          this.guardrails == null ? GuardrailPolicy.builder() : this.guardrails.toBuilder();
      GuardrailPolicy.Builder updated =
          Objects.requireNonNull(configurer.apply(builder), "configurer returned null builder");
      if (updated != builder) {
        throw new IllegalArgumentException(
            "configurer must return the supplied builder instance; use guardrails(...) to replace"
                + " it");
      }
      this.guardrails = updated.build();
      return this;
    }

    /**
     * Builds the immutable SSA preview request.
     *
     * @return SSA preview request
     */
    public ServerSideUpgradePreviewRequest build() {
      return new ServerSideUpgradePreviewRequest(this);
    }
  }
}
