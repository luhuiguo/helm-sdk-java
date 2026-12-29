// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

/** Helm upgrade values merge policy. */
public enum UpgradeValuesPolicy {
  /** Standard Helm upgrade merge semantics. */
  DEFAULT,
  /** Reset values to the chart defaults before applying supplied overrides. */
  RESET,
  /** Reuse the previous release's values and merge supplied overrides on top. */
  REUSE,
  /** Reset values to chart defaults, then merge previous release overrides and new overrides. */
  RESET_THEN_REUSE
}
