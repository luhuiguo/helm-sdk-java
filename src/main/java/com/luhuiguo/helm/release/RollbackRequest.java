// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import java.util.Objects;
import java.util.Optional;
import java.util.function.UnaryOperator;

/**
 * Request to roll back a Helm release to a prior revision ({@code targetRevision=0} rolls back to
 * {@code latest - 1}).
 */
public final class RollbackRequest {
  private final ReleaseRef release;
  private final int targetRevision;
  private final ServerSideApplyMode serverSideApply;
  private final String fieldManager;
  private final boolean forceConflicts;
  private final boolean forceReplace;
  private final boolean cleanupOnFail;
  private final boolean disableHooks;
  private final int maxHistory;
  private final WaitStrategy waitStrategy;
  private final boolean waitForJobs;
  private final String description;
  private final DryRunStrategy dryRunStrategy;
  private final GuardrailPolicy guardrails;

  private RollbackRequest(Builder b) {
    this.release = Objects.requireNonNull(b.release, "release");
    if (b.targetRevision < 0) {
      throw new IllegalArgumentException("targetRevision must be >= 0");
    }
    if (b.maxHistory < 0) {
      throw new IllegalArgumentException("maxHistory must be >= 0");
    }
    this.targetRevision = b.targetRevision;
    this.serverSideApply = b.serverSideApply == null ? ServerSideApplyMode.AUTO : b.serverSideApply;
    this.fieldManager = b.fieldManager;
    this.forceConflicts = b.forceConflicts;
    this.forceReplace = b.forceReplace;
    this.cleanupOnFail = b.cleanupOnFail;
    this.disableHooks = b.disableHooks;
    this.maxHistory = b.maxHistory;
    this.waitStrategy = b.waitStrategy == null ? WaitStrategy.HOOK_ONLY : b.waitStrategy;
    this.waitForJobs = b.waitForJobs;
    this.description = b.description;
    this.dryRunStrategy = b.dryRunStrategy == null ? DryRunStrategy.NONE : b.dryRunStrategy;
    this.guardrails = b.guardrails;
  }

  /**
   * Starts a builder to roll back a release to a target revision (0 means previous revision).
   *
   * @param release target release reference
   * @param targetRevision historical revision number (0 for previous)
   * @return rollback builder
   */
  public static Builder builder(ReleaseRef release, int targetRevision) {
    return new Builder(release, targetRevision);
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
   * Target revision number (0 means previous revision).
   *
   * @return target revision
   */
  public int targetRevision() {
    return targetRevision;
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
   * Forces SSA conflicts.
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
   * Cleans up newly created resources on failure.
   *
   * @return flag
   */
  public boolean cleanupOnFail() {
    return cleanupOnFail;
  }

  /**
   * Disables hooks.
   *
   * @return flag
   */
  public boolean disableHooks() {
    return disableHooks;
  }

  /**
   * Max history revisions retained.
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
   * Waits for Jobs.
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
   * Dry-run strategy.
   *
   * @return dry-run strategy
   */
  public DryRunStrategy dryRunStrategy() {
    return dryRunStrategy;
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
    if (!(obj instanceof RollbackRequest other)) {
      return false;
    }
    return targetRevision == other.targetRevision
        && forceConflicts == other.forceConflicts
        && forceReplace == other.forceReplace
        && cleanupOnFail == other.cleanupOnFail
        && disableHooks == other.disableHooks
        && maxHistory == other.maxHistory
        && waitForJobs == other.waitForJobs
        && release.equals(other.release)
        && serverSideApply == other.serverSideApply
        && Objects.equals(fieldManager, other.fieldManager)
        && waitStrategy == other.waitStrategy
        && Objects.equals(description, other.description)
        && dryRunStrategy == other.dryRunStrategy
        && Objects.equals(guardrails, other.guardrails);
  }

  @Override
  public int hashCode() {
    return Objects.hash(
        release,
        targetRevision,
        serverSideApply,
        fieldManager,
        forceConflicts,
        forceReplace,
        cleanupOnFail,
        disableHooks,
        maxHistory,
        waitStrategy,
        waitForJobs,
        description,
        dryRunStrategy,
        guardrails);
  }

  /** Fluent builder for {@link RollbackRequest}. */
  public static final class Builder {
    private final ReleaseRef release;
    private final int targetRevision;
    private ServerSideApplyMode serverSideApply = ServerSideApplyMode.AUTO;
    private String fieldManager;
    private boolean forceConflicts;
    private boolean forceReplace;
    private boolean cleanupOnFail;
    private boolean disableHooks;
    private int maxHistory;
    private WaitStrategy waitStrategy = WaitStrategy.HOOK_ONLY;
    private boolean waitForJobs;
    private String description;
    private DryRunStrategy dryRunStrategy = DryRunStrategy.NONE;
    private GuardrailPolicy guardrails;

    private Builder(ReleaseRef release, int targetRevision) {
      this.release = Objects.requireNonNull(release, "release");
      this.targetRevision = targetRevision;
    }

    /**
     * Sets Server-Side Apply mode.
     *
     * @param serverSideApply mode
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
     * Cleans up resources on failure.
     *
     * @param cleanupOnFail flag
     * @return this builder
     */
    public Builder cleanupOnFail(boolean cleanupOnFail) {
      this.cleanupOnFail = cleanupOnFail;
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
     * Sets max history revisions.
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
     * Waits for Jobs.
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
     * Builds the immutable rollback request.
     *
     * @return rollback request
     */
    public RollbackRequest build() {
      return new RollbackRequest(this);
    }
  }
}
