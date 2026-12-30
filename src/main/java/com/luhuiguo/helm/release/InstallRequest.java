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
 * Request to install a Helm chart into a Kubernetes cluster using the official Helm v4 SDK with
 * optional compliance {@link GuardrailPolicy}.
 */
public final class InstallRequest {
  private final String namespace;
  private final String releaseName;
  private final ChartSource chart;
  private final ValuesInput values;
  private final boolean createNamespace;
  private final boolean replace;
  private final boolean generateName;
  private final String nameTemplate;
  private final Boolean serverSideApply;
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
  private final boolean rollbackOnFailure;
  private final WaitStrategy waitStrategy;
  private final boolean waitForJobs;
  private final String description;
  private final Map<String, String> labels;
  private final DryRunStrategy dryRunStrategy;
  private final boolean hideSecret;
  private final PostRenderer postRenderer;
  private final GuardrailPolicy guardrails;

  private InstallRequest(Builder b) {
    Objects.requireNonNull(b.namespace, "namespace");
    if (b.namespace.isBlank()) {
      throw new IllegalArgumentException("namespace must not be blank");
    }
    this.namespace = b.namespace;
    this.releaseName = b.releaseName;
    this.generateName = b.generateName;
    this.nameTemplate = b.nameTemplate;
    boolean autoName = generateName || (nameTemplate != null && !nameTemplate.isBlank());
    if (autoName && releaseName != null && !releaseName.isBlank()) {
      throw new IllegalArgumentException(
          "Cannot specify both an explicit release name and generateName/nameTemplate");
    }
    if (!autoName && (releaseName == null || releaseName.isBlank())) {
      throw new IllegalArgumentException(
          "Provide an explicit release name or enable generateName/nameTemplate");
    }
    this.chart = Objects.requireNonNull(b.chart, "chart");
    this.values = b.values == null ? ValuesInput.empty() : b.values;
    this.createNamespace = b.createNamespace;
    this.replace = b.replace;
    this.serverSideApply = b.serverSideApply;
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
    this.rollbackOnFailure = b.rollbackOnFailure;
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
   * Starts a builder for installing a release with an explicit release name.
   *
   * @param release target namespace and release name
   * @param chart chart source (directory, archive path, or in-memory archive bytes)
   * @return install builder
   */
  public static Builder builder(ReleaseRef release, ChartSource chart) {
    Objects.requireNonNull(release, "release");
    return new Builder(release.namespace(), release.name(), false, null, chart);
  }

  /**
   * Starts a builder for installing a release with a Helm-generated release name ({@code
   * --generate-name}).
   *
   * @param namespace target Kubernetes namespace
   * @param chart chart source
   * @return install builder
   */
  public static Builder builderWithGeneratedName(String namespace, ChartSource chart) {
    return new Builder(namespace, null, true, null, chart);
  }

  /**
   * Starts a builder for installing a release whose name is generated from a Go template ({@code
   * --name-template}).
   *
   * @param namespace target Kubernetes namespace
   * @param nameTemplate Helm Go template for generating the release name
   * @param chart chart source
   * @return install builder
   */
  public static Builder builderWithNameTemplate(
      String namespace, String nameTemplate, ChartSource chart) {
    Objects.requireNonNull(nameTemplate, "nameTemplate");
    return new Builder(namespace, null, false, nameTemplate, chart);
  }

  /**
   * Returns the target namespace.
   *
   * @return Kubernetes namespace
   */
  public String namespace() {
    return namespace;
  }

  /**
   * Returns the explicit release name, or empty when {@link #generateName()} or {@link
   * #nameTemplate()} is used.
   *
   * @return optional release name
   */
  public Optional<String> releaseName() {
    return Optional.ofNullable(releaseName);
  }

  /**
   * Returns the explicit release reference when an explicit name was provided.
   *
   * @return optional release reference
   */
  public Optional<ReleaseRef> release() {
    return releaseName == null
        ? Optional.empty()
        : Optional.of(ReleaseRef.of(namespace, releaseName));
  }

  /**
   * Whether Helm generates a release name automatically ({@code --generate-name}).
   *
   * @return generateName flag
   */
  public boolean generateName() {
    return generateName;
  }

  /**
   * Optional Go template used to generate the release name ({@code --name-template}).
   *
   * @return optional name template
   */
  public Optional<String> nameTemplate() {
    return Optional.ofNullable(nameTemplate);
  }

  /**
   * Whether to reuse a previously uninstalled release name retained via {@code --keep-history}
   * ({@code helm install --replace}).
   *
   * @return replace flag
   */
  public boolean replace() {
    return replace;
  }

  /**
   * Returns the chart source.
   *
   * @return chart source
   */
  public ChartSource chart() {
    return chart;
  }

  /**
   * Returns layered values overrides.
   *
   * @return values input
   */
  public ValuesInput values() {
    return values;
  }

  /**
   * Whether to create the target namespace if absent.
   *
   * @return createNamespace flag
   */
  public boolean createNamespace() {
    return createNamespace;
  }

  /**
   * Optional explicit Server-Side Apply override (empty uses Helm default).
   *
   * @return optional SSA boolean
   */
  public Optional<Boolean> serverSideApply() {
    return Optional.ofNullable(serverSideApply);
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
   * Whether to force Server-Side Apply field manager conflicts.
   *
   * @return flag
   */
  public boolean forceConflicts() {
    return forceConflicts;
  }

  /**
   * Whether to force resource replacement on update.
   *
   * @return flag
   */
  public boolean forceReplace() {
    return forceReplace;
  }

  /**
   * Whether to adopt existing matching resources into the release.
   *
   * @return flag
   */
  public boolean takeOwnership() {
    return takeOwnership;
  }

  /**
   * Whether to skip running chart hooks.
   *
   * @return flag
   */
  public boolean disableHooks() {
    return disableHooks;
  }

  /**
   * Whether to skip installing chart CRDs.
   *
   * @return flag
   */
  public boolean skipCrds() {
    return skipCrds;
  }

  /**
   * Whether to include subchart {@code NOTES.txt} alongside root notes.
   *
   * @return flag
   */
  public boolean subNotes() {
    return subNotes;
  }

  /**
   * Whether to enable DNS lookups during template rendering.
   *
   * @return flag
   */
  public boolean enableDns() {
    return enableDns;
  }

  /**
   * Whether to skip JSON schema validation on values.
   *
   * @return flag
   */
  public boolean skipSchemaValidation() {
    return skipSchemaValidation;
  }

  /**
   * Whether to skip OpenAPI schema validation.
   *
   * @return flag
   */
  public boolean disableOpenApiValidation() {
    return disableOpenApiValidation;
  }

  /**
   * Whether to automatically roll back / uninstall on failure (Helm atomic install).
   *
   * @return flag
   */
  public boolean rollbackOnFailure() {
    return rollbackOnFailure;
  }

  /**
   * Resource readiness wait strategy.
   *
   * @return wait strategy
   */
  public WaitStrategy waitStrategy() {
    return waitStrategy;
  }

  /**
   * Whether to wait for Jobs to complete before marking the release deployed.
   *
   * @return flag
   */
  public boolean waitForJobs() {
    return waitForJobs;
  }

  /**
   * Optional release description.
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
   * Dry-run strategy (defaults to {@link DryRunStrategy#NONE}).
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
   * Optional declarative post-renderer applied during install rendering.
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
    if (!(obj instanceof InstallRequest other)) {
      return false;
    }
    return flagsEqual(other) && objectsEqual(other);
  }

  private boolean objectsEqual(InstallRequest other) {
    return namespace.equals(other.namespace)
        && Objects.equals(releaseName, other.releaseName)
        && Objects.equals(nameTemplate, other.nameTemplate)
        && chart.equals(other.chart)
        && values.equals(other.values)
        && Objects.equals(serverSideApply, other.serverSideApply)
        && Objects.equals(fieldManager, other.fieldManager)
        && waitStrategy == other.waitStrategy
        && Objects.equals(description, other.description)
        && labels.equals(other.labels)
        && dryRunStrategy == other.dryRunStrategy
        && Objects.equals(postRenderer, other.postRenderer)
        && Objects.equals(guardrails, other.guardrails);
  }

  private boolean flagsEqual(InstallRequest other) {
    return createNamespace == other.createNamespace
        && replace == other.replace
        && generateName == other.generateName
        && forceConflicts == other.forceConflicts
        && forceReplace == other.forceReplace
        && takeOwnership == other.takeOwnership
        && disableHooks == other.disableHooks
        && skipCrds == other.skipCrds
        && subNotes == other.subNotes
        && enableDns == other.enableDns
        && skipSchemaValidation == other.skipSchemaValidation
        && disableOpenApiValidation == other.disableOpenApiValidation
        && rollbackOnFailure == other.rollbackOnFailure
        && waitForJobs == other.waitForJobs
        && hideSecret == other.hideSecret;
  }

  @Override
  public int hashCode() {
    return Objects.hash(
        namespace,
        releaseName,
        generateName,
        nameTemplate,
        replace,
        chart,
        values,
        createNamespace,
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
        rollbackOnFailure,
        waitStrategy,
        waitForJobs,
        description,
        labels,
        dryRunStrategy,
        hideSecret,
        postRenderer,
        guardrails);
  }

  /** Fluent builder for {@link InstallRequest}. */
  public static final class Builder {
    private final String namespace;
    private final String releaseName;
    private final boolean generateName;
    private final String nameTemplate;
    private final ChartSource chart;
    private ValuesInput values = ValuesInput.empty();
    private boolean createNamespace;
    private boolean replace;
    private Boolean serverSideApply;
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
    private boolean rollbackOnFailure;
    private WaitStrategy waitStrategy = WaitStrategy.HOOK_ONLY;
    private boolean waitForJobs;
    private String description;
    private final Map<String, String> labels = new LinkedHashMap<>();
    private DryRunStrategy dryRunStrategy = DryRunStrategy.NONE;
    private boolean hideSecret;
    private PostRenderer postRenderer;
    private GuardrailPolicy guardrails;

    private Builder(
        String namespace,
        String releaseName,
        boolean generateName,
        String nameTemplate,
        ChartSource chart) {
      this.namespace = Objects.requireNonNull(namespace, "namespace");
      this.releaseName = releaseName;
      this.generateName = generateName;
      this.nameTemplate = nameTemplate;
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
     * Creates the target namespace if absent.
     *
     * @param createNamespace flag
     * @return this builder
     */
    public Builder createNamespace(boolean createNamespace) {
      this.createNamespace = createNamespace;
      return this;
    }

    /**
     * Reuses a previously uninstalled release name retained via {@code --keep-history} ({@code
     * --replace}).
     *
     * @param replace flag
     * @return this builder
     */
    public Builder replace(boolean replace) {
      this.replace = replace;
      return this;
    }

    /**
     * Explicitly enables or disables Server-Side Apply.
     *
     * @param serverSideApply flag
     * @return this builder
     */
    public Builder serverSideApply(boolean serverSideApply) {
      this.serverSideApply = serverSideApply;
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
     * Forces Server-Side Apply field conflicts.
     *
     * @param forceConflicts flag
     * @return this builder
     */
    public Builder forceConflicts(boolean forceConflicts) {
      this.forceConflicts = forceConflicts;
      return this;
    }

    /**
     * Forces resource replacement when updating.
     *
     * @param forceReplace flag
     * @return this builder
     */
    public Builder forceReplace(boolean forceReplace) {
      this.forceReplace = forceReplace;
      return this;
    }

    /**
     * Allows adopting existing resources.
     *
     * @param takeOwnership flag
     * @return this builder
     */
    public Builder takeOwnership(boolean takeOwnership) {
      this.takeOwnership = takeOwnership;
      return this;
    }

    /**
     * Disables hook execution.
     *
     * @param disableHooks flag
     * @return this builder
     */
    public Builder disableHooks(boolean disableHooks) {
      this.disableHooks = disableHooks;
      return this;
    }

    /**
     * Skips installing chart CRDs.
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
     * Skips chart JSON schema validation.
     *
     * @param skipSchemaValidation flag
     * @return this builder
     */
    public Builder skipSchemaValidation(boolean skipSchemaValidation) {
      this.skipSchemaValidation = skipSchemaValidation;
      return this;
    }

    /**
     * Disables Kubernetes OpenAPI schema validation.
     *
     * @param disable flag
     * @return this builder
     */
    public Builder disableOpenApiValidation(boolean disable) {
      this.disableOpenApiValidation = disable;
      return this;
    }

    /**
     * Enables atomic rollback/uninstall on failure.
     *
     * @param rollbackOnFailure flag
     * @return this builder
     */
    public Builder rollbackOnFailure(boolean rollbackOnFailure) {
      this.rollbackOnFailure = rollbackOnFailure;
      return this;
    }

    /**
     * Sets Helm wait strategy.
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
     * @param description release description
     * @return this builder
     */
    public Builder description(String description) {
      this.description = description;
      return this;
    }

    /**
     * Adds custom labels to the release storage object.
     *
     * @param labels label map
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
     * @param dryRunStrategy dry-run mode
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
     * @param guardrails guardrail policy, or {@code null} to clear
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
     * Builds the immutable install request.
     *
     * @return install request
     */
    public InstallRequest build() {
      return new InstallRequest(this);
    }
  }
}
