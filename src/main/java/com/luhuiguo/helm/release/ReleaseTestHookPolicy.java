// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

/** Optional guardrail policy controlling Helm test hooks during lifecycle operations. */
public enum ReleaseTestHookPolicy {
  /** Allow normal Helm hook handling. */
  ALLOW,
  /** Reject charts containing hooks. */
  REJECT,
  /** Store test hooks in release metadata without executing hooks during install/upgrade. */
  STORE_ONLY_TEST_HOOKS
}
