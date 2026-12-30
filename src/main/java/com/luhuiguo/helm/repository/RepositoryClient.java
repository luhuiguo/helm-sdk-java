// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.repository;

import com.luhuiguo.helm.CancelToken;
import java.util.Objects;
import java.util.function.UnaryOperator;

/**
 * Classic HTTP(S) Helm chart repository client bound to an explicit {@link RepositoryConnection}.
 */
public interface RepositoryClient {

  /**
   * Searches the freshly fetched repository {@code index.yaml}.
   *
   * @param request search parameters
   * @return paginated search result and index digest
   */
  SearchRepositoryChartsResult search(SearchRepositoryChartsRequest request);

  /**
   * Searches the freshly fetched repository {@code index.yaml} with cooperative cancellation.
   *
   * @param request search parameters
   * @param cancelToken optional cooperative cancellation token
   * @return paginated search result and index digest
   */
  SearchRepositoryChartsResult search(
      SearchRepositoryChartsRequest request, CancelToken cancelToken);

  /**
   * Lists the latest version of all charts in the freshly fetched repository {@code index.yaml}.
   *
   * @return paginated search result and index digest
   */
  default SearchRepositoryChartsResult search() {
    return search(SearchRepositoryChartsRequest.builder().build());
  }

  /**
   * Searches the freshly fetched repository {@code index.yaml} using a substring query and default
   * options.
   *
   * @param query case-insensitive search substring (empty matches all)
   * @return paginated search result and index digest
   */
  default SearchRepositoryChartsResult search(String query) {
    return search(SearchRepositoryChartsRequest.builder().query(query).build());
  }

  /**
   * Searches the freshly fetched repository {@code index.yaml} with options configured via a lambda
   * builder operator.
   *
   * @param configurer search request builder operator that must return the supplied builder
   *     instance
   * @return paginated search result and index digest
   */
  default SearchRepositoryChartsResult search(
      UnaryOperator<SearchRepositoryChartsRequest.Builder> configurer) {
    Objects.requireNonNull(configurer, "configurer");
    SearchRepositoryChartsRequest.Builder builder = SearchRepositoryChartsRequest.builder();
    SearchRepositoryChartsRequest.Builder updated =
        Objects.requireNonNull(configurer.apply(builder), "configurer returned null builder");
    if (updated != builder) {
      throw new IllegalArgumentException("configurer must return the supplied builder instance");
    }
    return search(updated.build());
  }

  /**
   * Resolves an exact or SemVer-constrained chart version from the repository index.
   *
   * @param request resolve parameters
   * @return resolved entry and index digest
   */
  ResolveRepositoryChartResult resolve(ResolveRepositoryChartRequest request);

  /**
   * Resolves an exact or SemVer-constrained chart version with cooperative cancellation.
   *
   * @param request resolve parameters
   * @param cancelToken optional cooperative cancellation token
   * @return resolved entry and index digest
   */
  ResolveRepositoryChartResult resolve(
      ResolveRepositoryChartRequest request, CancelToken cancelToken);

  /**
   * Resolves the latest stable version of a chart from the repository index.
   *
   * @param chartName exact chart name
   * @return resolved entry and index digest
   */
  default ResolveRepositoryChartResult resolve(String chartName) {
    return resolve(ResolveRepositoryChartRequest.builder(chartName).build());
  }

  /**
   * Resolves a chart version from the repository index with options configured via a lambda builder
   * operator.
   *
   * @param chartName exact chart name
   * @param configurer resolve request builder operator that must return the supplied builder
   *     instance
   * @return resolved entry and index digest
   */
  default ResolveRepositoryChartResult resolve(
      String chartName, UnaryOperator<ResolveRepositoryChartRequest.Builder> configurer) {
    Objects.requireNonNull(configurer, "configurer");
    ResolveRepositoryChartRequest.Builder builder =
        ResolveRepositoryChartRequest.builder(chartName);
    ResolveRepositoryChartRequest.Builder updated =
        Objects.requireNonNull(configurer.apply(builder), "configurer returned null builder");
    if (updated != builder) {
      throw new IllegalArgumentException("configurer must return the supplied builder instance");
    }
    return resolve(updated.build());
  }

  /**
   * Downloads and verifies a chart archive into memory.
   *
   * @param request pull parameters
   * @return verified in-memory chart package
   */
  PullRepositoryChartResult pull(PullRepositoryChartRequest request);

  /**
   * Downloads and verifies a chart archive into memory with cooperative cancellation.
   *
   * @param request pull parameters
   * @param cancelToken optional cooperative cancellation token
   * @return verified in-memory chart package
   */
  PullRepositoryChartResult pull(PullRepositoryChartRequest request, CancelToken cancelToken);

  /**
   * Downloads and verifies the latest stable version of a chart archive into memory.
   *
   * @param chartName exact chart name
   * @return verified in-memory chart package
   */
  default PullRepositoryChartResult pull(String chartName) {
    return pull(PullRepositoryChartRequest.builder(chartName).build());
  }

  /**
   * Downloads and verifies a chart archive into memory with options configured via a lambda builder
   * operator.
   *
   * @param chartName exact chart name
   * @param configurer pull request builder operator that must return the supplied builder instance
   * @return verified in-memory chart package
   */
  default PullRepositoryChartResult pull(
      String chartName, UnaryOperator<PullRepositoryChartRequest.Builder> configurer) {
    Objects.requireNonNull(configurer, "configurer");
    PullRepositoryChartRequest.Builder builder = PullRepositoryChartRequest.builder(chartName);
    PullRepositoryChartRequest.Builder updated =
        Objects.requireNonNull(configurer.apply(builder), "configurer returned null builder");
    if (updated != builder) {
      throw new IllegalArgumentException("configurer must return the supplied builder instance");
    }
    return pull(updated.build());
  }

  /**
   * Downloads a chart archive (and its {@code .prov} file when not explicitly supplied) and
   * cryptographically verifies it against the supplied OpenPGP public key/keyring in one step.
   *
   * @param request pull-and-verify parameters
   * @return downloaded chart and cryptographic provenance receipt
   */
  VerifiedRepositoryChartResult pullAndVerify(PullAndVerifyRepositoryChartRequest request);

  /**
   * Downloads and verifies a chart archive with cooperative cancellation.
   *
   * @param request pull-and-verify parameters
   * @param cancelToken optional cooperative cancellation token
   * @return downloaded chart and cryptographic provenance receipt
   */
  VerifiedRepositoryChartResult pullAndVerify(
      PullAndVerifyRepositoryChartRequest request, CancelToken cancelToken);

  /**
   * Downloads and cryptographically verifies a chart archive with verification options configured
   * via a lambda builder operator.
   *
   * @param pullRequest pull request parameters
   * @param configurer pull-and-verify builder operator that must return the supplied builder
   *     instance
   * @return downloaded chart and cryptographic provenance receipt
   */
  default VerifiedRepositoryChartResult pullAndVerify(
      PullRepositoryChartRequest pullRequest,
      UnaryOperator<PullAndVerifyRepositoryChartRequest.Builder> configurer) {
    Objects.requireNonNull(configurer, "configurer");
    PullAndVerifyRepositoryChartRequest.Builder builder =
        PullAndVerifyRepositoryChartRequest.builder(pullRequest);
    PullAndVerifyRepositoryChartRequest.Builder updated =
        Objects.requireNonNull(configurer.apply(builder), "configurer returned null builder");
    if (updated != builder) {
      throw new IllegalArgumentException("configurer must return the supplied builder instance");
    }
    return pullAndVerify(updated.build());
  }
}
