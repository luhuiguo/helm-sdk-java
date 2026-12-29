// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.chart;

/**
 * Strategy controlling how Helm v4 passes rendered templates and hooks to a {@link PostRenderer}.
 */
public enum PostRenderStrategy {
  /** Pass hooks and regular manifests together in a single stream (Helm v4 default). */
  COMBINED,
  /** Pass hooks and regular manifests in separate post-render invocations. */
  SEPARATE,
  /** Pass only regular templates to the post-renderer and leave hooks untouched (Helm v3 mode). */
  NO_HOOKS
}
