// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.chart;

import com.luhuiguo.helm.ChartSource;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * Request to scaffold a new Helm v2 chart (equivalent to {@code helm create} or {@code helm create
 * --starter}) inside private native scratch and return both the packaged {@code .tgz} archive and
 * individual text files.
 */
public final class CreateChartRequest {
  private final String name;
  private final String version;
  private final String appVersion;
  private final String description;
  private final ChartSource starter;
  private final Long sourceDateEpochSeconds;

  private CreateChartRequest(Builder b) {
    Objects.requireNonNull(b.name, "name");
    if (b.name.isBlank()) {
      throw new IllegalArgumentException("name must not be blank");
    }
    this.name = b.name;
    this.version = b.version;
    this.appVersion = b.appVersion;
    this.description = b.description;
    this.starter = b.starter;
    this.sourceDateEpochSeconds = b.sourceDateEpochSeconds;
  }

  /**
   * Creates a default chart scaffold request for {@code name}.
   *
   * @param name chart name
   * @return create request
   */
  public static CreateChartRequest of(String name) {
    return builder(name).build();
  }

  /**
   * Starts a builder for scaffolding a new Helm chart.
   *
   * @param name chart name
   * @return builder
   */
  public static Builder builder(String name) {
    return new Builder(name);
  }

  /**
   * Chart name.
   *
   * @return chart name
   */
  public String name() {
    return name;
  }

  /**
   * Optional chart version override.
   *
   * @return optional version
   */
  public Optional<String> version() {
    return Optional.ofNullable(version);
  }

  /**
   * Optional {@code appVersion} override.
   *
   * @return optional appVersion
   */
  public Optional<String> appVersion() {
    return Optional.ofNullable(appVersion);
  }

  /**
   * Optional chart description override.
   *
   * @return optional description
   */
  public Optional<String> description() {
    return Optional.ofNullable(description);
  }

  /**
   * Optional starter chart template source ({@code CreateFrom}).
   *
   * @return optional starter chart
   */
  public Optional<ChartSource> starter() {
    return Optional.ofNullable(starter);
  }

  /**
   * Optional deterministic UTC epoch seconds for reproducible archive output.
   *
   * @return optional epoch seconds
   */
  public OptionalLong sourceDateEpochSeconds() {
    return sourceDateEpochSeconds == null
        ? OptionalLong.empty()
        : OptionalLong.of(sourceDateEpochSeconds);
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (!(obj instanceof CreateChartRequest other)) {
      return false;
    }
    return name.equals(other.name)
        && Objects.equals(version, other.version)
        && Objects.equals(appVersion, other.appVersion)
        && Objects.equals(description, other.description)
        && Objects.equals(starter, other.starter)
        && Objects.equals(sourceDateEpochSeconds, other.sourceDateEpochSeconds);
  }

  @Override
  public int hashCode() {
    return Objects.hash(name, version, appVersion, description, starter, sourceDateEpochSeconds);
  }

  /** Fluent builder for {@link CreateChartRequest}. */
  public static final class Builder {
    private final String name;
    private String version;
    private String appVersion;
    private String description;
    private ChartSource starter;
    private Long sourceDateEpochSeconds;

    private Builder(String name) {
      this.name = Objects.requireNonNull(name, "name");
    }

    /**
     * Overrides the generated chart version.
     *
     * @param version SemVer version string
     * @return this builder
     */
    public Builder version(String version) {
      this.version = version;
      return this;
    }

    /**
     * Overrides the generated {@code appVersion}.
     *
     * @param appVersion application version string
     * @return this builder
     */
    public Builder appVersion(String appVersion) {
      this.appVersion = appVersion;
      return this;
    }

    /**
     * Overrides the generated chart description.
     *
     * @param description description text
     * @return this builder
     */
    public Builder description(String description) {
      this.description = description;
      return this;
    }

    /**
     * Uses a custom starter chart template ({@code chart/v2/util.CreateFrom}).
     *
     * @param starter starter chart source
     * @return this builder
     */
    public Builder starter(ChartSource starter) {
      this.starter = starter;
      return this;
    }

    /**
     * Sets deterministic UTC epoch seconds for reproducible {@code .tgz} packaging.
     *
     * @param epochSeconds UTC epoch seconds
     * @return this builder
     */
    public Builder sourceDateEpochSeconds(long epochSeconds) {
      this.sourceDateEpochSeconds = epochSeconds;
      return this;
    }

    /**
     * Builds the immutable {@link CreateChartRequest}.
     *
     * @return create chart request
     */
    public CreateChartRequest build() {
      return new CreateChartRequest(this);
    }
  }
}
