// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import java.util.Objects;
import java.util.Optional;

/**
 * Kubernetes {@code apps/v1} Deployment status condition summary.
 *
 * @param type condition type (e.g., {@code Available}, {@code Progressing})
 * @param status condition status ({@code True}, {@code False}, {@code Unknown})
 * @param reason optional Kubernetes condition reason
 */
public record DeploymentCondition(String type, String status, Optional<String> reason) {
  /** Validates required fields. */
  public DeploymentCondition {
    Objects.requireNonNull(type, "type");
    Objects.requireNonNull(status, "status");
    reason = reason == null ? Optional.empty() : reason;
  }
}
