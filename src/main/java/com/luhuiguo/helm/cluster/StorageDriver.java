// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.cluster;

/** Helm release storage backend driver. */
public enum StorageDriver {
  /** Default Kubernetes {@code Secret} release storage driver. */
  SECRET,
  /** Kubernetes {@code ConfigMap} release storage driver. */
  CONFIGMAP,
  /**
   * Helm PostgreSQL SQL release storage driver (requires an explicit {@code sqlConnectionString} on
   * {@link ClusterConnection}).
   */
  SQL
}
