// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import java.util.Objects;
import java.util.Optional;

/**
 * Identity of a Kubernetes resource applied during a Helm lifecycle mutation.
 *
 * @param apiVersion Kubernetes apiVersion
 * @param kind Kubernetes resource kind
 * @param namespace resource namespace
 * @param name resource name
 * @param uid optional live object UID observed after apply
 */
public record AppliedResourceIdentity(
    String apiVersion, String kind, String namespace, String name, Optional<String> uid) {
  /** Validates required fields. */
  public AppliedResourceIdentity {
    Objects.requireNonNull(apiVersion, "apiVersion");
    Objects.requireNonNull(kind, "kind");
    Objects.requireNonNull(namespace, "namespace");
    Objects.requireNonNull(name, "name");
    uid = uid == null ? Optional.empty() : uid;
  }
}
