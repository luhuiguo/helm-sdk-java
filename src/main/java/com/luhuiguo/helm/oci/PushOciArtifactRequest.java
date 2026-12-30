// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.oci;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Request to push a generic OCI 1.1 artifact (such as an SBOM, signature, or attestation blob) to
 * an OCI registry repository, either tagged or attached as a tagless OCI 1.1 referrer via {@link
 * #subjectDigest()}.
 */
public final class PushOciArtifactRequest {
  private static final int MAX_ANNOTATIONS = 64;
  private static final int MAX_TOTAL_BYTES = 32768;

  private final String tag;
  private final String subjectDigest;
  private final String artifactType;
  private final String mediaType;
  private final byte[] payload;
  private final Map<String, String> annotations;
  private final boolean allowTagOverwrite;

  private PushOciArtifactRequest(Builder b) {
    Objects.requireNonNull(b.artifactType, "artifactType");
    Objects.requireNonNull(b.payload, "payload");
    String normalizedTag = b.tag == null ? "" : b.tag.trim();
    String normalizedSubject =
        b.subjectDigest == null || b.subjectDigest.isBlank() ? null : b.subjectDigest.trim();
    if (normalizedTag.isEmpty() && normalizedSubject == null) {
      throw new IllegalArgumentException("Either tag or subjectDigest must be specified");
    }
    if (normalizedSubject != null && !normalizedSubject.contains(":")) {
      throw new IllegalArgumentException(
          "subjectDigest must be a valid OCI digest (e.g., sha256:...)");
    }
    if (b.artifactType.isBlank()) {
      throw new IllegalArgumentException("artifactType must not be blank");
    }
    this.tag = normalizedTag;
    this.subjectDigest = normalizedSubject;
    this.artifactType = b.artifactType;
    this.mediaType = b.mediaType;
    this.payload = b.payload.clone();
    this.annotations = Map.copyOf(validateAnnotations(b.annotations));
    this.allowTagOverwrite = b.allowTagOverwrite;
  }

  private static Map<String, String> validateAnnotations(Map<String, String> input) {
    if (input.isEmpty()) {
      return Map.of();
    }
    if (input.size() > MAX_ANNOTATIONS) {
      throw new IllegalArgumentException("annotations must not exceed " + MAX_ANNOTATIONS);
    }
    int total = 0;
    Map<String, String> copy = new LinkedHashMap<>();
    for (Map.Entry<String, String> entry : input.entrySet()) {
      String key = PushOciChartRequest.validateAnnotationKey(entry.getKey());
      String val = PushOciChartRequest.validateAnnotationValue(entry.getValue());
      total +=
          key.getBytes(StandardCharsets.UTF_8).length + val.getBytes(StandardCharsets.UTF_8).length;
      if (total > MAX_TOTAL_BYTES) {
        throw new IllegalArgumentException("Total annotations size exceeds " + MAX_TOTAL_BYTES);
      }
      copy.put(key, val);
    }
    return Map.copyOf(copy);
  }

  /**
   * Starts a builder to publish a tagged generic OCI artifact.
   *
   * @param tag target OCI tag
   * @param artifactType OCI 1.1 {@code artifactType} (e.g., {@code application/vnd.spdx+json})
   * @param payload artifact payload bytes
   * @return builder
   */
  public static Builder builder(String tag, String artifactType, byte[] payload) {
    Objects.requireNonNull(tag, "tag");
    if (tag.isBlank()) {
      throw new IllegalArgumentException("tag must not be blank");
    }
    return new Builder(tag, null, artifactType, payload);
  }

  /**
   * Starts a builder to publish a tagless OCI 1.1 referrer artifact linked to a subject manifest
   * digest (for example, attaching an SPDX SBOM or attestation directly to a chart manifest
   * digest).
   *
   * @param subjectDigest canonical subject manifest digest (e.g., {@code sha256:...})
   * @param artifactType OCI 1.1 {@code artifactType}
   * @param payload artifact payload bytes
   * @return builder
   */
  public static Builder builderForSubject(
      String subjectDigest, String artifactType, byte[] payload) {
    Objects.requireNonNull(subjectDigest, "subjectDigest");
    if (subjectDigest.isBlank()) {
      throw new IllegalArgumentException("subjectDigest must not be blank");
    }
    return new Builder("", subjectDigest, artifactType, payload);
  }

  /**
   * Target OCI tag, or empty string when pushed taglessly by digest as an OCI 1.1 referrer.
   *
   * @return tag (empty if tagless)
   */
  public String tag() {
    return tag;
  }

  /**
   * Optional OCI 1.1 subject manifest digest this artifact refers to.
   *
   * @return optional subject digest
   */
  public Optional<String> subjectDigest() {
    return Optional.ofNullable(subjectDigest);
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
        && Objects.equals(subjectDigest, other.subjectDigest)
        && artifactType.equals(other.artifactType)
        && Objects.equals(mediaType, other.mediaType)
        && Arrays.equals(payload, other.payload)
        && annotations.equals(other.annotations);
  }

  @Override
  public int hashCode() {
    int h =
        Objects.hash(tag, subjectDigest, artifactType, mediaType, annotations, allowTagOverwrite);
    return 31 * h + Arrays.hashCode(payload);
  }

  /** Fluent builder for {@link PushOciArtifactRequest}. */
  public static final class Builder {
    private String tag;
    private String subjectDigest;
    private final String artifactType;
    private String mediaType;
    private final byte[] payload;
    private final Map<String, String> annotations = new LinkedHashMap<>();
    private boolean allowTagOverwrite;

    private Builder(String tag, String subjectDigest, String artifactType, byte[] payload) {
      this.tag = tag;
      this.subjectDigest = subjectDigest;
      this.artifactType = Objects.requireNonNull(artifactType, "artifactType");
      this.payload = Objects.requireNonNull(payload, "payload").clone();
    }

    /**
     * Sets an optional OCI tag (useful when also attaching via {@link #builderForSubject}).
     *
     * @param tag target OCI tag
     * @return this builder
     */
    public Builder tag(String tag) {
      this.tag = tag;
      return this;
    }

    /**
     * Attaches this artifact as an OCI 1.1 referrer to an existing subject manifest digest.
     *
     * @param subjectDigest canonical subject manifest digest (e.g., {@code sha256:...})
     * @return this builder
     */
    public Builder subjectDigest(String subjectDigest) {
      this.subjectDigest = subjectDigest;
      return this;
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
     * Replaces all OCI manifest annotations with entries from the given map.
     *
     * @param annotations annotation entries
     * @return this builder
     */
    public Builder annotations(Map<String, String> annotations) {
      this.annotations.clear();
      if (annotations != null) {
        this.annotations.putAll(annotations);
      }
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
