// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

/** Stored content section to retrieve from a release revision. */
public enum ReleaseContentSection {
  /** Rendered Kubernetes YAML manifest. */
  MANIFEST,
  /** Rendered release NOTES.txt text. */
  NOTES,
  /** Stored release lifecycle hooks. */
  HOOKS
}
