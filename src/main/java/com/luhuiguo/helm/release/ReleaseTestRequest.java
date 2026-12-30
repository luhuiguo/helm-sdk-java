// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.UnaryOperator;

/** Request to execute stored Helm release test hooks ({@code helm test}). */
public final class ReleaseTestRequest {
  private final ReleaseRef release;
  private final Map<String, List<String>> filters;
  private final boolean captureLogs;
  private final GuardrailPolicy guardrails;

  private ReleaseTestRequest(Builder b) {
    this.release = Objects.requireNonNull(b.release, "release");
    Map<String, List<String>> copy = new LinkedHashMap<>();
    for (Map.Entry<String, List<String>> e : b.filters.entrySet()) {
      copy.put(Objects.requireNonNull(e.getKey(), "filterKey"), List.copyOf(e.getValue()));
    }
    this.filters = Map.copyOf(copy);
    this.captureLogs = b.captureLogs;
    this.guardrails = b.guardrails;
  }

  /**
   * Starts a builder to test a release.
   *
   * @param release target release reference
   * @return test builder
   */
  public static Builder builder(ReleaseRef release) {
    return new Builder(release);
  }

  /**
   * Target release reference.
   *
   * @return release reference
   */
  public ReleaseRef release() {
    return release;
  }

  /**
   * Optional Helm test hook filters (e.g., {@code name -> [hook-a]}).
   *
   * @return immutable filter map
   */
  public Map<String, List<String>> filters() {
    return filters;
  }

  /**
   * Whether to capture test Pod logs (bounded to 1 MiB).
   *
   * @return captureLogs flag
   */
  public boolean captureLogs() {
    return captureLogs;
  }

  /**
   * Optional compliance guardrail policy.
   *
   * @return optional guardrails
   */
  public Optional<GuardrailPolicy> guardrails() {
    return Optional.ofNullable(guardrails);
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (!(obj instanceof ReleaseTestRequest other)) {
      return false;
    }
    return captureLogs == other.captureLogs
        && release.equals(other.release)
        && filters.equals(other.filters)
        && Objects.equals(guardrails, other.guardrails);
  }

  @Override
  public int hashCode() {
    return Objects.hash(release, filters, captureLogs, guardrails);
  }

  /** Fluent builder for {@link ReleaseTestRequest}. */
  public static final class Builder {
    private final ReleaseRef release;
    private final Map<String, List<String>> filters = new LinkedHashMap<>();
    private boolean captureLogs;
    private GuardrailPolicy guardrails;

    private Builder(ReleaseRef release) {
      this.release = Objects.requireNonNull(release, "release");
    }

    /**
     * Adds a Helm test hook filter entry.
     *
     * @param key filter key (e.g., {@code name})
     * @param values filter values
     * @return this builder
     */
    public Builder filter(String key, List<String> values) {
      this.filters.put(
          Objects.requireNonNull(key, "key"),
          List.copyOf(Objects.requireNonNull(values, "values")));
      return this;
    }

    /**
     * Captures test Pod logs into {@link ReleaseTestResult#logs()}.
     *
     * @param captureLogs flag
     * @return this builder
     */
    public Builder captureLogs(boolean captureLogs) {
      this.captureLogs = captureLogs;
      return this;
    }

    /**
     * Replaces or clears ({@code null}) the optional guardrail policy.
     *
     * @param guardrails policy, or {@code null} to clear
     * @return this builder
     */
    public Builder guardrails(GuardrailPolicy guardrails) {
      this.guardrails = guardrails;
      return this;
    }

    /**
     * Incrementally modifies the optional guardrail policy starting from the current {@link
     * GuardrailPolicy} snapshot (or a default builder if none has been configured).
     *
     * @param configurer guardrail policy builder operator that must return the supplied builder
     *     instance
     * @return this builder
     */
    public Builder configureGuardrails(UnaryOperator<GuardrailPolicy.Builder> configurer) {
      Objects.requireNonNull(configurer, "configurer");
      GuardrailPolicy.Builder builder =
          this.guardrails == null ? GuardrailPolicy.builder() : this.guardrails.toBuilder();
      GuardrailPolicy.Builder updated =
          Objects.requireNonNull(configurer.apply(builder), "configurer returned null builder");
      if (updated != builder) {
        throw new IllegalArgumentException(
            "configurer must return the supplied builder instance; use guardrails(...) to replace"
                + " it");
      }
      this.guardrails = updated.build();
      return this;
    }

    /**
     * Builds the immutable test request.
     *
     * @return release test request
     */
    public ReleaseTestRequest build() {
      return new ReleaseTestRequest(this);
    }
  }
}
