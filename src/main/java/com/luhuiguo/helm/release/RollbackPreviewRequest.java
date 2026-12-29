// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import java.util.Objects;
import java.util.Optional;

/**
 * Request for read-only rollback diff preview ({@code targetRevision=0} previews rolling back to
 * {@code latest - 1}).
 *
 * @param release target release reference
 * @param targetRevision historical target revision (0 for previous)
 * @param guardrails optional guardrail policy
 */
public record RollbackPreviewRequest(
    ReleaseRef release, int targetRevision, Optional<GuardrailPolicy> guardrails) {
  /** Validates parameters. */
  public RollbackPreviewRequest {
    Objects.requireNonNull(release, "release");
    if (targetRevision < 0) {
      throw new IllegalArgumentException("targetRevision must be >= 0");
    }
    guardrails = guardrails == null ? Optional.empty() : guardrails;
  }

  /**
   * Creates a rollback preview request without guardrails.
   *
   * @param release target release
   * @param targetRevision target revision (0 for previous)
   * @return rollback preview request
   */
  public static RollbackPreviewRequest of(ReleaseRef release, int targetRevision) {
    return new RollbackPreviewRequest(release, targetRevision, Optional.empty());
  }
}
