// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.repository;

import com.luhuiguo.helm.ChartSource;
import com.luhuiguo.helm.PackageResult;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;

/**
 * Verified chart archive (and optional {@code .prov} file) downloaded from a classic repository.
 */
public final class PullRepositoryChartResult {
  private final String indexSha256;
  private final String chartName;
  private final String version;
  private final PackageResult chartArchive;
  private final byte[] provenance;
  private final String provenanceSha256;

  /**
   * Constructs a pull result with defensive copying of optional provenance bytes.
   *
   * @param indexSha256 SHA-256 of the fetched {@code index.yaml}
   * @param chartName verified chart name
   * @param version verified chart version
   * @param chartArchive immutable SHA-256 verified archive package
   * @param provenance optional fetched {@code .prov} bytes (may be {@code null})
   * @param provenanceSha256 optional SHA-256 of {@code provenance} (may be {@code null})
   */
  public PullRepositoryChartResult(
      String indexSha256,
      String chartName,
      String version,
      PackageResult chartArchive,
      byte[] provenance,
      String provenanceSha256) {
    this.indexSha256 = Objects.requireNonNull(indexSha256, "indexSha256");
    this.chartName = Objects.requireNonNull(chartName, "chartName");
    this.version = Objects.requireNonNull(version, "version");
    this.chartArchive = Objects.requireNonNull(chartArchive, "chartArchive");
    this.provenance = provenance == null ? null : provenance.clone();
    this.provenanceSha256 = provenanceSha256;
  }

  /**
   * Returns the fetched {@code index.yaml} SHA-256.
   *
   * @return index SHA-256
   */
  public String indexSha256() {
    return indexSha256;
  }

  /**
   * Returns the verified chart name.
   *
   * @return chart name
   */
  public String chartName() {
    return chartName;
  }

  /**
   * Returns the verified chart version.
   *
   * @return chart version
   */
  public String version() {
    return version;
  }

  /**
   * Returns the verified archive package.
   *
   * @return package result
   */
  public PackageResult chartArchive() {
    return chartArchive;
  }

  /**
   * Returns a defensive copy of the compressed {@code .tgz} bytes.
   *
   * @return archive bytes
   */
  public byte[] archive() {
    return chartArchive.archive();
  }

  /**
   * Returns a defensive copy of the fetched {@code .prov} bytes when {@code fetchProvenance(true)}
   * was requested.
   *
   * @return optional provenance bytes
   */
  public Optional<byte[]> provenance() {
    return provenance == null ? Optional.empty() : Optional.of(provenance.clone());
  }

  /**
   * Returns the SHA-256 of the fetched {@code .prov} bytes when present.
   *
   * @return optional provenance SHA-256
   */
  public Optional<String> provenanceSha256() {
    return Optional.ofNullable(provenanceSha256);
  }

  /**
   * Converts directly to an in-memory digest-pinned {@link ChartSource} with zero disk I/O.
   *
   * @return in-memory chart source
   */
  public ChartSource toChartSource() {
    return chartArchive.toChartSource();
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (!(obj instanceof PullRepositoryChartResult other)) {
      return false;
    }
    return indexSha256.equals(other.indexSha256)
        && chartName.equals(other.chartName)
        && version.equals(other.version)
        && chartArchive.equals(other.chartArchive)
        && Arrays.equals(provenance, other.provenance)
        && Objects.equals(provenanceSha256, other.provenanceSha256);
  }

  @Override
  public int hashCode() {
    int h = Objects.hash(indexSha256, chartName, version, chartArchive, provenanceSha256);
    return 31 * h + Arrays.hashCode(provenance);
  }
}
