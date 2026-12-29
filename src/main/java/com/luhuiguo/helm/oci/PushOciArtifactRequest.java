// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.oci;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Request to push a generic OCI 1.1 artifact (such as an SBOM, signature, or attestation blob) to
 * an OCI registry repository.
 */
public final class PushOciArtifactRequest {
  private final String tag;
  private final String artifactType;
  private final String mediaType;
  private final byte[] payload;
  private final Map<String, String> annotations;
  private final boolean allowTagOverwrite;

  private PushOciArtifactRequest(Builder b) {
    Objects.requireNonNull(b.tag, "tag");
    Objects.requireNonNull(b.artifactType, "artifactType");
    Objects.requireNonNull(b.payload, "payload");
    if (b.tag.isBlank()) {
      throw new IllegalArgumentException("tag must not be blank");
    }
    if (b.artifactType.isBlank()) {
      throw new IllegalArgumentException("artifactType must not be blank");
    }
    this.tag = b.tag;
    this.artifactType = b.artifactType;
    this.mediaType = b.mediaType;
    this.payload = b.payload.clone();
    this.annotations = Map.copyOf(b.annotations);
    this.allowTagOverwrite = b.allowTagOverwrite;
  }

  /**
   * Starts a builder to publish a generic OCI artifact.
   *
   * @param tag target OCI tag
   * @param artifactType OCI 1.1 {@code artifactType} (e.g., {@code application/vnd.spdx+json})
   * @param payload artifact payload bytes
   * @return builder
   */
  public static Builder builder(String tag, String artifactType, byte[] payload) {
    return new Builder(tag, artifactType, payload);
  }

  /**
   * Target OCI tag.
   *
   * @return tag
   */
  public String tag() {
    return tag;
  }

  /**
   * OCI 1.1 artifact type.
   *
   * @return artifact type
   */
  public String artifactType() {
    return artifactType;
  }

  /**
   * Optional layer media type (defaults to {@link #artifactType()}).
   *
   * @return optional media type
   */
  public Optional<String> mediaType() {
    return Optional.ofNullable(mediaType);
  }

  /**
   * Defensive copy of the artifact payload bytes.
   *
   * @return payload bytes
   */
  public byte[] payload() {
    return payload.clone();
  }

  /**
   * Immutable manifest annotations map.
   *
   * @return annotations
   */
  public Map<String, String> annotations() {
    return annotations;
  }

  /**
   * Whether overwriting an existing tag is permitted (defaults to {@code false}).
   *
   * @return allow overwrite flag
   */
  public boolean allowTagOverwrite() {
    return allowTagOverwrite;
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (!(obj instanceof PushOciArtifactRequest other)) {
      return false;
    }
    return allowTagOverwrite == other.allowTagOverwrite
        && tag.equals(other.tag)
        && artifactType.equals(other.artifactType)
        && Objects.equals(mediaType, other.mediaType)
        && Arrays.equals(payload, other.payload)
        && annotations.equals(other.annotations);
  }

  @Override
  public int hashCode() {
    int h = Objects.hash(tag, artifactType, mediaType, annotations, allowTagOverwrite);
    return 31 * h + Arrays.hashCode(payload);
  }

  /** Fluent builder for {@link PushOciArtifactRequest}. */
  public static final class Builder {
    private final String tag;
    private final String artifactType;
    private String mediaType;
    private final byte[] payload;
    private final Map<String, String> annotations = new LinkedHashMap<>();
    private boolean allowTagOverwrite;

    private Builder(String tag, String artifactType, byte[] payload) {
      this.tag = Objects.requireNonNull(tag, "tag");
      this.artifactType = Objects.requireNonNull(artifactType, "artifactType");
      this.payload = Objects.requireNonNull(payload, "payload").clone();
    }

    /**
     * Overrides the payload layer media type.
     *
     * @param mediaType layer media type
     * @return this builder
     */
    public Builder mediaType(String mediaType) {
      this.mediaType = mediaType;
      return this;
    }

    /**
     * Adds one OCI manifest annotation.
     *
     * @param key annotation key
     * @param value annotation value
     * @return this builder
     */
    public Builder addAnnotation(String key, String value) {
      this.annotations.put(
          Objects.requireNonNull(key, "key"), Objects.requireNonNull(value, "value"));
      return this;
    }

    /**
     * Allows overwriting an existing tag when {@code true}.
     *
     * @param allow overwrite flag
     * @return this builder
     */
    public Builder allowTagOverwrite(boolean allow) {
      this.allowTagOverwrite = allow;
      return this;
    }

    /**
     * Builds the immutable push request.
     *
     * @return push OCI artifact request
     */
    public PushOciArtifactRequest build() {
      return new PushOciArtifactRequest(this);
    }
  }
}
