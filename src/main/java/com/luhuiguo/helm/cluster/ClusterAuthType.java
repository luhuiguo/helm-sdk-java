// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.cluster;

/** Explicit authentication mechanisms supported by {@link ClusterConnection}. */
public enum ClusterAuthType {
  /** Static or caller-refreshed RFC 6750 bearer token. */
  BEARER_TOKEN,
  /** Mutual TLS client certificate and private key PEM. */
  CLIENT_CERTIFICATE,
  /** HTTP Basic authentication. */
  BASIC_AUTH,
  /**
   * Explicit caller-supplied kubeconfig YAML or file path (never ambient {@code ~/.kube/config}).
   */
  KUBECONFIG
}
