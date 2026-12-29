// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.oci;

import java.util.Objects;
import java.util.Optional;

/**
 * Request to pull a generic OCI artifact payload (such as an SBOM, attestation, or auxiliary
 * metadata blob) from an OCI registry repository.
 */
public final class PullOciArtifactRequest {
  private final String reference;
  private final String expectedDigest;
  private final String expectedPayloadSha256;

  private PullOciArtifactRequest(Builder b) {
    Objects.requireNonNull(b.reference, "reference");
    if (b.reference.isBlank()) {
      throw new IllegalArgumentException("reference must not be blank");
    }
    this.reference = b.reference;
    this.expectedDigest = b.expectedDigest;
    this.expectedPayloadSha256 = b.expectedPayloadSha256;
  }

  /**
   * Creates a pull request for an OCI tag or digest reference.
   *
   * @param reference tag or {@code sha256:...} digest
   * @return pull artifact request
   */
  public static PullOciArtifactRequest of(String reference) {
    return builder(reference).build();
  }

  /**
   * Starts a builder to pull a generic OCI artifact.
   *
   * @param reference tag or {@code sha256:...} digest
   * @return builder
   */
  public static Builder builder(String reference) {
    return new Builder(reference);
  }

  /**
   * OCI tag or digest reference.
   *
   * @return reference
   */
  public String reference() {
    return reference;
  }

  /**
   * Optional expected OCI manifest digest ({@code sha256:...}).
   *
   * @return optional expected digest
   */
  public Optional<String> expectedDigest() {
    return Optional.ofNullable(expectedDigest);
  }

  /**
   * Optional expected lower-case hex SHA-256 of the artifact payload layer.
   *
   * @return optional payload SHA-256
   */
  public Optional<String> expectedPayloadSha256() {
    return Optional.ofNullable(expectedPayloadSha256);
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (!(obj instanceof PullOciArtifactRequest other)) {
      return false;
    }
    return reference.equals(other.reference)
        && Objects.equals(expectedDigest, other.expectedDigest)
        && Objects.equals(expectedPayloadSha256, other.expectedPayloadSha256);
  }

  @Override
  public int hashCode() {
    return Objects.hash(reference, expectedDigest, expectedPayloadSha256);
  }

  /** Fluent builder for {@link PullOciArtifactRequest}. */
  public static final class Builder {
    private final String reference;
    private String expectedDigest;
    private String expectedPayloadSha256;

    private Builder(String reference) {
      this.reference = Objects.requireNonNull(reference, "reference");
    }

    /**
     * Pins expected manifest digest ({@code sha256:...}).
     *
     * @param expectedDigest manifest digest
     * @return this builder
     */
    public Builder expectedDigest(String expectedDigest) {
      this.expectedDigest = expectedDigest;
      return this;
    }

    /**
     * Pins expected lower-case hex SHA-256 of the artifact payload bytes.
     *
     * @param sha256 payload SHA-256 hex digest
     * @return this builder
     */
    public Builder expectedPayloadSha256(String sha256) {
      this.expectedPayloadSha256 = sha256;
      return this;
    }

    /**
     * Builds the immutable request.
     *
     * @return pull OCI artifact request
     */
    public PullOciArtifactRequest build() {
      return new PullOciArtifactRequest(this);
    }
  }
}
