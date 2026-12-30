// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.dependency;

import com.luhuiguo.helm.CancelToken;
import com.luhuiguo.helm.ChartSource;
import java.util.Objects;
import java.util.function.UnaryOperator;

/**
 * Offline and controlled-online Helm chart dependency inspection, locked build, and lock update
 * client. Supports vendored local/in-memory artifacts ({@code file://}, classic, and {@code
 * oci://}) as well as explicit per-request classic repository and OCI registry connections with
 * zero ambient repository configuration.
 */
public interface DependencyClient {

  /**
   * Lists declared chart dependencies and their vendored status.
   *
   * @param source chart source
   * @return dependency list result
   */
  DependencyListResult list(ChartSource source);

  /**
   * Lists declared chart dependencies and their vendored status with cooperative cancellation.
   *
   * @param source chart source
   * @param cancelToken optional cooperative cancellation token
   * @return dependency list result
   */
  DependencyListResult list(ChartSource source, CancelToken cancelToken);

  /**
   * Builds a dependency-complete archive from an existing {@code Chart.lock} using approved local
   * artifacts and/or explicit per-request repository/OCI connections.
   *
   * @param request dependency request
   * @return verified assembled archive and lock evidence
   */
  DependencyResult buildLocked(DependencyRequest request);

  /**
   * Builds a dependency-complete archive from an existing {@code Chart.lock} with cooperative
   * cancellation.
   *
   * @param request dependency request
   * @param cancelToken optional cooperative cancellation token
   * @return verified assembled archive and lock evidence
   */
  DependencyResult buildLocked(DependencyRequest request, CancelToken cancelToken);

  /**
   * Builds a dependency-complete archive from an existing {@code Chart.lock} using default options.
   *
   * @param source parent chart source
   * @return verified assembled archive and lock evidence
   */
  default DependencyResult buildLocked(ChartSource source) {
    return buildLocked(DependencyRequest.builder(source).build());
  }

  /**
   * Builds a dependency-complete archive from an existing {@code Chart.lock} with options
   * configured via a lambda builder operator.
   *
   * @param source parent chart source
   * @param configurer dependency request builder operator that must return the supplied builder
   *     instance
   * @return verified assembled archive and lock evidence
   */
  default DependencyResult buildLocked(
      ChartSource source, UnaryOperator<DependencyRequest.Builder> configurer) {
    Objects.requireNonNull(configurer, "configurer");
    DependencyRequest.Builder builder = DependencyRequest.builder(source);
    DependencyRequest.Builder updated =
        Objects.requireNonNull(configurer.apply(builder), "configurer returned null builder");
    if (updated != builder) {
      throw new IllegalArgumentException("configurer must return the supplied builder instance");
    }
    return buildLocked(updated.build());
  }

  /**
   * Updates {@code Chart.lock} and assembles dependencies from approved local artifacts and/or
   * explicit per-request repository/OCI connections without modifying caller files on disk.
   *
   * @param request dependency request
   * @return verified assembled archive and updated lock evidence
   */
  DependencyResult update(DependencyRequest request);

  /**
   * Updates {@code Chart.lock} and assembles dependencies with cooperative cancellation.
   *
   * @param request dependency request
   * @param cancelToken optional cooperative cancellation token
   * @return verified assembled archive and updated lock evidence
   */
  DependencyResult update(DependencyRequest request, CancelToken cancelToken);

  /**
   * Updates {@code Chart.lock} and assembles dependencies using default options without modifying
   * caller files on disk.
   *
   * @param source parent chart source
   * @return verified assembled archive and updated lock evidence
   */
  default DependencyResult update(ChartSource source) {
    return update(DependencyRequest.builder(source).build());
  }

  /**
   * Updates {@code Chart.lock} and assembles dependencies with options configured via a lambda
   * builder operator.
   *
   * @param source parent chart source
   * @param configurer dependency request builder operator that must return the supplied builder
   *     instance
   * @return verified assembled archive and updated lock evidence
   */
  default DependencyResult update(
      ChartSource source, UnaryOperator<DependencyRequest.Builder> configurer) {
    Objects.requireNonNull(configurer, "configurer");
    DependencyRequest.Builder builder = DependencyRequest.builder(source);
    DependencyRequest.Builder updated =
        Objects.requireNonNull(configurer.apply(builder), "configurer returned null builder");
    if (updated != builder) {
      throw new IllegalArgumentException("configurer must return the supplied builder instance");
    }
    return update(updated.build());
  }
}
