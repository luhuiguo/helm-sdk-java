// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.repository;

import java.util.Objects;
import java.util.Optional;

/**
 * Request to download and verify a chart archive from a classic repository.
 *
 * <p>When a chart entry lists multiple mirror URLs, transport/HTTP download failures advance to the
 * next mirror, whereas a SHA-256 digest mismatch or corrupt archive fails immediately (fail-closed)
 * without silently falling back to another mirror.
 */
public final class PullRepositoryChartRequest {
  private final String chartName;
  private final String version;
  private final boolean includeDevel;
  private final String expectedIndexSha256;
  private final String expectedChartSha256;
  private final RepositoryIntegrityPolicy integrityPolicy;
  private final boolean strictIndex;
  private final boolean fetchProvenance;

  private PullRepositoryChartRequest(Builder b) {
    Objects.requireNonNull(b.chartName, "chartName");
    if (b.chartName.isBlank()) {
      throw new IllegalArgumentException("chartName must not be blank");
    }
    this.chartName = b.chartName;
    this.version = b.version;
    this.includeDevel = b.includeDevel;
    this.expectedIndexSha256 = b.expectedIndexSha256;
    this.expectedChartSha256 = b.expectedChartSha256;
    this.integrityPolicy =
        b.integrityPolicy == null ? RepositoryIntegrityPolicy.VERIFY_IF_PRESENT : b.integrityPolicy;
    this.strictIndex = b.strictIndex;
    this.fetchProvenance = b.fetchProvenance;
  }

  /**
   * Starts a builder to pull a chart by name.
   *
   * @param chartName exact chart name
   * @return pull builder
   */
  public static Builder builder(String chartName) {
    return new Builder(chartName);
  }

  /**
   * Returns the chart name.
   *
   * @return chart name
   */
  public String chartName() {
    return chartName;
  }

  /**
   * Returns optional exact version or SemVer constraint.
   *
   * @return optional version
   */
  public Optional<String> version() {
    return Optional.ofNullable(version);
  }

  /**
   * Whether prerelease versions are included.
   *
   * @return include devel flag
   */
  public boolean includeDevel() {
    return includeDevel;
  }

  /**
   * Optional expected {@code index.yaml} SHA-256.
   *
   * @return optional index SHA-256
   */
  public Optional<String> expectedIndexSha256() {
    return Optional.ofNullable(expectedIndexSha256);
  }

  /**
   * Optional expected chart archive SHA-256.
   *
   * @return optional chart SHA-256
   */
  public Optional<String> expectedChartSha256() {
    return Optional.ofNullable(expectedChartSha256);
  }

  /**
   * Returns digest pin integrity policy.
   *
   * @return integrity policy
   */
  public RepositoryIntegrityPolicy integrityPolicy() {
    return integrityPolicy;
  }

  /**
   * Whether strict index YAML parsing is enforced.
   *
   * @return strict flag
   */
  public boolean strictIndex() {
    return strictIndex;
  }

  /**
   * Whether to also fetch {@code <chartUrl>.prov} alongside the chart archive.
   *
   * @return fetchProvenance flag
   */
  public boolean fetchProvenance() {
    return fetchProvenance;
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (!(obj instanceof PullRepositoryChartRequest other)) {
      return false;
    }
    return includeDevel == other.includeDevel
        && strictIndex == other.strictIndex
        && fetchProvenance == other.fetchProvenance
        && chartName.equals(other.chartName)
        && Objects.equals(version, other.version)
        && Objects.equals(expectedIndexSha256, other.expectedIndexSha256)
        && Objects.equals(expectedChartSha256, other.expectedChartSha256)
        && integrityPolicy == other.integrityPolicy;
  }

  @Override
  public int hashCode() {
    return Objects.hash(
        chartName,
        version,
        includeDevel,
        expectedIndexSha256,
        expectedChartSha256,
        integrityPolicy,
        strictIndex,
        fetchProvenance);
  }

  /** Fluent builder for {@link PullRepositoryChartRequest}. */
  public static final class Builder {
    private final String chartName;
    private String version;
    private boolean includeDevel;
    private String expectedIndexSha256;
    private String expectedChartSha256;
    private RepositoryIntegrityPolicy integrityPolicy = RepositoryIntegrityPolicy.VERIFY_IF_PRESENT;
    private boolean strictIndex;
    private boolean fetchProvenance;

    private Builder(String chartName) {
      this.chartName = Objects.requireNonNull(chartName, "chartName");
    }

    /**
     * Sets exact version or SemVer constraint.
     *
     * @param version version or constraint
     * @return this builder
     */
    public Builder version(String version) {
      this.version = version;
      return this;
    }

    /**
     * Includes prerelease versions.
     *
     * @param includeDevel flag
     * @return this builder
     */
    public Builder includeDevel(boolean includeDevel) {
      this.includeDevel = includeDevel;
      return this;
    }

    /**
     * Pins {@code index.yaml} SHA-256.
     *
     * @param sha256 lower-case hex digest
     * @return this builder
     */
    public Builder expectedIndexSha256(String sha256) {
      this.expectedIndexSha256 = sha256;
      return this;
    }

    /**
     * Pins downloaded archive SHA-256.
     *
     * @param sha256 lower-case hex digest
     * @return this builder
     */
    public Builder expectedChartSha256(String sha256) {
      this.expectedChartSha256 = sha256;
      return this;
    }

    /**
     * Sets integrity pin policy.
     *
     * @param policy integrity policy
     * @return this builder
     */
    public Builder integrityPolicy(RepositoryIntegrityPolicy policy) {
      this.integrityPolicy = Objects.requireNonNull(policy, "policy");
      return this;
    }

    /**
     * Enforces strict YAML index parsing.
     *
     * @param strict flag
     * @return this builder
     */
    public Builder strictIndex(boolean strict) {
      this.strictIndex = strict;
      return this;
    }

    /**
     * Fetches {@code <chartUrl>.prov} alongside the chart archive.
     *
     * @param fetchProvenance flag
     * @return this builder
     */
    public Builder fetchProvenance(boolean fetchProvenance) {
      this.fetchProvenance = fetchProvenance;
      return this;
    }

    /**
     * Builds the request.
     *
     * @return pull request
     */
    public PullRepositoryChartRequest build() {
      return new PullRepositoryChartRequest(this);
    }
  }
}
