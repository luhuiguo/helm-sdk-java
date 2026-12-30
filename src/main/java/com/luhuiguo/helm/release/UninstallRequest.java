// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import java.util.Objects;
import java.util.Optional;
import java.util.function.UnaryOperator;

/** Request to uninstall a Helm release from a Kubernetes cluster. */
public final class UninstallRequest {
  private final ReleaseRef release;
  private final boolean keepHistory;
  private final boolean ignoreNotFound;
  private final boolean disableHooks;
  private final DeletionPropagation deletionPropagation;
  private final WaitStrategy waitStrategy;
  private final String description;
  private final boolean dryRun;
  private final GuardrailPolicy guardrails;

  private UninstallRequest(Builder b) {
    this.release = Objects.requireNonNull(b.release, "release");
    this.keepHistory = b.keepHistory;
    this.ignoreNotFound = b.ignoreNotFound;
    this.disableHooks = b.disableHooks;
    this.deletionPropagation =
        b.deletionPropagation == null ? DeletionPropagation.BACKGROUND : b.deletionPropagation;
    this.waitStrategy = b.waitStrategy == null ? WaitStrategy.HOOK_ONLY : b.waitStrategy;
    this.description = b.description;
    this.dryRun = b.dryRun;
    this.guardrails = b.guardrails;
  }

  /**
   * Starts a builder to uninstall a release.
   *
   * @param release target release reference
   * @return uninstall builder
   */
  public static Builder builder(ReleaseRef release) {
    return new Builder(release);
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
   * Retains release history records after uninstall.
   *
   * @return flag
   */
  public boolean keepHistory() {
    return keepHistory;
  }

  /**
   * Succeeds idempotently when the release does not exist.
   *
   * @return flag
   */
  public boolean ignoreNotFound() {
    return ignoreNotFound;
  }

  /**
   * Disables pre/post-delete hooks.
   *
   * @return flag
   */
  public boolean disableHooks() {
    return disableHooks;
  }

  /**
   * Kubernetes cascading deletion propagation policy.
   *
   * @return deletion propagation
   */
  public DeletionPropagation deletionPropagation() {
    return deletionPropagation;
  }

  /**
   * Wait strategy for resource deletion.
   *
   * @return wait strategy
   */
  public WaitStrategy waitStrategy() {
    return waitStrategy;
  }

  /**
   * Optional custom description.
   *
   * @return optional description
   */
  public Optional<String> description() {
    return Optional.ofNullable(description);
  }

  /**
   * Simulates uninstall without deleting resources or release storage.
   *
   * @return dry-run flag
   */
  public boolean dryRun() {
    return dryRun;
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
    if (!(obj instanceof UninstallRequest other)) {
      return false;
    }
    return keepHistory == other.keepHistory
        && ignoreNotFound == other.ignoreNotFound
        && disableHooks == other.disableHooks
        && dryRun == other.dryRun
        && release.equals(other.release)
        && deletionPropagation == other.deletionPropagation
        && waitStrategy == other.waitStrategy
        && Objects.equals(description, other.description)
        && Objects.equals(guardrails, other.guardrails);
  }

  @Override
  public int hashCode() {
    return Objects.hash(
        release,
        keepHistory,
        ignoreNotFound,
        disableHooks,
        deletionPropagation,
        waitStrategy,
        description,
        dryRun,
        guardrails);
  }

  /** Fluent builder for {@link UninstallRequest}. */
  public static final class Builder {
    private final ReleaseRef release;
    private boolean keepHistory;
    private boolean ignoreNotFound;
    private boolean disableHooks;
    private DeletionPropagation deletionPropagation = DeletionPropagation.BACKGROUND;
    private WaitStrategy waitStrategy = WaitStrategy.HOOK_ONLY;
    private String description;
    private boolean dryRun;
    private GuardrailPolicy guardrails;

    private Builder(ReleaseRef release) {
      this.release = Objects.requireNonNull(release, "release");
    }

    /**
     * Retains release history after uninstall.
     *
     * @param keepHistory flag
     * @return this builder
     */
    public Builder keepHistory(boolean keepHistory) {
      this.keepHistory = keepHistory;
      return this;
    }

    /**
     * Ignores missing release errors.
     *
     * @param ignoreNotFound flag
     * @return this builder
     */
    public Builder ignoreNotFound(boolean ignoreNotFound) {
      this.ignoreNotFound = ignoreNotFound;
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
     * Sets deletion propagation policy.
     *
     * @param propagation policy
     * @return this builder
     */
    public Builder deletionPropagation(DeletionPropagation propagation) {
      this.deletionPropagation = Objects.requireNonNull(propagation, "propagation");
      return this;
    }

    /**
     * Sets wait strategy.
     *
     * @param waitStrategy strategy
     * @return this builder
     */
    public Builder waitStrategy(WaitStrategy waitStrategy) {
      this.waitStrategy = Objects.requireNonNull(waitStrategy, "waitStrategy");
      return this;
    }

    /**
     * Sets custom uninstall description.
     *
     * @param description description
     * @return this builder
     */
    public Builder description(String description) {
      this.description = description;
      return this;
    }

    /**
     * Simulates uninstall without mutating cluster state.
     *
     * @param dryRun flag
     * @return this builder
     */
    public Builder dryRun(boolean dryRun) {
      this.dryRun = dryRun;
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
     * Builds the immutable uninstall request.
     *
     * @return uninstall request
     */
    public UninstallRequest build() {
      return new UninstallRequest(this);
    }
  }
}
