// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.chart;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * Request to package an unpacked local chart directory into an in-memory, verified {@code .tgz}
 * archive without writing files into the caller's chart directory.
 */
public final class PackageRequest {
  private static final long MAX_EPOCH = 253402300799L;

  private final Path chartPath;
  private final Long sourceDateEpochSeconds;
  private final String version;
  private final String appVersion;

  private PackageRequest(Builder builder) {
    this.chartPath = Objects.requireNonNull(builder.chartPath, "chartPath");
    if (builder.sourceDateEpochSeconds != null
        && (builder.sourceDateEpochSeconds < 0 || builder.sourceDateEpochSeconds > MAX_EPOCH)) {
      throw new IllegalArgumentException("sourceDateEpochSeconds must be in 0.." + MAX_EPOCH);
    }
    this.sourceDateEpochSeconds = builder.sourceDateEpochSeconds;
    this.version = builder.version;
    this.appVersion = builder.appVersion;
  }

  /**
   * Creates a builder for packaging a local chart directory.
   *
   * @param chartPath absolute host path to the unpacked chart directory
   * @return package request builder
   */
  public static Builder builder(Path chartPath) {
    return new Builder(chartPath);
  }

  /**
   * Convenience factory with default timestamps and metadata.
   *
   * @param chartPath absolute host path to the unpacked chart directory
   * @return package request
   */
  public static PackageRequest of(Path chartPath) {
    return builder(chartPath).build();
  }

  /**
   * Returns the local chart directory path.
   *
   * @return chart directory path
   */
  public Path chartPath() {
    return chartPath;
  }

  /**
   * Optional UTC epoch seconds for reproducible tar timestamps.
   *
   * @return optional epoch seconds
   */
  public OptionalLong sourceDateEpochSeconds() {
    return sourceDateEpochSeconds == null
        ? OptionalLong.empty()
        : OptionalLong.of(sourceDateEpochSeconds);
  }

  /**
   * Optional override for {@code Chart.yaml} {@code version}.
   *
   * @return optional version override
   */
  public Optional<String> version() {
    return Optional.ofNullable(version);
  }

  /**
   * Optional override for {@code Chart.yaml} {@code appVersion}.
   *
   * @return optional appVersion override
   */
  public Optional<String> appVersion() {
    return Optional.ofNullable(appVersion);
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (!(obj instanceof PackageRequest other)) {
      return false;
    }
    return chartPath.equals(other.chartPath)
        && Objects.equals(sourceDateEpochSeconds, other.sourceDateEpochSeconds)
        && Objects.equals(version, other.version)
        && Objects.equals(appVersion, other.appVersion);
  }

  @Override
  public int hashCode() {
    return Objects.hash(chartPath, sourceDateEpochSeconds, version, appVersion);
  }

  @Override
  public String toString() {
    return "PackageRequest[chartPath=<redacted>, deterministic="
        + (sourceDateEpochSeconds != null)
        + "]";
  }

  /** Fluent builder for {@link PackageRequest}. */
  public static final class Builder {
    private final Path chartPath;
    private Long sourceDateEpochSeconds;
    private String version;
    private String appVersion;

    private Builder(Path chartPath) {
      this.chartPath = Objects.requireNonNull(chartPath, "chartPath");
    }

    /**
     * Stamps all archive entries with the given UTC epoch seconds for reproducible output.
     *
     * @param epochSeconds UTC epoch seconds in {@code 0..253402300799}
     * @return this builder
     */
    public Builder sourceDateEpochSeconds(long epochSeconds) {
      this.sourceDateEpochSeconds = epochSeconds;
      return this;
    }

    /**
     * Overrides the packaged chart version.
     *
     * @param version semantic version
     * @return this builder
     */
    public Builder version(String version) {
      this.version = version;
      return this;
    }

    /**
     * Overrides the packaged chart {@code appVersion}.
     *
     * @param appVersion application version string
     * @return this builder
     */
    public Builder appVersion(String appVersion) {
      this.appVersion = appVersion;
      return this;
    }

    /**
     * Builds the immutable {@link PackageRequest}.
     *
     * @return package request
     */
    public PackageRequest build() {
      return new PackageRequest(this);
    }
  }
}
