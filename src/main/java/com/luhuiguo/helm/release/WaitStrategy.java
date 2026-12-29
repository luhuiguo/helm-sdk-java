// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

/** Helm v4 resource readiness wait strategy. */
public enum WaitStrategy {
  /** Do not wait for workloads; only wait for hooks (Helm default). */
  HOOK_ONLY,
  /** Helm legacy polling readiness waiter. */
  LEGACY,
  /** Helm v4 kstatus watcher readiness waiter. */
  WATCHER
}
