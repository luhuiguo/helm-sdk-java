// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.oci;

import com.luhuiguo.helm.ChartSource;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Request to publish a chart archive (local path or in-memory bytes) and optional detached
 * provenance bytes to an OCI registry. Supports create-only ({@code allowTagOverwrite=false}) and
 * mutable-tag overwrite ({@code allowTagOverwrite=true}), OCI manifest annotations (merged on top
 * of standard Helm-derived {@code org.opencontainers.image.*} metadata and {@code
 * Chart.yaml.annotations}), and deterministic {@code creationTime}.
 */
public final class PushOciChartRequest {
  private static final int MAX_ANNOTATIONS = 64;
  private static final int MAX_KEY_BYTES = 256;
  private static final int MAX_VALUE_BYTES = 4096;
  private static final int MAX_TOTAL_BYTES = 32768;
  private static final String OCI_TITLE = "org.opencontainers.image.title";
  private static final String OCI_VERSION = "org.opencontainers.image.version";

  private final ChartSource chart;
  private final String tag;
  private final boolean allowTagOverwrite;
  private final byte[] provenance;
  private final Map<String, String> annotations;
  private final Instant creationTime;

  private PushOciChartRequest(Builder b) {
    this.chart = Objects.requireNonNull(b.chart, "chart");
    if (chart.kind() == ChartSource.Kind.DIRECTORY) {
      throw new IllegalArgumentException(
          "push requires an archive ChartSource (ARCHIVE_PATH or ARCHIVE_BYTES)");
    }
    this.tag = b.tag;
    this.allowTagOverwrite = b.allowTagOverwrite;
    this.provenance = b.provenance == null ? null : b.provenance.clone();
    this.annotations = Map.copyOf(validateChartAnnotations(b.annotations));
    this.creationTime = b.creationTime;
  }

  private static Map<String, String> validateChartAnnotations(Map<String, String> input) {
    if (input.isEmpty()) {
      return Map.of();
    }
    if (input.size() > MAX_ANNOTATIONS) {
      throw new IllegalArgumentException("annotations must not exceed " + MAX_ANNOTATIONS);
    }
    int total = 0;
    Map<String, String> copy = new LinkedHashMap<>();
    for (Map.Entry<String, String> entry : input.entrySet()) {
      String key = validateAnnotationKey(entry.getKey());
      if (OCI_TITLE.equals(key) || OCI_VERSION.equals(key)) {
        throw new IllegalArgumentException(
            "Cannot override chart identity annotation " + key + " derived from Chart.yaml");
      }
      String val = validateAnnotationValue(entry.getValue());
      total +=
          key.getBytes(StandardCharsets.UTF_8).length + val.getBytes(StandardCharsets.UTF_8).length;
      if (total > MAX_TOTAL_BYTES) {
        throw new IllegalArgumentException("Total annotations size exceeds " + MAX_TOTAL_BYTES);
      }
      copy.put(key, val);
    }
    return Map.copyOf(copy);
  }

  static String validateAnnotationKey(String rawKey) {
    Objects.requireNonNull(rawKey, "annotation key");
    String key = rawKey.trim();
    if (key.isEmpty() || key.getBytes(StandardCharsets.UTF_8).length > MAX_KEY_BYTES) {
      throw new IllegalArgumentException("Annotation key must be 1..256 UTF-8 bytes");
    }
    for (int i = 0; i < key.length(); i++) {
      char c = key.charAt(i);
      if (c < 0x20 || c == 0x7F) {
        throw new IllegalArgumentException("Annotation key must not contain control characters");
      }
    }
    return key;
  }

  static String validateAnnotationValue(String val) {
    Objects.requireNonNull(val, "annotation value");
    if (val.getBytes(StandardCharsets.UTF_8).length > MAX_VALUE_BYTES) {
      throw new IllegalArgumentException("Annotation value exceeds 4096 UTF-8 bytes");
    }
    if (val.indexOf('\0') >= 0) {
      throw new IllegalArgumentException("Annotation value must not contain NUL characters");
    }
    return val;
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

  /**
   * Custom OCI manifest annotations merged over standard Helm-derived metadata and {@code
   * Chart.yaml.annotations}.
   *
   * @return immutable annotations map
   */
  public Map<String, String> annotations() {
    return annotations;
  }

  /**
   * Optional deterministic creation timestamp mapped to {@code org.opencontainers.image.created}.
   *
   * @return optional creation instant
   */
  public Optional<Instant> creationTime() {
    return Optional.ofNullable(creationTime);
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
        && Arrays.equals(provenance, other.provenance)
        && annotations.equals(other.annotations)
        && Objects.equals(creationTime, other.creationTime);
  }

  @Override
  public int hashCode() {
    int h = Objects.hash(chart, tag, allowTagOverwrite, annotations, creationTime);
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
        + ", annotations="
        + annotations.size()
        + "]";
  }

  /** Fluent builder for {@link PushOciChartRequest}. */
  public static final class Builder {
    private final ChartSource chart;
    private String tag;
    private boolean allowTagOverwrite;
    private byte[] provenance;
    private final Map<String, String> annotations = new LinkedHashMap<>();
    private Instant creationTime;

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
     * Adds one OCI manifest annotation. Cannot override immutable chart identity annotations
     * ({@code org.opencontainers.image.title} or {@code org.opencontainers.image.version}).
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
     * Replaces all custom OCI manifest annotations with entries from the given map.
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
     * Sets an explicit creation timestamp for {@code org.opencontainers.image.created} to enable
     * reproducible OCI chart manifest digests.
     *
     * @param creationTime creation instant (null for current UTC time)
     * @return this builder
     */
    public Builder creationTime(Instant creationTime) {
      this.creationTime = creationTime;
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
