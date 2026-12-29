// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import java.util.Collection;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Request to list Helm releases in a specific namespace or across all namespaces with filtering,
 * deterministic sorting, and pagination.
 */
public final class ListReleasesRequest {
  private final String namespace;
  private final boolean allNamespaces;
  private final String filter;
  private final String selector;
  private final Set<ReleaseStatus> statuses;
  private final ReleaseSort sort;
  private final int limit;
  private final int offset;

  private ListReleasesRequest(Builder b) {
    this.allNamespaces = b.allNamespaces;
    this.namespace = b.namespace;
    if (!allNamespaces && (namespace == null || namespace.isBlank())) {
      throw new IllegalArgumentException("Provide namespace or set allNamespaces(true)");
    }
    if (b.limit < 0 || b.offset < 0) {
      throw new IllegalArgumentException("limit and offset must be >= 0");
    }
    this.filter = b.filter;
    this.selector = b.selector;
    this.statuses = Set.copyOf(b.statuses);
    this.sort = b.sort == null ? ReleaseSort.NAME_ASC : b.sort;
    this.limit = b.limit;
    this.offset = b.offset;
  }

  /**
   * Starts a builder scoped to a single namespace.
   *
   * @param namespace target namespace
   * @return builder
   */
  public static Builder inNamespace(String namespace) {
    return new Builder(Objects.requireNonNull(namespace, "namespace"), false);
  }

  /**
   * Starts a builder listing releases across all namespaces.
   *
   * @return builder
   */
  public static Builder allNamespaces() {
    return new Builder(null, true);
  }

  /**
   * Optional target namespace (empty when {@link #isAllNamespaces()} is {@code true}).
   *
   * @return optional namespace
   */
  public Optional<String> namespace() {
    return Optional.ofNullable(namespace);
  }

  /**
   * Whether to list across all namespaces.
   *
   * @return flag
   */
  public boolean isAllNamespaces() {
    return allNamespaces;
  }

  /**
   * Optional release name regex filter.
   *
   * @return optional filter
   */
  public Optional<String> filter() {
    return Optional.ofNullable(filter);
  }

  /**
   * Optional Kubernetes label selector expression.
   *
   * @return optional selector
   */
  public Optional<String> selector() {
    return Optional.ofNullable(selector);
  }

  /**
   * Optional release status filter set (empty uses Helm defaults: deployed, failed, pending).
   *
   * @return immutable status set
   */
  public Set<ReleaseStatus> statuses() {
    return statuses;
  }

  /**
   * Deterministic sort order (defaults to {@link ReleaseSort#NAME_ASC}).
   *
   * @return sort order
   */
  public ReleaseSort sort() {
    return sort;
  }

  /**
   * Maximum results per page (0 means all).
   *
   * @return page limit
   */
  public int limit() {
    return limit;
  }

  /**
   * Zero-based result offset.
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
    if (!(obj instanceof ListReleasesRequest other)) {
      return false;
    }
    return allNamespaces == other.allNamespaces
        && limit == other.limit
        && offset == other.offset
        && Objects.equals(namespace, other.namespace)
        && Objects.equals(filter, other.filter)
        && Objects.equals(selector, other.selector)
        && statuses.equals(other.statuses)
        && sort == other.sort;
  }

  @Override
  public int hashCode() {
    return Objects.hash(namespace, allNamespaces, filter, selector, statuses, sort, limit, offset);
  }

  /** Fluent builder for {@link ListReleasesRequest}. */
  public static final class Builder {
    private final String namespace;
    private final boolean allNamespaces;
    private String filter;
    private String selector;
    private final EnumSet<ReleaseStatus> statuses = EnumSet.noneOf(ReleaseStatus.class);
    private ReleaseSort sort = ReleaseSort.NAME_ASC;
    private int limit;
    private int offset;

    private Builder(String namespace, boolean allNamespaces) {
      this.namespace = namespace;
      this.allNamespaces = allNamespaces;
    }

    /**
     * Sets a release name regex filter.
     *
     * @param filter regex string
     * @return this builder
     */
    public Builder filter(String filter) {
      this.filter = filter;
      return this;
    }

    /**
     * Sets a Kubernetes label selector.
     *
     * @param selector label selector
     * @return this builder
     */
    public Builder selector(String selector) {
      this.selector = selector;
      return this;
    }

    /**
     * Filters by release statuses.
     *
     * @param statuses statuses to include
     * @return this builder
     */
    public Builder statuses(Collection<ReleaseStatus> statuses) {
      this.statuses.clear();
      if (statuses != null) {
        this.statuses.addAll(statuses);
      }
      return this;
    }

    /**
     * Sets deterministic sort order.
     *
     * @param sort sort mode
     * @return this builder
     */
    public Builder sort(ReleaseSort sort) {
      this.sort = Objects.requireNonNull(sort, "sort");
      return this;
    }

    /**
     * Sets page limit (0 for all).
     *
     * @param limit page size
     * @return this builder
     */
    public Builder limit(int limit) {
      this.limit = limit;
      return this;
    }

    /**
     * Sets zero-based page offset.
     *
     * @param offset offset
     * @return this builder
     */
    public Builder offset(int offset) {
      this.offset = offset;
      return this;
    }

    /**
     * Builds the immutable list request.
     *
     * @return list request
     */
    public ListReleasesRequest build() {
      return new ListReleasesRequest(this);
    }
  }
}
