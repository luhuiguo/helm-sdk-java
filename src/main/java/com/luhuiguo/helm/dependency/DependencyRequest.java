// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.dependency;

import com.luhuiguo.helm.ChartSource;
import com.luhuiguo.helm.oci.OciRegistryConnection;
import com.luhuiguo.helm.repository.RepositoryConnection;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * Request for offline {@code buildLocked} or {@code update} dependency assembly using approved
 * local or in-memory archives (supporting classic HTTP(S) and {@code oci://} dependencies).
 */
public final class DependencyRequest {
  private final ChartSource source;
  private final List<DependencyArtifact> artifacts;
  private final List<DependencyRepositorySource> repositories;
  private final List<DependencyOciSource> ociRegistries;
  private final String expectedLockSha256;
  private final Long sourceDateEpochSeconds;
  private final boolean strictPins;
  private final Duration timeout;

  private DependencyRequest(Builder b) {
    this.source = Objects.requireNonNull(b.source, "source");
    this.artifacts = List.copyOf(b.artifacts);
    this.repositories = List.copyOf(b.repositories);
    this.ociRegistries = List.copyOf(b.ociRegistries);
    this.expectedLockSha256 = b.expectedLockSha256;
    this.sourceDateEpochSeconds = b.sourceDateEpochSeconds;
    this.strictPins = b.strictPins;
    this.timeout = b.timeout;
  }

  /**
   * Starts a builder for assembling dependencies of a parent chart source.
   *
   * @param source parent chart source
   * @return dependency request builder
   */
  public static Builder builder(ChartSource source) {
    return new Builder(source);
  }

  /**
   * Returns the parent chart source.
   *
   * @return chart source
   */
  public ChartSource source() {
    return source;
  }

  /**
   * Returns the supplied approved dependency artifact pool.
   *
   * @return immutable list of dependency artifacts
   */
  public List<DependencyArtifact> artifacts() {
    return artifacts;
  }

  /**
   * Returns explicit classic HTTP(S) chart repositories permitted for controlled online dependency
   * resolution (zero ambient {@code repositories.yaml}).
   *
   * @return immutable list of explicit repository bindings
   */
  public List<DependencyRepositorySource> repositories() {
    return repositories;
  }

  /**
   * Returns explicit OCI registry connections permitted for controlled online {@code oci://}
   * dependency resolution (zero ambient Docker/Helm credentials).
   *
   * @return immutable list of explicit OCI bindings
   */
  public List<DependencyOciSource> ociRegistries() {
    return ociRegistries;
  }

  /**
   * Optional SHA-256 pin of the input {@code Chart.lock}.
   *
   * @return optional lock SHA-256
   */
  public Optional<String> expectedLockSha256() {
    return Optional.ofNullable(expectedLockSha256);
  }

  /**
   * Optional reproducible tar epoch seconds.
   *
   * @return optional epoch seconds
   */
  public OptionalLong sourceDateEpochSeconds() {
    return sourceDateEpochSeconds == null
        ? OptionalLong.empty()
        : OptionalLong.of(sourceDateEpochSeconds);
  }

  /**
   * When {@code true}, rejects any unused candidate artifact in {@link #artifacts()} (shared
   * repository and OCI connection tables in {@link #repositories()} and {@link #ociRegistries()}
   * remain permitted). Defaults to {@code false} (allowing candidate artifact pools).
   *
   * @return strict pins flag
   */
  public boolean strictPins() {
    return strictPins;
  }

  /**
   * Optional timeout for dependency assembly (valid native range: {@code 1ms..300s}; empty uses the
   * native default of 60 seconds).
   *
   * @return optional timeout
   */
  public Optional<Duration> timeout() {
    return Optional.ofNullable(timeout);
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (!(obj instanceof DependencyRequest other)) {
      return false;
    }
    return strictPins == other.strictPins
        && source.equals(other.source)
        && artifacts.equals(other.artifacts)
        && repositories.equals(other.repositories)
        && ociRegistries.equals(other.ociRegistries)
        && Objects.equals(expectedLockSha256, other.expectedLockSha256)
        && Objects.equals(sourceDateEpochSeconds, other.sourceDateEpochSeconds)
        && Objects.equals(timeout, other.timeout);
  }

  @Override
  public int hashCode() {
    return Objects.hash(
        source,
        artifacts,
        repositories,
        ociRegistries,
        expectedLockSha256,
        sourceDateEpochSeconds,
        strictPins,
        timeout);
  }

  /** Fluent builder for {@link DependencyRequest}. */
  public static final class Builder {
    private final ChartSource source;
    private final List<DependencyArtifact> artifacts = new ArrayList<>();
    private final List<DependencyRepositorySource> repositories = new ArrayList<>();
    private final List<DependencyOciSource> ociRegistries = new ArrayList<>();
    private String expectedLockSha256;
    private Long sourceDateEpochSeconds;
    private boolean strictPins;
    private Duration timeout;

    private Builder(ChartSource source) {
      this.source = Objects.requireNonNull(source, "source");
    }

    /**
     * Adds an approved local or in-memory dependency artifact.
     *
     * @param artifact dependency artifact
     * @return this builder
     */
    public Builder addArtifact(DependencyArtifact artifact) {
      this.artifacts.add(Objects.requireNonNull(artifact, "artifact"));
      return this;
    }

    /**
     * Registers an explicit classic HTTP(S) chart repository for controlled online resolution when
     * no offline artifact is supplied for its URL.
     *
     * @param declaredUrl repository URL as written in {@code Chart.yaml}
     * @param connection explicit repository connection
     * @return this builder
     */
    public Builder addRepository(String declaredUrl, RepositoryConnection connection) {
      this.repositories.add(new DependencyRepositorySource(declaredUrl, connection));
      return this;
    }

    /**
     * Registers an explicit classic HTTP(S) chart repository whose {@code baseUrl} matches {@code
     * Chart.yaml}.
     *
     * @param connection explicit repository connection
     * @return this builder
     */
    public Builder addRepository(RepositoryConnection connection) {
      this.repositories.add(DependencyRepositorySource.of(connection));
      return this;
    }

    /**
     * Registers an explicit OCI registry connection for controlled online {@code oci://} dependency
     * resolution.
     *
     * @param declaredUrl {@code oci://...} repository URL as written in {@code Chart.yaml}
     * @param connection explicit OCI registry connection
     * @return this builder
     */
    public Builder addOciRegistry(String declaredUrl, OciRegistryConnection connection) {
      this.ociRegistries.add(new DependencyOciSource(declaredUrl, connection));
      return this;
    }

    /**
     * Pins the input {@code Chart.lock} SHA-256.
     *
     * @param sha256 lower-case 64-char hex digest
     * @return this builder
     */
    public Builder expectedLockSha256(String sha256) {
      this.expectedLockSha256 = sha256;
      return this;
    }

    /**
     * Sets reproducible UTC epoch seconds for the output archive.
     *
     * @param epochSeconds UTC epoch seconds
     * @return this builder
     */
    public Builder sourceDateEpochSeconds(long epochSeconds) {
      this.sourceDateEpochSeconds = epochSeconds;
      return this;
    }

    /**
     * Enables strict 1:1 pin checking (rejects unused candidate artifacts).
     *
     * @param strictPins flag
     * @return this builder
     */
    public Builder strictPins(boolean strictPins) {
      this.strictPins = strictPins;
      return this;
    }

    /**
     * Sets assembly timeout.
     *
     * @param timeout duration
     * @return this builder
     */
    public Builder timeout(Duration timeout) {
      this.timeout = timeout;
      return this;
    }

    /**
     * Builds the immutable request.
     *
     * @return dependency request
     */
    public DependencyRequest build() {
      return new DependencyRequest(this);
    }
  }
}
