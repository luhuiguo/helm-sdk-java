// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import java.util.Objects;
import java.util.Optional;

/**
 * Request for read-only uninstall preview showing all resources scheduled for deletion.
 *
 * @param release target release reference
 * @param guardrails optional guardrail policy
 */
public record UninstallPreviewRequest(ReleaseRef release, Optional<GuardrailPolicy> guardrails) {
  /** Validates parameters. */
  public UninstallPreviewRequest {
    Objects.requireNonNull(release, "release");
    guardrails = guardrails == null ? Optional.empty() : guardrails;
  }

  /**
   * Creates an uninstall preview request without guardrails.
   *
   * @param release target release
   * @return uninstall preview request
   */
  public static UninstallPreviewRequest of(ReleaseRef release) {
    return new UninstallPreviewRequest(release, Optional.empty());
  }
}
