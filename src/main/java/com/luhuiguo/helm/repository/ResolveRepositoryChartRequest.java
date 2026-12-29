// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.repository;

import java.util.Objects;
import java.util.Optional;

/** Request to resolve a chart version from a classic repository index. */
public final class ResolveRepositoryChartRequest {
  private final String chartName;
  private final String version;
  private final boolean includeDevel;
  private final String expectedIndexSha256;
  private final boolean strictIndex;

  private ResolveRepositoryChartRequest(Builder b) {
    Objects.requireNonNull(b.chartName, "chartName");
    if (b.chartName.isBlank()) {
      throw new IllegalArgumentException("chartName must not be blank");
    }
    this.chartName = b.chartName;
    this.version = b.version;
    this.includeDevel = b.includeDevel;
    this.expectedIndexSha256 = b.expectedIndexSha256;
    this.strictIndex = b.strictIndex;
  }

  /**
   * Starts a builder for resolving a chart by name.
   *
   * @param chartName exact chart name
   * @return resolve builder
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
   * Optional exact version or SemVer constraint (empty resolves latest).
   *
   * @return optional version expression
   */
  public Optional<String> version() {
    return Optional.ofNullable(version);
  }

  /**
   * Whether prerelease versions are eligible.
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
   * Whether strict YAML parsing is enforced.
   *
   * @return strict flag
   */
  public boolean strictIndex() {
    return strictIndex;
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (!(obj instanceof ResolveRepositoryChartRequest other)) {
      return false;
    }
    return includeDevel == other.includeDevel
        && strictIndex == other.strictIndex
        && chartName.equals(other.chartName)
        && Objects.equals(version, other.version)
        && Objects.equals(expectedIndexSha256, other.expectedIndexSha256);
  }

  @Override
  public int hashCode() {
    return Objects.hash(chartName, version, includeDevel, expectedIndexSha256, strictIndex);
  }

  /** Fluent builder for {@link ResolveRepositoryChartRequest}. */
  public static final class Builder {
    private final String chartName;
    private String version;
    private boolean includeDevel;
    private String expectedIndexSha256;
    private boolean strictIndex;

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
     * Enforces strict index YAML parsing.
     *
     * @param strict flag
     * @return this builder
     */
    public Builder strictIndex(boolean strict) {
      this.strictIndex = strict;
      return this;
    }

    /**
     * Builds the request.
     *
     * @return resolve request
     */
    public ResolveRepositoryChartRequest build() {
      return new ResolveRepositoryChartRequest(this);
    }
  }
}
