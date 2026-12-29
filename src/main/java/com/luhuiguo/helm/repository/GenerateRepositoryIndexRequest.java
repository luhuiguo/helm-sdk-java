// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.repository;

import com.luhuiguo.helm.PackageResult;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * Request to generate or incrementally merge a classic Helm chart repository {@code index.yaml}
 * offline via official {@code pkg/repo/v1} ({@code helm repo index [--merge]}).
 */
public final class GenerateRepositoryIndexRequest {
  private final List<IndexChartInput> charts;
  private final URI baseUrl;
  private final String existingIndexYaml;
  private final Long generatedAtEpochSeconds;
  private final Map<String, String> annotations;

  private GenerateRepositoryIndexRequest(Builder b) {
    this.charts = List.copyOf(b.charts);
    this.baseUrl = b.baseUrl;
    this.existingIndexYaml = b.existingIndexYaml;
    this.generatedAtEpochSeconds = b.generatedAtEpochSeconds;
    this.annotations = Map.copyOf(b.annotations);
  }

  /**
   * Starts a builder for generating or merging a classic repository {@code index.yaml}.
   *
   * @return builder
   */
  public static Builder builder() {
    return new Builder();
  }

  /**
   * Packaged charts to add to the index.
   *
   * @return immutable list
   */
  public List<IndexChartInput> charts() {
    return charts;
  }

  /**
   * Optional base URL prepended to each chart's download URL.
   *
   * @return optional base URI
   */
  public Optional<URI> baseUrl() {
    return Optional.ofNullable(baseUrl);
  }

  /**
   * Optional existing {@code index.yaml} text to merge with (new entries take precedence while
   * preserving older entries).
   *
   * @return optional existing index YAML
   */
  public Optional<String> existingIndexYaml() {
    return Optional.ofNullable(existingIndexYaml);
  }

  /**
   * Optional deterministic UTC epoch seconds for the index {@code generated} timestamp.
   *
   * @return optional epoch seconds
   */
  public OptionalLong generatedAtEpochSeconds() {
    return generatedAtEpochSeconds == null
        ? OptionalLong.empty()
        : OptionalLong.of(generatedAtEpochSeconds);
  }

  /**
   * Optional top-level annotations map added to the index.
   *
   * @return immutable annotations map
   */
  public Map<String, String> annotations() {
    return annotations;
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (!(obj instanceof GenerateRepositoryIndexRequest other)) {
      return false;
    }
    return charts.equals(other.charts)
        && Objects.equals(baseUrl, other.baseUrl)
        && Objects.equals(existingIndexYaml, other.existingIndexYaml)
        && Objects.equals(generatedAtEpochSeconds, other.generatedAtEpochSeconds)
        && annotations.equals(other.annotations);
  }

  @Override
  public int hashCode() {
    return Objects.hash(charts, baseUrl, existingIndexYaml, generatedAtEpochSeconds, annotations);
  }

  /** Fluent builder for {@link GenerateRepositoryIndexRequest}. */
  public static final class Builder {
    private final List<IndexChartInput> charts = new ArrayList<>();
    private URI baseUrl;
    private String existingIndexYaml;
    private Long generatedAtEpochSeconds;
    private final Map<String, String> annotations = new LinkedHashMap<>();

    private Builder() {}

    /**
     * Adds a packaged chart entry.
     *
     * @param entry chart entry
     * @return this builder
     */
    public Builder addChart(IndexChartInput entry) {
      this.charts.add(Objects.requireNonNull(entry, "entry"));
      return this;
    }

    /**
     * Adds a packaged chart directly from an in-memory {@link PackageResult}.
     *
     * @param pkg packaged chart
     * @return this builder
     */
    public Builder addChart(PackageResult pkg) {
      this.charts.add(IndexChartInput.fromPackage(pkg));
      return this;
    }

    /**
     * Sets the optional public base URL for chart entries.
     *
     * @param baseUrl HTTP(S) base URI
     * @return this builder
     */
    public Builder baseUrl(URI baseUrl) {
      this.baseUrl = baseUrl;
      return this;
    }

    /**
     * Supplies an existing {@code index.yaml} to merge incrementally.
     *
     * @param existingIndexYaml existing YAML content
     * @return this builder
     */
    public Builder existingIndexYaml(String existingIndexYaml) {
      this.existingIndexYaml = existingIndexYaml;
      return this;
    }

    /**
     * Sets a deterministic {@code generated} timestamp for reproducible index output.
     *
     * @param epochSeconds UTC epoch seconds
     * @return this builder
     */
    public Builder generatedAtEpochSeconds(long epochSeconds) {
      this.generatedAtEpochSeconds = epochSeconds;
      return this;
    }

    /**
     * Adds an annotation to the generated index file.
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
     * Builds the immutable {@link GenerateRepositoryIndexRequest}.
     *
     * @return generate index request
     */
    public GenerateRepositoryIndexRequest build() {
      return new GenerateRepositoryIndexRequest(this);
    }
  }
}
