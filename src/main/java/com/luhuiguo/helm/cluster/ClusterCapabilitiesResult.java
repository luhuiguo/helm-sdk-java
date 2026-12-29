// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.cluster;

import java.util.List;
import java.util.Objects;

/**
 * Kubernetes server version and discovered API group/version/kinds for a cluster connection.
 *
 * @param cluster server version and compatibility classification
 * @param apiVersions discovered Kubernetes API versions and {@code groupVersion/Kind} entries
 */
public record ClusterCapabilitiesResult(ClusterVersionInfo cluster, List<String> apiVersions) {
  /** Validates fields and snapshots API versions defensively. */
  public ClusterCapabilitiesResult {
    Objects.requireNonNull(cluster, "cluster");
    apiVersions = List.copyOf(Objects.requireNonNull(apiVersions, "apiVersions"));
  }
}
