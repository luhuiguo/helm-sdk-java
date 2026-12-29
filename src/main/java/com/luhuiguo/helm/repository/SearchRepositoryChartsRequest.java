// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.repository;

import java.util.Objects;
import java.util.Optional;

/** Request to search a classic Helm chart repository index. */
public final class SearchRepositoryChartsRequest {
  private final String query;
  private final RepositoryVersionMode versionMode;
  private final boolean includeDevel;
  private final String expectedIndexSha256;
  private final boolean strictIndex;
  private final int limit;
  private final int offset;

  private SearchRepositoryChartsRequest(Builder b) {
    this.query = b.query == null ? "" : b.query;
    this.versionMode = b.versionMode == null ? RepositoryVersionMode.LATEST_ONLY : b.versionMode;
    this.includeDevel = b.includeDevel;
    this.expectedIndexSha256 = b.expectedIndexSha256;
    this.strictIndex = b.strictIndex;
    if (b.limit < 0 || b.offset < 0) {
      throw new IllegalArgumentException("limit and offset must be >= 0");
    }
    this.limit = b.limit;
    this.offset = b.offset;
  }

  /**
   * Starts a builder for searching repository charts.
   *
   * @return search builder
   */
  public static Builder builder() {
    return new Builder();
  }

  /**
   * Returns the optional case-insensitive search substring.
   *
   * @return query string (empty matches all)
   */
  public String query() {
    return query;
  }

  /**
   * Returns whether only latest or all versions are returned.
   *
   * @return version mode
   */
  public RepositoryVersionMode versionMode() {
    return versionMode;
  }

  /**
   * Whether prerelease (devel) chart versions are included.
   *
   * @return include devel flag
   */
  public boolean includeDevel() {
    return includeDevel;
  }

  /**
   * Optional expected SHA-256 of {@code index.yaml}.
   *
   * @return optional index SHA-256
   */
  public Optional<String> expectedIndexSha256() {
    return Optional.ofNullable(expectedIndexSha256);
  }

  /**
   * Whether strict YAML schema parsing is enforced on {@code index.yaml}.
   *
   * @return strict index flag
   */
  public boolean strictIndex() {
    return strictIndex;
  }

  /**
   * Maximum entries to return (0 for unbounded).
   *
   * @return limit
   */
  public int limit() {
    return limit;
  }

  /**
   * Zero-based offset into sorted matches.
   *
   * @return offset
   */
  public int offset() {
    return offset;
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (!(obj instanceof SearchRepositoryChartsRequest other)) {
      return false;
    }
    return includeDevel == other.includeDevel
        && strictIndex == other.strictIndex
        && limit == other.limit
        && offset == other.offset
        && query.equals(other.query)
        && versionMode == other.versionMode
        && Objects.equals(expectedIndexSha256, other.expectedIndexSha256);
  }

  @Override
  public int hashCode() {
    return Objects.hash(
        query, versionMode, includeDevel, expectedIndexSha256, strictIndex, limit, offset);
  }

  /** Fluent builder for {@link SearchRepositoryChartsRequest}. */
  public static final class Builder {
    private String query = "";
    private RepositoryVersionMode versionMode = RepositoryVersionMode.LATEST_ONLY;
    private boolean includeDevel;
    private String expectedIndexSha256;
    private boolean strictIndex;
    private int limit;
    private int offset;

    private Builder() {}

    /**
     * Sets the search substring filter.
     *
     * @param query search text
     * @return this builder
     */
    public Builder query(String query) {
      this.query = query;
      return this;
    }

    /**
     * Sets version grouping mode.
     *
     * @param mode version mode
     * @return this builder
     */
    public Builder versionMode(RepositoryVersionMode mode) {
      this.versionMode = Objects.requireNonNull(mode, "mode");
      return this;
    }

    /**
     * Includes prerelease chart versions.
     *
     * @param includeDevel flag
     * @return this builder
     */
    public Builder includeDevel(boolean includeDevel) {
      this.includeDevel = includeDevel;
      return this;
    }

    /**
     * Pins the fetched {@code index.yaml} SHA-256.
     *
     * @param sha256 lower-case 64-char hex digest
     * @return this builder
     */
    public Builder expectedIndexSha256(String sha256) {
      this.expectedIndexSha256 = sha256;
      return this;
    }

    /**
     * Enforces strict YAML schema decoding on {@code index.yaml}.
     *
     * @param strict flag
     * @return this builder
     */
    public Builder strictIndex(boolean strict) {
      this.strictIndex = strict;
      return this;
    }

    /**
     * Sets page limit.
     *
     * @param limit max results
     * @return this builder
     */
    public Builder limit(int limit) {
      this.limit = limit;
      return this;
    }

    /**
     * Sets page offset.
     *
     * @param offset zero-based offset
     * @return this builder
     */
    public Builder offset(int offset) {
      this.offset = offset;
      return this;
    }

    /**
     * Builds the request.
     *
     * @return search request
     */
    public SearchRepositoryChartsRequest build() {
      return new SearchRepositoryChartsRequest(this);
    }
  }
}
