// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Request to execute a previously previewed Server-Side Apply upgrade pinned to its stable
 * generation-based {@code expectedPlanSha256}.
 */
public final class ServerSideUpgradeRequest {
  private final ServerSideUpgradePreviewRequest preview;
  private final String expectedPlanSha256;
  private final WaitStrategy waitStrategy;
  private final boolean waitForJobs;
  private final boolean rollbackOnFailure;
  private final boolean cleanupOnFail;
  private final int maxHistory;
  private final String description;
  private final Map<String, String> labels;

  private ServerSideUpgradeRequest(Builder b) {
    this.preview = Objects.requireNonNull(b.preview, "preview");
    this.expectedPlanSha256 = Objects.requireNonNull(b.expectedPlanSha256, "expectedPlanSha256");
    if (!expectedPlanSha256.matches("[0-9a-f]{64}")) {
      throw new IllegalArgumentException(
          "expectedPlanSha256 must be a lower-case 64-character hex string");
    }
    if (b.maxHistory < 0) {
      throw new IllegalArgumentException("maxHistory must be >= 0");
    }
    this.waitStrategy = b.waitStrategy == null ? WaitStrategy.HOOK_ONLY : b.waitStrategy;
    this.waitForJobs = b.waitForJobs;
    this.rollbackOnFailure = b.rollbackOnFailure;
    this.cleanupOnFail = b.cleanupOnFail;
    this.maxHistory = b.maxHistory;
    this.description = b.description;
    this.labels = Map.copyOf(b.labels);
  }

  /**
   * Starts a builder to execute an approved SSA plan.
   *
   * @param preview identical SSA preview specification
   * @param expectedPlanSha256 approved {@code planSha256} from {@link PreviewResult#planSha256()}
   * @return SSA upgrade builder
   */
  public static Builder builder(
      ServerSideUpgradePreviewRequest preview, String expectedPlanSha256) {
    return new Builder(preview, expectedPlanSha256);
  }

  /**
   * Underlying SSA preview specification.
   *
   * @return preview request
   */
  public ServerSideUpgradePreviewRequest preview() {
    return preview;
  }

  /**
   * Approved generation-pinned plan SHA-256 digest.
   *
   * @return plan SHA-256
   */
  public String expectedPlanSha256() {
    return expectedPlanSha256;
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
   * Waits for Jobs to finish.
   *
   * @return flag
   */
  public boolean waitForJobs() {
    return waitForJobs;
  }

  /**
   * Automatically rolls back to the previous release on failure. Per official Helm v4 semantics,
   * enabling {@code rollbackOnFailure} promotes {@link WaitStrategy#HOOK_ONLY} to {@link
   * WaitStrategy#WATCHER}.
   *
   * @return flag
   */
  public boolean rollbackOnFailure() {
    return rollbackOnFailure;
  }

  /**
   * Deletes newly created resources if the Server-Side Apply upgrade fails.
   *
   * @return flag
   */
  public boolean cleanupOnFail() {
    return cleanupOnFail;
  }

  /**
   * Maximum release history revisions retained.
   *
   * @return max history
   */
  public int maxHistory() {
    return maxHistory;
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

  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (!(obj instanceof ServerSideUpgradeRequest other)) {
      return false;
    }
    return waitForJobs == other.waitForJobs
        && rollbackOnFailure == other.rollbackOnFailure
        && cleanupOnFail == other.cleanupOnFail
        && maxHistory == other.maxHistory
        && preview.equals(other.preview)
        && expectedPlanSha256.equals(other.expectedPlanSha256)
        && waitStrategy == other.waitStrategy
        && Objects.equals(description, other.description)
        && labels.equals(other.labels);
  }

  @Override
  public int hashCode() {
    return Objects.hash(
        preview,
        expectedPlanSha256,
        waitStrategy,
        waitForJobs,
        rollbackOnFailure,
        cleanupOnFail,
        maxHistory,
        description,
        labels);
  }

  /** Fluent builder for {@link ServerSideUpgradeRequest}. */
  public static final class Builder {
    private final ServerSideUpgradePreviewRequest preview;
    private final String expectedPlanSha256;
    private WaitStrategy waitStrategy = WaitStrategy.HOOK_ONLY;
    private boolean waitForJobs;
    private boolean rollbackOnFailure;
    private boolean cleanupOnFail;
    private int maxHistory;
    private String description;
    private final Map<String, String> labels = new LinkedHashMap<>();

    private Builder(ServerSideUpgradePreviewRequest preview, String expectedPlanSha256) {
      this.preview = Objects.requireNonNull(preview, "preview");
      this.expectedPlanSha256 = Objects.requireNonNull(expectedPlanSha256, "expectedPlanSha256");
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
     * Automatically rolls back to the previous revision if the upgrade fails. Promotes {@link
     * WaitStrategy#HOOK_ONLY} to {@link WaitStrategy#WATCHER} per official Helm v4 semantics.
     *
     * @param rollbackOnFailure flag
     * @return this builder
     */
    public Builder rollbackOnFailure(boolean rollbackOnFailure) {
      this.rollbackOnFailure = rollbackOnFailure;
      return this;
    }

    /**
     * Deletes newly created resources if the upgrade fails.
     *
     * @param cleanupOnFail flag
     * @return this builder
     */
    public Builder cleanupOnFail(boolean cleanupOnFail) {
      this.cleanupOnFail = cleanupOnFail;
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
     * Builds the immutable SSA upgrade request.
     *
     * @return SSA upgrade request
     */
    public ServerSideUpgradeRequest build() {
      return new ServerSideUpgradeRequest(this);
    }
  }
}
