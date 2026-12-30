// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import com.luhuiguo.helm.ChartSource;
import com.luhuiguo.helm.ValuesInput;
import com.luhuiguo.helm.chart.PostRenderer;
import java.util.Objects;
import java.util.Optional;
import java.util.function.UnaryOperator;

/** Request for read-only install preview (offline, Helm cluster preview, or server dry-run). */
public final class InstallPreviewRequest {
  private final PreviewMode mode;
  private final ReleaseRef release;
  private final ChartSource chart;
  private final ValuesInput values;
  private final boolean disableHooks;
  private final boolean skipCrds;
  private final boolean skipSchemaValidation;
  private final boolean subNotes;
  private final boolean enableDns;
  private final boolean disableOpenApiValidation;
  private final boolean hideSecret;
  private final PostRenderer postRenderer;
  private final GuardrailPolicy guardrails;

  private InstallPreviewRequest(Builder b) {
    this.mode = Objects.requireNonNull(b.mode, "mode");
    this.release = Objects.requireNonNull(b.release, "release");
    this.chart = Objects.requireNonNull(b.chart, "chart");
    this.values = b.values == null ? ValuesInput.empty() : b.values;
    this.disableHooks = b.disableHooks;
    this.skipCrds = b.skipCrds;
    this.skipSchemaValidation = b.skipSchemaValidation;
    this.subNotes = b.subNotes;
    this.enableDns = b.enableDns;
    this.disableOpenApiValidation = b.disableOpenApiValidation;
    this.hideSecret = b.hideSecret;
    this.postRenderer = b.postRenderer;
    this.guardrails = b.guardrails;
  }

  /**
   * Starts a builder for previewing an install.
   *
   * @param release target release reference
   * @param chart chart source
   * @return preview builder
   */
  public static Builder builder(ReleaseRef release, ChartSource chart) {
    return new Builder(release, chart);
  }

  /**
   * Preview execution mode.
   *
   * @return preview mode
   */
  public PreviewMode mode() {
    return mode;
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
   * Chart source.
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
   * Whether hooks are excluded during preview.
   *
   * @return flag
   */
  public boolean disableHooks() {
    return disableHooks;
  }

  /**
   * Whether CRDs are skipped during preview.
   *
   * @return flag
   */
  public boolean skipCrds() {
    return skipCrds;
  }

  /**
   * Whether JSON schema validation is skipped during preview.
   *
   * @return flag
   */
  public boolean skipSchemaValidation() {
    return skipSchemaValidation;
  }

  /**
   * Whether subchart {@code NOTES.txt} files are included.
   *
   * @return flag
   */
  public boolean subNotes() {
    return subNotes;
  }

  /**
   * Whether DNS lookups are enabled during template rendering.
   *
   * @return flag
   */
  public boolean enableDns() {
    return enableDns;
  }

  /**
   * Whether Kubernetes OpenAPI schema validation is disabled during online cluster preview modes
   * ({@link PreviewMode#HELM_CLUSTER_PREVIEW} and {@link PreviewMode#SERVER_DRY_RUN}). Has no
   * effect in {@link PreviewMode#OFFLINE_RENDER}, where no cluster API server is contacted.
   *
   * @return flag
   */
  public boolean disableOpenApiValidation() {
    return disableOpenApiValidation;
  }

  /**
   * Whether Kubernetes {@code Secret} objects are omitted from preview rendering ({@code
   * --hide-secret}).
   *
   * @return flag
   */
  public boolean hideSecret() {
    return hideSecret;
  }

  /**
   * Optional declarative post-renderer applied during preview rendering.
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
    if (!(obj instanceof InstallPreviewRequest other)) {
      return false;
    }
    return flagsEqual(other)
        && mode == other.mode
        && release.equals(other.release)
        && chart.equals(other.chart)
        && values.equals(other.values)
        && Objects.equals(postRenderer, other.postRenderer)
        && Objects.equals(guardrails, other.guardrails);
  }

  private boolean flagsEqual(InstallPreviewRequest other) {
    return disableHooks == other.disableHooks
        && skipCrds == other.skipCrds
        && skipSchemaValidation == other.skipSchemaValidation
        && subNotes == other.subNotes
        && enableDns == other.enableDns
        && disableOpenApiValidation == other.disableOpenApiValidation
        && hideSecret == other.hideSecret;
  }

  @Override
  public int hashCode() {
    return Objects.hash(
        mode,
        release,
        chart,
        values,
        disableHooks,
        skipCrds,
        skipSchemaValidation,
        subNotes,
        enableDns,
        disableOpenApiValidation,
        hideSecret,
        postRenderer,
        guardrails);
  }

  /** Fluent builder for {@link InstallPreviewRequest}. */
  public static final class Builder {
    private PreviewMode mode = PreviewMode.HELM_CLUSTER_PREVIEW;
    private final ReleaseRef release;
    private final ChartSource chart;
    private ValuesInput values = ValuesInput.empty();
    private boolean disableHooks;
    private boolean skipCrds;
    private boolean skipSchemaValidation;
    private boolean subNotes;
    private boolean enableDns;
    private boolean disableOpenApiValidation;
    private boolean hideSecret;
    private PostRenderer postRenderer;
    private GuardrailPolicy guardrails;

    private Builder(ReleaseRef release, ChartSource chart) {
      this.release = Objects.requireNonNull(release, "release");
      this.chart = Objects.requireNonNull(chart, "chart");
    }

    /**
     * Sets preview mode.
     *
     * @param mode preview mode
     * @return this builder
     */
    public Builder mode(PreviewMode mode) {
      this.mode = Objects.requireNonNull(mode, "mode");
      return this;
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
     * Disables hooks during preview.
     *
     * @param disableHooks flag
     * @return this builder
     */
    public Builder disableHooks(boolean disableHooks) {
      this.disableHooks = disableHooks;
      return this;
    }

    /**
     * Skips CRDs during preview.
     *
     * @param skipCrds flag
     * @return this builder
     */
    public Builder skipCrds(boolean skipCrds) {
      this.skipCrds = skipCrds;
      return this;
    }

    /**
     * Skips JSON schema validation during preview.
     *
     * @param skipSchemaValidation flag
     * @return this builder
     */
    public Builder skipSchemaValidation(boolean skipSchemaValidation) {
      this.skipSchemaValidation = skipSchemaValidation;
      return this;
    }

    /**
     * Includes subchart {@code NOTES.txt} during preview.
     *
     * @param subNotes flag
     * @return this builder
     */
    public Builder subNotes(boolean subNotes) {
      this.subNotes = subNotes;
      return this;
    }

    /**
     * Enables DNS lookups during preview rendering.
     *
     * @param enableDns flag
     * @return this builder
     */
    public Builder enableDns(boolean enableDns) {
      this.enableDns = enableDns;
      return this;
    }

    /**
     * Disables Kubernetes OpenAPI schema validation during online cluster preview modes ({@link
     * PreviewMode#HELM_CLUSTER_PREVIEW} and {@link PreviewMode#SERVER_DRY_RUN}). Has no effect in
     * {@link PreviewMode#OFFLINE_RENDER}.
     *
     * @param disable flag
     * @return this builder
     */
    public Builder disableOpenApiValidation(boolean disable) {
      this.disableOpenApiValidation = disable;
      return this;
    }

    /**
     * Omits Kubernetes {@code Secret} objects from preview rendering ({@code --hide-secret}).
     *
     * @param hideSecret flag
     * @return this builder
     */
    public Builder hideSecret(boolean hideSecret) {
      this.hideSecret = hideSecret;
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
     * Builds the immutable preview request.
     *
     * @return install preview request
     */
    public InstallPreviewRequest build() {
      return new InstallPreviewRequest(this);
    }
  }
}
