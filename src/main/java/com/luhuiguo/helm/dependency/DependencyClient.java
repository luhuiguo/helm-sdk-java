// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.dependency;

import com.luhuiguo.helm.ChartSource;

/** Offline Helm chart dependency inspection, locked build, and lock update client. */
public interface DependencyClient {

  /**
   * Lists declared chart dependencies and their vendored status.
   *
   * @param source chart source
   * @return dependency list result
   */
  DependencyListResult list(ChartSource source);

  /**
   * Builds a dependency-complete archive from an existing {@code Chart.lock} using only approved
   * local or in-memory artifacts (supports classic and {@code oci://} dependencies).
   *
   * @param request dependency request
   * @return verified assembled archive and lock evidence
   */
  DependencyResult buildLocked(DependencyRequest request);

  /**
   * Updates {@code Chart.lock} and assembles dependencies from approved local or in-memory
   * artifacts without network access or modifying caller files.
   *
   * @param request dependency request
   * @return verified assembled archive and updated lock evidence
   */
  DependencyResult update(DependencyRequest request);
}
