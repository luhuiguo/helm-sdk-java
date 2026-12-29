// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import com.luhuiguo.helm.ChartSource;
import com.luhuiguo.helm.ValuesInput;
import com.luhuiguo.helm.chart.PostRenderer;
import java.util.Objects;
import java.util.Optional;

/** Request for read-only install preview (offline, Helm cluster preview, or server dry-run). */
public final class InstallPreviewRequest {
  private final PreviewMode mode;
  private final ReleaseRef release;
  private final ChartSource chart;
  private final ValuesInput values;
  private final PostRenderer postRenderer;
  private final GuardrailPolicy guardrails;

  private InstallPreviewRequest(Builder b) {
    this.mode = Objects.requireNonNull(b.mode, "mode");
    this.release = Objects.requireNonNull(b.release, "release");
    this.chart = Objects.requireNonNull(b.chart, "chart");
    this.values = b.values == null ? ValuesInput.empty() : b.values;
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
    return mode == other.mode
        && release.equals(other.release)
        && chart.equals(other.chart)
        && values.equals(other.values)
        && Objects.equals(postRenderer, other.postRenderer)
        && Objects.equals(guardrails, other.guardrails);
  }

  @Override
  public int hashCode() {
    return Objects.hash(mode, release, chart, values, postRenderer, guardrails);
  }

  /** Fluent builder for {@link InstallPreviewRequest}. */
  public static final class Builder {
    private PreviewMode mode = PreviewMode.HELM_CLUSTER_PREVIEW;
    private final ReleaseRef release;
    private final ChartSource chart;
    private ValuesInput values = ValuesInput.empty();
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
     * Builds the immutable preview request.
     *
     * @return install preview request
     */
    public InstallPreviewRequest build() {
      return new InstallPreviewRequest(this);
    }
  }
}
