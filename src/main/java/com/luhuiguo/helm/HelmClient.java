// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm;

import com.luhuiguo.helm.chart.ChartClient;
import com.luhuiguo.helm.cluster.ClusterCapabilitiesResult;
import com.luhuiguo.helm.cluster.ClusterConnection;
import com.luhuiguo.helm.dependency.DependencyClient;
import com.luhuiguo.helm.internal.DefaultHelmClient;
import com.luhuiguo.helm.oci.OciClient;
import com.luhuiguo.helm.oci.OciRegistryConnection;
import com.luhuiguo.helm.provenance.ProvenanceClient;
import com.luhuiguo.helm.release.ReleaseClient;
import com.luhuiguo.helm.repository.GenerateRepositoryIndexRequest;
import com.luhuiguo.helm.repository.GenerateRepositoryIndexResult;
import com.luhuiguo.helm.repository.RepositoryClient;
import com.luhuiguo.helm.repository.RepositoryConnection;
import java.nio.file.Path;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.function.UnaryOperator;

/**
 * Thread-safe root entry point for the official Helm Go SDK via Java 22+ FFM.
 *
 * <p>Operations are organized into focused domain clients ({@link #charts()}, {@link
 * #releases(ClusterConnection)}, {@link #repositories(RepositoryConnection)}, {@link
 * #oci(OciRegistryConnection)}, {@link #dependencies()}, {@link #provenance()}). The underlying Go
 * shared runtime remains loaded for the lifetime of the JVM.
 *
 * <p><b>Virtual threads note:</b> Blocking FFM downcalls pin Java virtual-thread carriers while
 * executing native network I/O. When calling from virtual threads, configure a platform-thread
 * executor via {@link HelmLoadOptions.Builder#nativeCallExecutor(Executor)}.
 */
public interface HelmClient {

  /**
   * Loads the matching platform native companion library with default options. Supports ordinary
   * companion JARs, Spring Boot nested JARs, and verified shaded JARs, caching verified Windows
   * binaries by SHA-256 to avoid temporary DLL leaks.
   *
   * @return shared thread-safe Helm client
   * @throws HelmException if platform detection, verification, or native loading fails
   */
  static HelmClient load() {
    return DefaultHelmClient.loadBundled(HelmLoadOptions.defaults());
  }

  /**
   * Loads the matching platform native companion library with explicit options (such as a custom
   * extraction directory for {@code noexec} {@code /tmp} containers or a platform-thread executor
   * for virtual-thread callers).
   *
   * @param options native loading and execution options
   * @return thread-safe Helm client
   * @throws HelmException if verification or native loading fails
   */
  static HelmClient load(HelmLoadOptions options) {
    return DefaultHelmClient.loadBundled(Objects.requireNonNull(options, "options"));
  }

  /**
   * Loads the matching platform native companion library with options configured via a lambda
   * builder operator.
   *
   * @param configurer options builder operator that must return the supplied builder instance
   * @return thread-safe Helm client
   * @throws HelmException if verification or native loading fails
   */
  static HelmClient load(UnaryOperator<HelmLoadOptions.Builder> configurer) {
    Objects.requireNonNull(configurer, "configurer");
    HelmLoadOptions.Builder builder = HelmLoadOptions.builder();
    HelmLoadOptions.Builder updated =
        Objects.requireNonNull(configurer.apply(builder), "configurer returned null builder");
    if (updated != builder) {
      throw new IllegalArgumentException("configurer must return the supplied builder instance");
    }
    return load(updated.build());
  }

  /**
   * Loads an explicit, trusted, ABI-compatible native shared library by absolute host path.
   *
   * @param nativeLibrary absolute path on the default host filesystem
   * @return thread-safe Helm client backed by the specified native library
   * @throws IllegalArgumentException if the path is relative or on a non-default filesystem
   * @throws HelmException if loading or ABI negotiation fails
   */
  static HelmClient load(Path nativeLibrary) {
    return DefaultHelmClient.loadExplicit(
        Objects.requireNonNull(nativeLibrary, "nativeLibrary"), null);
  }

  /**
   * Loads an explicit, trusted, ABI-compatible native shared library with an optional
   * platform-thread executor for virtual-thread safety.
   *
   * @param nativeLibrary absolute path on the default host filesystem
   * @param nativeCallExecutor optional platform-thread executor (may be {@code null})
   * @return thread-safe Helm client
   */
  static HelmClient load(Path nativeLibrary, Executor nativeCallExecutor) {
    return DefaultHelmClient.loadExplicit(
        Objects.requireNonNull(nativeLibrary, "nativeLibrary"), nativeCallExecutor);
  }

  /**
   * Returns the official Helm Go SDK version linked into the native library.
   *
   * @return linked Helm version
   */
  HelmVersion version();

  /**
   * Returns the structured capabilities reported by the linked native bridge.
   *
   * @return cached bridge capability declaration
   */
  HelmCapabilities capabilities();

  /**
   * Returns the Helm chart client ({@code show}, {@code template}, {@code packageChart}, {@code
   * lint}, {@code coalesceValues}, {@code validateValues}, {@code createChart}).
   *
   * @return chart domain client
   */
  ChartClient charts();

  /**
   * Probes Kubernetes server version compatibility and discovered API resources for an explicit
   * cluster connection.
   *
   * @param connection explicit cluster connection
   * @return server version classification and discovered API group/version/kinds
   */
  ClusterCapabilitiesResult clusterCapabilities(ClusterConnection connection);

  /**
   * Probes Kubernetes server version compatibility and discovered API resources for an explicit
   * cluster connection with cooperative cancellation.
   *
   * @param connection explicit cluster connection
   * @param cancelToken optional cooperative cancellation token
   * @return server version classification and discovered API group/version/kinds
   */
  ClusterCapabilitiesResult clusterCapabilities(
      ClusterConnection connection, CancelToken cancelToken);

  /**
   * Returns a release client bound to the supplied explicit cluster connection.
   *
   * @param connection explicit cluster connection
   * @return cluster-bound release client
   */
  ReleaseClient releases(ClusterConnection connection);

  /**
   * Returns a classic HTTP(S) chart repository client bound to the supplied connection.
   *
   * @param connection explicit repository connection
   * @return repository-bound client
   */
  RepositoryClient repositories(RepositoryConnection connection);

  /**
   * Generates or incrementally merges a classic Helm chart repository {@code index.yaml} offline
   * from packaged chart archives using official {@code pkg/repo/v1}.
   *
   * @param request index generation/merge request
   * @return canonical sorted {@code index.yaml} text, SHA-256, and entry counts
   */
  GenerateRepositoryIndexResult generateRepositoryIndex(GenerateRepositoryIndexRequest request);

  /**
   * Generates or incrementally merges a classic Helm chart repository {@code index.yaml} offline
   * using a lambda builder operator.
   *
   * @param configurer index request builder operator that must return the supplied builder instance
   * @return canonical sorted {@code index.yaml} text, SHA-256, and entry counts
   */
  default GenerateRepositoryIndexResult generateRepositoryIndex(
      UnaryOperator<GenerateRepositoryIndexRequest.Builder> configurer) {
    Objects.requireNonNull(configurer, "configurer");
    GenerateRepositoryIndexRequest.Builder builder = GenerateRepositoryIndexRequest.builder();
    GenerateRepositoryIndexRequest.Builder updated =
        Objects.requireNonNull(configurer.apply(builder), "configurer returned null builder");
    if (updated != builder) {
      throw new IllegalArgumentException("configurer must return the supplied builder instance");
    }
    return generateRepositoryIndex(updated.build());
  }

  /**
   * Returns an OCI registry client bound to the supplied registry repository connection.
   *
   * @param connection explicit OCI registry connection
   * @return OCI-bound client
   */
  OciClient oci(OciRegistryConnection connection);

  /**
   * Returns the Helm chart dependency client ({@code list}, {@code buildLocked}, {@code update},
   * supporting offline vendoring and explicit controlled-online classic/OCI dependency resolution).
   *
   * @return dependency domain client
   */
  DependencyClient dependencies();

  /**
   * Returns the OpenPGP chart provenance signing and verification client (supporting primary keys
   * and offline-primary signing subkeys).
   *
   * @return provenance domain client
   */
  ProvenanceClient provenance();
}
