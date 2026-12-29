// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.oci;

import com.luhuiguo.helm.ChartSource;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;

/**
 * Request to publish a chart archive (local path or in-memory bytes) and optional detached
 * provenance bytes to an OCI registry. Supports both create-only ({@code allowTagOverwrite=false})
 * and mutable-tag overwrite ({@code allowTagOverwrite=true}).
 */
public final class PushOciChartRequest {
  private final ChartSource chart;
  private final String tag;
  private final boolean allowTagOverwrite;
  private final byte[] provenance;

  private PushOciChartRequest(Builder b) {
    this.chart = Objects.requireNonNull(b.chart, "chart");
    if (chart.kind() == ChartSource.Kind.DIRECTORY) {
      throw new IllegalArgumentException(
          "push requires an archive ChartSource (ARCHIVE_PATH or ARCHIVE_BYTES)");
    }
    this.tag = b.tag;
    this.allowTagOverwrite = b.allowTagOverwrite;
    this.provenance = b.provenance == null ? null : b.provenance.clone();
  }

  /**
   * Starts a builder to push a chart archive.
   *
   * @param chart archive chart source
   * @return push builder
   */
  public static Builder builder(ChartSource chart) {
    return new Builder(chart);
  }

  /**
   * Returns the chart archive source.
   *
   * @return chart source
   */
  public ChartSource chart() {
    return chart;
  }

  /**
   * Optional explicit OCI tag (defaults to the chart's version with {@code +} mapped to {@code _}).
   *
   * @return optional tag
   */
  public Optional<String> tag() {
    return Optional.ofNullable(tag);
  }

  /**
   * Whether overwriting an already-existing tag is permitted (defaults to {@code false}).
   *
   * @return allow overwrite flag
   */
  public boolean allowTagOverwrite() {
    return allowTagOverwrite;
  }

  /**
   * Optional detached Helm {@code .prov} bytes to attach as an OCI provenance layer.
   *
   * @return optional copy of provenance bytes
   */
  public Optional<byte[]> provenance() {
    return provenance == null ? Optional.empty() : Optional.of(provenance.clone());
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (!(obj instanceof PushOciChartRequest other)) {
      return false;
    }
    return allowTagOverwrite == other.allowTagOverwrite
        && chart.equals(other.chart)
        && Objects.equals(tag, other.tag)
        && Arrays.equals(provenance, other.provenance);
  }

  @Override
  public int hashCode() {
    int h = Objects.hash(chart, tag, allowTagOverwrite);
    return 31 * h + Arrays.hashCode(provenance);
  }

  @Override
  public String toString() {
    return "PushOciChartRequest[chart="
        + chart
        + ", tag="
        + (tag == null ? "<from-chart-version>" : tag)
        + ", allowTagOverwrite="
        + allowTagOverwrite
        + ", hasProvenance="
        + (provenance != null)
        + "]";
  }

  /** Fluent builder for {@link PushOciChartRequest}. */
  public static final class Builder {
    private final ChartSource chart;
    private String tag;
    private boolean allowTagOverwrite;
    private byte[] provenance;

    private Builder(ChartSource chart) {
      this.chart = Objects.requireNonNull(chart, "chart");
    }

    /**
     * Sets an explicit target OCI tag.
     *
     * @param tag target tag
     * @return this builder
     */
    public Builder tag(String tag) {
      this.tag = tag;
      return this;
    }

    /**
     * Authorizes overwriting an existing mutable tag. Defaults to {@code false}.
     *
     * @param allow overwrite authorization
     * @return this builder
     */
    public Builder allowTagOverwrite(boolean allow) {
      this.allowTagOverwrite = allow;
      return this;
    }

    /**
     * Attaches detached Helm {@code .prov} bytes as an OCI provenance layer.
     *
     * @param provenanceBytes detached provenance file bytes
     * @return this builder
     */
    public Builder provenance(byte[] provenanceBytes) {
      this.provenance = provenanceBytes == null ? null : provenanceBytes.clone();
      return this;
    }

    /**
     * Builds the immutable push request.
     *
     * @return push request
     */
    public PushOciChartRequest build() {
      return new PushOciChartRequest(this);
    }
  }
}
