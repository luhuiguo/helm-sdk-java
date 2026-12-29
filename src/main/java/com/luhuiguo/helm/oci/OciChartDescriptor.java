// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.oci;

import java.util.Objects;
import java.util.Optional;

/**
 * Verified OCI chart manifest and Helm config descriptor.
 *
 * @param reference resolved tag or digest reference
 * @param manifestDigest canonical {@code sha256:...} manifest digest
 * @param configDigest canonical config blob digest
 * @param archiveDigest canonical chart layer digest
 * @param archiveSha256 lower-case 64-char SHA-256 of the chart archive
 * @param archiveSize declared byte length of the chart layer
 * @param chartName chart name from OCI config
 * @param chartVersion chart version from OCI config
 * @param appVersion optional application version
 * @param description optional chart description
 * @param provenanceAvailable whether the manifest declares a Helm provenance layer
 * @param provenanceDigest optional provenance layer digest
 */
public record OciChartDescriptor(
    String reference,
    String manifestDigest,
    String configDigest,
    String archiveDigest,
    String archiveSha256,
    long archiveSize,
    String chartName,
    String chartVersion,
    Optional<String> appVersion,
    Optional<String> description,
    boolean provenanceAvailable,
    Optional<String> provenanceDigest) {

  /** Validates required descriptor fields. */
  public OciChartDescriptor {
    Objects.requireNonNull(reference, "reference");
    Objects.requireNonNull(manifestDigest, "manifestDigest");
    Objects.requireNonNull(configDigest, "configDigest");
    Objects.requireNonNull(archiveDigest, "archiveDigest");
    Objects.requireNonNull(archiveSha256, "archiveSha256");
    Objects.requireNonNull(chartName, "chartName");
    Objects.requireNonNull(chartVersion, "chartVersion");
    Objects.requireNonNull(appVersion, "appVersion");
    Objects.requireNonNull(description, "description");
    Objects.requireNonNull(provenanceDigest, "provenanceDigest");
  }
}
