// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.oci;

import java.util.Objects;
import java.util.Optional;

/** Request to resolve or pull an OCI chart artifact. */
public final class OciChartRequest {
  private final OciChartSelector selector;
  private final String expectedManifestSha256;
  private final String expectedArchiveSha256;
  private final boolean includeDevel;

  private OciChartRequest(Builder b) {
    this.selector = Objects.requireNonNull(b.selector, "selector");
    this.expectedManifestSha256 = b.expectedManifestSha256;
    this.expectedArchiveSha256 = b.expectedArchiveSha256;
    this.includeDevel = b.includeDevel;
  }

  /**
   * Starts a builder for resolving or pulling an OCI chart.
   *
   * @param selector tag, version constraint, or digest selector
   * @return request builder
   */
  public static Builder builder(OciChartSelector selector) {
    return new Builder(selector);
  }

  /**
   * Convenience factory with default options.
   *
   * @param selector OCI selector
   * @return request
   */
  public static OciChartRequest of(OciChartSelector selector) {
    return builder(selector).build();
  }

  /**
   * Returns the artifact selector.
   *
   * @return selector
   */
  public OciChartSelector selector() {
    return selector;
  }

  /**
   * Optional expected manifest SHA-256.
   *
   * @return optional manifest SHA-256
   */
  public Optional<String> expectedManifestSha256() {
    return Optional.ofNullable(expectedManifestSha256);
  }

  /**
   * Optional expected chart archive SHA-256.
   *
   * @return optional archive SHA-256
   */
  public Optional<String> expectedArchiveSha256() {
    return Optional.ofNullable(expectedArchiveSha256);
  }

  /**
   * Whether prerelease versions match {@link OciChartSelector.Kind#VERSION_CONSTRAINT}.
   *
   * @return include devel flag
   */
  public boolean includeDevel() {
    return includeDevel;
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (!(obj instanceof OciChartRequest other)) {
      return false;
    }
    return includeDevel == other.includeDevel
        && selector.equals(other.selector)
        && Objects.equals(expectedManifestSha256, other.expectedManifestSha256)
        && Objects.equals(expectedArchiveSha256, other.expectedArchiveSha256);
  }

  @Override
  public int hashCode() {
    return Objects.hash(selector, expectedManifestSha256, expectedArchiveSha256, includeDevel);
  }

  /** Fluent builder for {@link OciChartRequest}. */
  public static final class Builder {
    private final OciChartSelector selector;
    private String expectedManifestSha256;
    private String expectedArchiveSha256;
    private boolean includeDevel;

    private Builder(OciChartSelector selector) {
      this.selector = Objects.requireNonNull(selector, "selector");
    }

    /**
     * Pins expected manifest SHA-256 (64 lower-case hex characters).
     *
     * @param sha256 expected manifest SHA-256
     * @return this builder
     */
    public Builder expectedManifestSha256(String sha256) {
      this.expectedManifestSha256 = sha256;
      return this;
    }

    /**
     * Pins expected chart layer SHA-256 (64 lower-case hex characters).
     *
     * @param sha256 expected archive SHA-256
     * @return this builder
     */
    public Builder expectedArchiveSha256(String sha256) {
      this.expectedArchiveSha256 = sha256;
      return this;
    }

    /**
     * Includes prerelease tags when resolving version constraints.
     *
     * @param includeDevel flag
     * @return this builder
     */
    public Builder includeDevel(boolean includeDevel) {
      this.includeDevel = includeDevel;
      return this;
    }

    /**
     * Builds the immutable request.
     *
     * @return OCI chart request
     */
    public OciChartRequest build() {
      return new OciChartRequest(this);
    }
  }
}
