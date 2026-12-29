// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.oci;

import java.util.Objects;
import java.util.Optional;

/**
 * Publication receipt returned after pushing a Helm chart to an OCI registry.
 *
 * @param outcome publication outcome (e.g., {@code PUBLISHED})
 * @param tag published OCI tag
 * @param manifestDigest canonical {@code sha256:...} manifest digest
 * @param chartSha256 lower-case SHA-256 of the published chart archive
 * @param provenancePushed whether a provenance layer was attached
 * @param provenanceSha256 optional SHA-256 of the attached provenance layer
 */
public record PushOciChartResult(
    String outcome,
    String tag,
    String manifestDigest,
    String chartSha256,
    boolean provenancePushed,
    Optional<String> provenanceSha256) {

  /** Validates required fields. */
  public PushOciChartResult {
    Objects.requireNonNull(outcome, "outcome");
    Objects.requireNonNull(tag, "tag");
    Objects.requireNonNull(manifestDigest, "manifestDigest");
    Objects.requireNonNull(chartSha256, "chartSha256");
    Objects.requireNonNull(provenanceSha256, "provenanceSha256");
  }
}
