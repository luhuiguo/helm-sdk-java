// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.oci;

import com.luhuiguo.helm.ChartSource;
import com.luhuiguo.helm.PackageResult;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;

/** Verified chart archive and optional attached provenance bytes pulled from an OCI registry. */
public final class PullOciChartResult {
  private final OciChartDescriptor descriptor;
  private final PackageResult chartArchive;
  private final byte[] provenance;
  private final String provenanceSha256;

  /**
   * Constructs a pull result, validating archive size without cloning the underlying byte array.
   *
   * @param descriptor verified OCI chart descriptor
   * @param chartArchive verified chart archive package
   * @param provenance optional attached {@code .prov} bytes (defensively copied)
   * @param provenanceSha256 optional lower-case SHA-256 of {@code provenance}
   */
  public PullOciChartResult(
      OciChartDescriptor descriptor,
      PackageResult chartArchive,
      byte[] provenance,
      String provenanceSha256) {
    this.descriptor = Objects.requireNonNull(descriptor, "descriptor");
    this.chartArchive = Objects.requireNonNull(chartArchive, "chartArchive");
    if (!descriptor.archiveSha256().equals(chartArchive.sha256())
        || descriptor.archiveSize() != chartArchive.archiveLength()) {
      throw new IllegalArgumentException(
          "Pulled archive digest or byte length does not match OCI descriptor");
    }
    this.provenance = provenance == null ? null : provenance.clone();
    this.provenanceSha256 = provenanceSha256;
  }

  /**
   * Returns the verified OCI descriptor.
   *
   * @return descriptor
   */
  public OciChartDescriptor descriptor() {
    return descriptor;
  }

  /**
   * Returns the verified chart archive package.
   *
   * @return chart package
   */
  public PackageResult chartArchive() {
    return chartArchive;
  }

  /**
   * Returns a defensive copy of compressed chart bytes.
   *
   * @return archive bytes
   */
  public byte[] archive() {
    return chartArchive.archive();
  }

  /**
   * Converts directly to an in-memory digest-pinned {@link ChartSource} with zero disk I/O.
   *
   * @return in-memory chart source
   */
  public ChartSource toChartSource() {
    return chartArchive.toChartSource();
  }

  /**
   * Returns a defensive copy of attached Helm {@code .prov} bytes when present in the OCI artifact.
   *
   * @return optional provenance bytes
   */
  public Optional<byte[]> provenance() {
    return provenance == null ? Optional.empty() : Optional.of(provenance.clone());
  }

  /**
   * Returns the SHA-256 of attached provenance bytes when present.
   *
   * @return optional provenance SHA-256
   */
  public Optional<String> provenanceSha256() {
    return Optional.ofNullable(provenanceSha256);
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (!(obj instanceof PullOciChartResult other)) {
      return false;
    }
    return descriptor.equals(other.descriptor)
        && chartArchive.equals(other.chartArchive)
        && Objects.equals(provenanceSha256, other.provenanceSha256)
        && Arrays.equals(provenance, other.provenance);
  }

  @Override
  public int hashCode() {
    int h = Objects.hash(descriptor, chartArchive, provenanceSha256);
    return 31 * h + Arrays.hashCode(provenance);
  }

  @Override
  public String toString() {
    return "PullOciChartResult[descriptor="
        + descriptor
        + ", chartArchive="
        + chartArchive
        + ", hasProvenance="
        + (provenance != null)
        + "]";
  }
}
