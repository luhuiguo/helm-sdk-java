// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import com.luhuiguo.helm.ChartSource;
import com.luhuiguo.helm.ValuesInput;
import com.luhuiguo.helm.chart.PostRenderer;
import java.util.Objects;
import java.util.Optional;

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
    return forceConflicts == other.forceConflicts
        && disableOpenApiValidation == other.disableOpenApiValidation
        && release.equals(other.release)
        && chart.equals(other.chart)
        && values.equals(other.values)
        && valuesPolicy == other.valuesPolicy
        && Objects.equals(fieldManager, other.fieldManager)
        && Objects.equals(postRenderer, other.postRenderer)
        && Objects.equals(guardrails, other.guardrails);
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
    private boolean disableOpenApiValidation;
    private PostRenderer postRenderer;
    private GuardrailPolicy guardrails;

    private Builder(ReleaseRef release, ChartSource chart) {
      this.release = Objects.requireNonNull(release, "release");
      this.chart = Objects.requireNonNull(chart, "chart");
    }

    /**
     * Sets layered values overrides.
     *
     * @param values values input
     * @return this builder
     */
    public Builder values(ValuesInput values) {
      this.values = Objects.requireNonNull(values, "values");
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
     * Attaches an optional declarative post-renderer.
     *
     * @param postRenderer declarative post-renderer
     * @return this builder
     */
    public Builder postRenderer(PostRenderer postRenderer) {
      this.postRenderer = postRenderer;
      return this;
    }

    /**
     * Attaches an optional guardrail policy.
     *
     * @param guardrails policy
     * @return this builder
     */
    public Builder guardrails(GuardrailPolicy guardrails) {
      this.guardrails = guardrails;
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
