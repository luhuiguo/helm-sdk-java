// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.repository;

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
   * Resolves an exact or SemVer-constrained chart version from the repository index.
   *
   * @param request resolve parameters
   * @return resolved entry and index digest
   */
  ResolveRepositoryChartResult resolve(ResolveRepositoryChartRequest request);

  /**
   * Downloads and verifies a chart archive into memory.
   *
   * @param request pull parameters
   * @return verified in-memory chart package
   */
  PullRepositoryChartResult pull(PullRepositoryChartRequest request);

  /**
   * Downloads a chart archive (and its {@code .prov} file when not explicitly supplied) and
   * cryptographically verifies it against the supplied OpenPGP public key/keyring in one step.
   *
   * @param request pull-and-verify parameters
   * @return downloaded chart and cryptographic provenance receipt
   */
  VerifiedRepositoryChartResult pullAndVerify(PullAndVerifyRepositoryChartRequest request);
}
