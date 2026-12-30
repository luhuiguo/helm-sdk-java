// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.oci;

import java.util.Objects;
import java.util.Optional;

/**
 * Publication receipt for pushing a generic OCI artifact.
 *
 * @param outcome publication outcome (e.g., {@code PUBLISHED})
 * @param tag published tag (empty string when pushed taglessly as an OCI 1.1 referrer)
 * @param manifestDigest pushed OCI manifest digest
 * @param artifactType OCI 1.1 artifact type
 * @param mediaType payload layer media type
 * @param payloadSha256 lower-case hex SHA-256 of payload
 * @param size payload byte length
 * @param subjectDigest optional OCI 1.1 subject manifest digest this artifact refers to
 */
public record PushOciArtifactResult(
    String outcome,
    String tag,
    String manifestDigest,
    String artifactType,
    String mediaType,
    String payloadSha256,
    long size,
    Optional<String> subjectDigest) {

  /**
   * Source-compatible constructor matching {@code 0.1.0} with no subject digest.
   *
   * @param outcome publication outcome
   * @param tag published tag
   * @param manifestDigest pushed manifest digest
   * @param artifactType artifact type
   * @param mediaType payload media type
   * @param payloadSha256 payload SHA-256 hex
   * @param size payload byte length
   */
  public PushOciArtifactResult(
      String outcome,
      String tag,
      String manifestDigest,
      String artifactType,
      String mediaType,
      String payloadSha256,
      long size) {
    this(
        outcome,
        tag,
        manifestDigest,
        artifactType,
        mediaType,
        payloadSha256,
        size,
        Optional.empty());
  }

  /** Validates required fields. */
  public PushOciArtifactResult {
    Objects.requireNonNull(outcome, "outcome");
    Objects.requireNonNull(tag, "tag");
    Objects.requireNonNull(manifestDigest, "manifestDigest");
    Objects.requireNonNull(artifactType, "artifactType");
    Objects.requireNonNull(mediaType, "mediaType");
    Objects.requireNonNull(payloadSha256, "payloadSha256");
    subjectDigest = subjectDigest == null ? Optional.empty() : subjectDigest;
  }
}
