// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import com.luhuiguo.helm.ChartSource;
import com.luhuiguo.helm.ValuesInput;
import com.luhuiguo.helm.chart.PostRenderer;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.UnaryOperator;

/**
 * Request to upgrade an existing Helm release (or install if missing when {@link
 * #installIfMissing()} is enabled) with full Helm v4 options and optional {@link GuardrailPolicy}.
 */
public final class UpgradeRequest {
  private final ReleaseRef release;
  private final ChartSource chart;
  private final ValuesInput values;
  private final boolean installIfMissing;
  private final boolean createNamespace;
  private final UpgradeValuesPolicy valuesPolicy;
  private final ServerSideApplyMode serverSideApply;
  private final String fieldManager;
  private final boolean forceConflicts;
  private final boolean forceReplace;
  private final boolean takeOwnership;
  private final boolean disableHooks;
  private final boolean skipCrds;
  private final boolean subNotes;
  private final boolean enableDns;
  private final boolean skipSchemaValidation;
  private final boolean disableOpenApiValidation;
  private final boolean cleanupOnFail;
  private final boolean rollbackOnFailure;
  private final int maxHistory;
  private final WaitStrategy waitStrategy;
  private final boolean waitForJobs;
  private final String description;
  private final Map<String, String> labels;
  private final DryRunStrategy dryRunStrategy;
  private final boolean hideSecret;
  private final PostRenderer postRenderer;
  private final GuardrailPolicy guardrails;

  private UpgradeRequest(Builder b) {
    this.release = Objects.requireNonNull(b.release, "release");
    this.chart = Objects.requireNonNull(b.chart, "chart");
    this.values = b.values == null ? ValuesInput.empty() : b.values;
    this.installIfMissing = b.installIfMissing;
    this.createNamespace = b.createNamespace;
    this.valuesPolicy = b.valuesPolicy == null ? UpgradeValuesPolicy.DEFAULT : b.valuesPolicy;
    this.serverSideApply = b.serverSideApply == null ? ServerSideApplyMode.AUTO : b.serverSideApply;
    this.fieldManager = b.fieldManager;
    this.forceConflicts = b.forceConflicts;
    this.forceReplace = b.forceReplace;
    this.takeOwnership = b.takeOwnership;
    this.disableHooks = b.disableHooks;
    this.skipCrds = b.skipCrds;
    this.subNotes = b.subNotes;
    this.enableDns = b.enableDns;
    this.skipSchemaValidation = b.skipSchemaValidation;
    this.disableOpenApiValidation = b.disableOpenApiValidation;
    this.cleanupOnFail = b.cleanupOnFail;
    this.rollbackOnFailure = b.rollbackOnFailure;
    if (b.maxHistory < 0) {
      throw new IllegalArgumentException("maxHistory must be >= 0");
    }
    this.maxHistory = b.maxHistory;
    this.waitStrategy = b.waitStrategy == null ? WaitStrategy.HOOK_ONLY : b.waitStrategy;
    this.waitForJobs = b.waitForJobs;
    this.description = b.description;
    this.labels = Map.copyOf(b.labels);
    this.dryRunStrategy = b.dryRunStrategy == null ? DryRunStrategy.NONE : b.dryRunStrategy;
    if (b.hideSecret && this.dryRunStrategy == DryRunStrategy.NONE) {
      throw new IllegalArgumentException(
          "hideSecret requires a dry-run strategy (CLIENT or SERVER)");
    }
    this.hideSecret = b.hideSecret;
    this.postRenderer = b.postRenderer;
    this.guardrails = b.guardrails;
  }

  /**
   * Starts a builder to upgrade a release.
   *
   * @param release target release reference
   * @param chart target chart source
   * @return upgrade builder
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
   * Equivalent to {@code helm upgrade --install}.
   *
   * @return flag
   */
  public boolean installIfMissing() {
    return installIfMissing;
  }

  /**
   * Creates target namespace when {@link #installIfMissing()} installs a new release.
   *
   * @return flag
   */
  public boolean createNamespace() {
    return createNamespace;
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
   * Server-Side Apply selection mode.
   *
   * @return SSA mode
   */
  public ServerSideApplyMode serverSideApply() {
    return serverSideApply;
  }

  /**
   * Optional Server-Side Apply field manager name (defaults to {@code helm}).
   *
   * @return optional field manager
   */
  public Optional<String> fieldManager() {
    return Optional.ofNullable(fieldManager);
  }

  /**
   * Forces SSA field conflicts.
   *
   * @return flag
   */
  public boolean forceConflicts() {
    return forceConflicts;
  }

  /**
   * Forces resource replacement.
   *
   * @return flag
   */
  public boolean forceReplace() {
    return forceReplace;
  }

  /**
   * Adopts existing matching resources.
   *
   * @return flag
   */
  public boolean takeOwnership() {
    return takeOwnership;
  }

  /**
   * Disables hook execution.
   *
   * @return flag
   */
  public boolean disableHooks() {
    return disableHooks;
  }

  /**
   * Skips installing CRDs.
   *
   * @return flag
   */
  public boolean skipCrds() {
    return skipCrds;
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
   * Skips JSON schema validation.
   *
   * @return flag
   */
  public boolean skipSchemaValidation() {
    return skipSchemaValidation;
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
   * Deletes newly created resources if upgrade fails.
   *
   * @return flag
   */
  public boolean cleanupOnFail() {
    return cleanupOnFail;
  }

  /**
   * Automatically rolls back on failure.
   *
   * @return flag
   */
  public boolean rollbackOnFailure() {
    return rollbackOnFailure;
  }

  /**
   * Maximum release revisions retained in storage (0 uses Helm default).
   *
   * @return max history
   */
  public int maxHistory() {
    return maxHistory;
  }

  /**
   * Readiness wait strategy.
   *
   * @return wait strategy
   */
  public WaitStrategy waitStrategy() {
    return waitStrategy;
  }

  /**
   * Waits for Jobs to complete.
   *
   * @return flag
   */
  public boolean waitForJobs() {
    return waitForJobs;
  }

  /**
   * Optional custom release description.
   *
   * @return optional description
   */
  public Optional<String> description() {
    return Optional.ofNullable(description);
  }

  /**
   * Immutable release labels.
   *
   * @return labels map
   */
  public Map<String, String> labels() {
    return labels;
  }

  /**
   * Dry-run strategy.
   *
   * @return dry-run strategy
   */
  public DryRunStrategy dryRunStrategy() {
    return dryRunStrategy;
  }

  /**
   * Whether Kubernetes {@code Secret} objects are omitted from dry-run output ({@code
   * --hide-secret}). Only valid when {@link #dryRunStrategy()} is not {@link DryRunStrategy#NONE}.
   *
   * @return hideSecret flag
   */
  public boolean hideSecret() {
    return hideSecret;
  }

  /**
   * Optional declarative post-renderer applied during upgrade rendering.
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
    if (!(obj instanceof UpgradeRequest other)) {
      return false;
    }
    return flagsEqual(other)
        && release.equals(other.release)
        && chart.equals(other.chart)
        && values.equals(other.values)
        && valuesPolicy == other.valuesPolicy
        && serverSideApply == other.serverSideApply
        && Objects.equals(fieldManager, other.fieldManager)
        && waitStrategy == other.waitStrategy
        && Objects.equals(description, other.description)
        && labels.equals(other.labels)
        && dryRunStrategy == other.dryRunStrategy
        && Objects.equals(postRenderer, other.postRenderer)
        && Objects.equals(guardrails, other.guardrails);
  }

  private boolean flagsEqual(UpgradeRequest other) {
    return installIfMissing == other.installIfMissing
        && createNamespace == other.createNamespace
        && forceConflicts == other.forceConflicts
        && forceReplace == other.forceReplace
        && takeOwnership == other.takeOwnership
        && disableHooks == other.disableHooks
        && skipCrds == other.skipCrds
        && subNotes == other.subNotes
        && enableDns == other.enableDns
        && skipSchemaValidation == other.skipSchemaValidation
        && disableOpenApiValidation == other.disableOpenApiValidation
        && cleanupOnFail == other.cleanupOnFail
        && rollbackOnFailure == other.rollbackOnFailure
        && maxHistory == other.maxHistory
        && waitForJobs == other.waitForJobs
        && hideSecret == other.hideSecret;
  }

  @Override
  public int hashCode() {
    return Objects.hash(
        release,
        chart,
        values,
        installIfMissing,
        createNamespace,
        valuesPolicy,
        serverSideApply,
        fieldManager,
        forceConflicts,
        forceReplace,
        takeOwnership,
        disableHooks,
        skipCrds,
        subNotes,
        enableDns,
        skipSchemaValidation,
        disableOpenApiValidation,
        cleanupOnFail,
        rollbackOnFailure,
        maxHistory,
        waitStrategy,
        waitForJobs,
        description,
        labels,
        dryRunStrategy,
        hideSecret,
        postRenderer,
        guardrails);
  }

  /** Fluent builder for {@link UpgradeRequest}. */
  public static final class Builder {
    private final ReleaseRef release;
    private final ChartSource chart;
    private ValuesInput values = ValuesInput.empty();
    private boolean installIfMissing;
    private boolean createNamespace;
    private UpgradeValuesPolicy valuesPolicy = UpgradeValuesPolicy.DEFAULT;
    private ServerSideApplyMode serverSideApply = ServerSideApplyMode.AUTO;
    private String fieldManager;
    private boolean forceConflicts;
    private boolean forceReplace;
    private boolean takeOwnership;
    private boolean disableHooks;
    private boolean skipCrds;
    private boolean subNotes;
    private boolean enableDns;
    private boolean skipSchemaValidation;
    private boolean disableOpenApiValidation;
    private boolean cleanupOnFail;
    private boolean rollbackOnFailure;
    private int maxHistory;
    private WaitStrategy waitStrategy = WaitStrategy.HOOK_ONLY;
    private boolean waitForJobs;
    private String description;
    private final Map<String, String> labels = new LinkedHashMap<>();
    private DryRunStrategy dryRunStrategy = DryRunStrategy.NONE;
    private boolean hideSecret;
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
     * Installs the release if it does not yet exist ({@code --install}).
     *
     * @param installIfMissing flag
     * @return this builder
     */
    public Builder installIfMissing(boolean installIfMissing) {
      this.installIfMissing = installIfMissing;
      return this;
    }

    /**
     * Creates target namespace if installing a new release.
     *
     * @param createNamespace flag
     * @return this builder
     */
    public Builder createNamespace(boolean createNamespace) {
      this.createNamespace = createNamespace;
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
     * Sets Server-Side Apply selection mode.
     *
     * @param serverSideApply SSA mode
     * @return this builder
     */
    public Builder serverSideApply(ServerSideApplyMode serverSideApply) {
      this.serverSideApply = Objects.requireNonNull(serverSideApply, "serverSideApply");
      return this;
    }

    /**
     * Sets the Server-Side Apply field manager identity (defaults to {@code helm}).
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
     * Forces resource replacement.
     *
     * @param forceReplace flag
     * @return this builder
     */
    public Builder forceReplace(boolean forceReplace) {
      this.forceReplace = forceReplace;
      return this;
    }

    /**
     * Adopts existing matching resources.
     *
     * @param takeOwnership flag
     * @return this builder
     */
    public Builder takeOwnership(boolean takeOwnership) {
      this.takeOwnership = takeOwnership;
      return this;
    }

    /**
     * Disables hooks.
     *
     * @param disableHooks flag
     * @return this builder
     */
    public Builder disableHooks(boolean disableHooks) {
      this.disableHooks = disableHooks;
      return this;
    }

    /**
     * Skips CRDs.
     *
     * @param skipCrds flag
     * @return this builder
     */
    public Builder skipCrds(boolean skipCrds) {
      this.skipCrds = skipCrds;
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
     * Skips JSON schema validation.
     *
     * @param skipSchemaValidation flag
     * @return this builder
     */
    public Builder skipSchemaValidation(boolean skipSchemaValidation) {
      this.skipSchemaValidation = skipSchemaValidation;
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
     * Cleans up newly created resources on failure.
     *
     * @param cleanupOnFail flag
     * @return this builder
     */
    public Builder cleanupOnFail(boolean cleanupOnFail) {
      this.cleanupOnFail = cleanupOnFail;
      return this;
    }

    /**
     * Automatically rolls back on failure.
     *
     * @param rollbackOnFailure flag
     * @return this builder
     */
    public Builder rollbackOnFailure(boolean rollbackOnFailure) {
      this.rollbackOnFailure = rollbackOnFailure;
      return this;
    }

    /**
     * Limits stored release revision history.
     *
     * @param maxHistory max revisions
     * @return this builder
     */
    public Builder maxHistory(int maxHistory) {
      this.maxHistory = maxHistory;
      return this;
    }

    /**
     * Sets readiness wait strategy.
     *
     * @param waitStrategy strategy
     * @return this builder
     */
    public Builder waitStrategy(WaitStrategy waitStrategy) {
      this.waitStrategy = Objects.requireNonNull(waitStrategy, "waitStrategy");
      return this;
    }

    /**
     * Waits for Jobs to finish.
     *
     * @param waitForJobs flag
     * @return this builder
     */
    public Builder waitForJobs(boolean waitForJobs) {
      this.waitForJobs = waitForJobs;
      return this;
    }

    /**
     * Sets custom release description.
     *
     * @param description description
     * @return this builder
     */
    public Builder description(String description) {
      this.description = description;
      return this;
    }

    /**
     * Sets release labels.
     *
     * @param labels labels map
     * @return this builder
     */
    public Builder labels(Map<String, String> labels) {
      this.labels.clear();
      if (labels != null) {
        this.labels.putAll(labels);
      }
      return this;
    }

    /**
     * Sets dry-run strategy.
     *
     * @param dryRunStrategy strategy
     * @return this builder
     */
    public Builder dryRunStrategy(DryRunStrategy dryRunStrategy) {
      this.dryRunStrategy = Objects.requireNonNull(dryRunStrategy, "dryRunStrategy");
      return this;
    }

    /**
     * Hides Kubernetes {@code Secret} objects in dry-run output ({@code --hide-secret}). Requires a
     * non-{@code NONE} {@link #dryRunStrategy(DryRunStrategy)}.
     *
     * @param hideSecret hideSecret flag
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
     * Replaces or clears ({@code null}) the optional compliance guardrail policy.
     *
     * @param guardrails policy, or {@code null} to clear
     * @return this builder
     */
    public Builder guardrails(GuardrailPolicy guardrails) {
      this.guardrails = guardrails;
      return this;
    }

    /**
     * Incrementally modifies the optional compliance guardrail policy starting from the current
     * {@link GuardrailPolicy} snapshot (or a default builder if none has been configured).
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
     * Builds the immutable upgrade request.
     *
     * @return upgrade request
     */
    public UpgradeRequest build() {
      return new UpgradeRequest(this);
    }
  }
}
