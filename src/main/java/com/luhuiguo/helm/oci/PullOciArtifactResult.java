// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.oci;

import java.util.Arrays;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Verified generic OCI artifact downloaded from a registry repository. */
public final class PullOciArtifactResult {
  private final String reference;
  private final String manifestDigest;
  private final String artifactType;
  private final String mediaType;
  private final byte[] payload;
  private final String payloadSha256;
  private final long size;
  private final Map<String, String> annotations;

  /**
   * Constructs a pull artifact result with defensive copying.
   *
   * @param reference requested tag or digest
   * @param manifestDigest verified OCI manifest digest
   * @param artifactType optional OCI artifactType
   * @param mediaType payload layer media type
   * @param payload raw payload bytes
   * @param payloadSha256 lower-case hex SHA-256 of payload
   * @param size payload byte length
   * @param annotations manifest annotations
   */
  public PullOciArtifactResult(
      String reference,
      String manifestDigest,
      String artifactType,
      String mediaType,
      byte[] payload,
      String payloadSha256,
      long size,
      Map<String, String> annotations) {
    this.reference = Objects.requireNonNull(reference, "reference");
    this.manifestDigest = Objects.requireNonNull(manifestDigest, "manifestDigest");
    this.artifactType = artifactType;
    this.mediaType = Objects.requireNonNull(mediaType, "mediaType");
    this.payload = Objects.requireNonNull(payload, "payload").clone();
    this.payloadSha256 = Objects.requireNonNull(payloadSha256, "payloadSha256");
    this.size = size;
    this.annotations = Map.copyOf(Objects.requireNonNull(annotations, "annotations"));
  }

  /**
   * Requested tag or digest.
   *
   * @return reference
   */
  public String reference() {
    return reference;
  }

  /**
   * Verified OCI manifest digest.
   *
   * @return manifest digest
   */
  public String manifestDigest() {
    return manifestDigest;
  }

  /**
   * Optional OCI artifact type.
   *
   * @return optional artifact type
   */
  public Optional<String> artifactType() {
    return Optional.ofNullable(artifactType);
  }

  /**
   * Payload layer media type.
   *
   * @return media type
   */
  public String mediaType() {
    return mediaType;
  }

  /**
   * Defensive copy of the payload bytes.
   *
   * @return payload bytes
   */
  public byte[] payload() {
    return payload.clone();
  }

  /**
   * Verified lower-case hex SHA-256 of the payload.
   *
   * @return payload SHA-256
   */
  public String payloadSha256() {
    return payloadSha256;
  }

  /**
   * Payload byte length.
   *
   * @return byte length
   */
  public long size() {
    return size;
  }

  /**
   * Immutable manifest annotations map.
   *
   * @return annotations
   */
  public Map<String, String> annotations() {
    return annotations;
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (!(obj instanceof PullOciArtifactResult other)) {
      return false;
    }
    return size == other.size
        && reference.equals(other.reference)
        && manifestDigest.equals(other.manifestDigest)
        && Objects.equals(artifactType, other.artifactType)
        && mediaType.equals(other.mediaType)
        && Arrays.equals(payload, other.payload)
        && payloadSha256.equals(other.payloadSha256)
        && annotations.equals(other.annotations);
  }

  @Override
  public int hashCode() {
    int h =
        Objects.hash(
            reference, manifestDigest, artifactType, mediaType, payloadSha256, size, annotations);
    return 31 * h + Arrays.hashCode(payload);
  }

  @Override
  public String toString() {
    return "PullOciArtifactResult[reference="
        + reference
        + ", manifestDigest="
        + manifestDigest
        + ", size="
        + size
        + "]";
  }
}
