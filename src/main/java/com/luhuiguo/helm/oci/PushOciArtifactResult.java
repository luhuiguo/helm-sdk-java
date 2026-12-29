// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.oci;

import java.util.Objects;

/**
 * Publication receipt for pushing a generic OCI artifact.
 *
 * @param outcome publication outcome (e.g., {@code PUBLISHED})
 * @param tag published tag
 * @param manifestDigest pushed OCI manifest digest
 * @param artifactType OCI 1.1 artifact type
 * @param mediaType payload layer media type
 * @param payloadSha256 lower-case hex SHA-256 of payload
 * @param size payload byte length
 */
public record PushOciArtifactResult(
    String outcome,
    String tag,
    String manifestDigest,
    String artifactType,
    String mediaType,
    String payloadSha256,
    long size) {

  /** Validates required fields. */
  public PushOciArtifactResult {
    Objects.requireNonNull(outcome, "outcome");
    Objects.requireNonNull(tag, "tag");
    Objects.requireNonNull(manifestDigest, "manifestDigest");
    Objects.requireNonNull(artifactType, "artifactType");
    Objects.requireNonNull(mediaType, "mediaType");
    Objects.requireNonNull(payloadSha256, "payloadSha256");
  }
}
