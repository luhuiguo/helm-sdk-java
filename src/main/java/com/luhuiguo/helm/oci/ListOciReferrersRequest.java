// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.oci;

import java.util.Objects;
import java.util.Optional;

/**
 * Request to list OCI 1.1 referrers (such as SBOMs, Cosign/Notation signatures, or attestations)
 * attached to a subject manifest digest in an OCI repository.
 */
public final class ListOciReferrersRequest {
  private final String subjectDigest;
  private final String artifactType;
  private final int limit;

  private ListOciReferrersRequest(Builder b) {
    Objects.requireNonNull(b.subjectDigest, "subjectDigest");
    String trimmed = b.subjectDigest.trim();
    if (trimmed.isEmpty() || !trimmed.contains(":")) {
      throw new IllegalArgumentException(
          "subjectDigest must be a valid OCI digest (e.g., sha256:...)");
    }
    if (b.limit < 0) {
      throw new IllegalArgumentException("limit must be >= 0");
    }
    this.subjectDigest = trimmed;
    this.artifactType =
        b.artifactType == null || b.artifactType.isBlank() ? null : b.artifactType.trim();
    this.limit = b.limit;
  }

  /**
   * Creates a request to list all referrers for a subject manifest digest.
   *
   * @param subjectDigest canonical subject manifest digest (e.g., {@code sha256:...})
   * @return referrers request
   */
  public static ListOciReferrersRequest of(String subjectDigest) {
    return builder(subjectDigest).build();
  }

  /**
   * Starts a builder to list OCI 1.1 referrers for a subject manifest digest.
   *
   * @param subjectDigest canonical subject manifest digest (e.g., {@code sha256:...})
   * @return request builder
   */
  public static Builder builder(String subjectDigest) {
    return new Builder(subjectDigest);
  }

  /**
   * Canonical subject manifest digest.
   *
   * @return subject digest
   */
  public String subjectDigest() {
    return subjectDigest;
  }

  /**
   * Optional OCI 1.1 {@code artifactType} filter.
   *
   * @return optional artifact type
   */
  public Optional<String> artifactType() {
    return Optional.ofNullable(artifactType);
  }

  /**
   * Maximum number of referrer descriptors to return ({@code 0} uses SDK default).
   *
   * @return limit
   */
  public int limit() {
    return limit;
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (!(obj instanceof ListOciReferrersRequest other)) {
      return false;
    }
    return limit == other.limit
        && subjectDigest.equals(other.subjectDigest)
        && Objects.equals(artifactType, other.artifactType);
  }

  @Override
  public int hashCode() {
    return Objects.hash(subjectDigest, artifactType, limit);
  }

  @Override
  public String toString() {
    return "ListOciReferrersRequest[subjectDigest="
        + subjectDigest
        + ", artifactType="
        + (artifactType == null ? "<all>" : artifactType)
        + ", limit="
        + limit
        + "]";
  }

  /** Fluent builder for {@link ListOciReferrersRequest}. */
  public static final class Builder {
    private final String subjectDigest;
    private String artifactType;
    private int limit;

    private Builder(String subjectDigest) {
      this.subjectDigest = Objects.requireNonNull(subjectDigest, "subjectDigest");
    }

    /**
     * Filters referrers to a specific OCI {@code artifactType}.
     *
     * @param artifactType artifact type filter
     * @return this builder
     */
    public Builder artifactType(String artifactType) {
      this.artifactType = artifactType;
      return this;
    }

    /**
     * Sets the maximum number of referrer descriptors to return ({@code 0} for SDK default).
     *
     * @param limit max referrers
     * @return this builder
     */
    public Builder limit(int limit) {
      this.limit = limit;
      return this;
    }

    /**
     * Builds the immutable referrers request.
     *
     * @return referrers request
     */
    public ListOciReferrersRequest build() {
      return new ListOciReferrersRequest(this);
    }
  }
}
