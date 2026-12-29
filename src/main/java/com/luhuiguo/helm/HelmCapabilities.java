// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm;

import java.util.List;
import java.util.Objects;

/**
 * Structured capability declaration reported by the linked native Helm bridge.
 *
 * @param abiVersion C ABI version exported by the native bridge
 * @param helmVersion linked Helm Go SDK version
 * @param operations supported operation names
 * @param features supported bridge feature flags
 * @param storageDrivers supported Helm release storage drivers
 * @param waitStrategies supported Kubernetes wait strategies
 * @param guardrailScopes supported named guardrail profiles
 */
public record HelmCapabilities(
    int abiVersion,
    String helmVersion,
    List<String> operations,
    List<String> features,
    List<String> storageDrivers,
    List<String> waitStrategies,
    List<String> guardrailScopes) {

  /** Creates immutable defensive snapshots of all capability lists. */
  public HelmCapabilities {
    if (abiVersion < 1) {
      throw new IllegalArgumentException("abiVersion must be >= 1");
    }
    Objects.requireNonNull(helmVersion, "helmVersion");
    operations = List.copyOf(Objects.requireNonNull(operations, "operations"));
    features = List.copyOf(Objects.requireNonNull(features, "features"));
    storageDrivers = List.copyOf(Objects.requireNonNull(storageDrivers, "storageDrivers"));
    waitStrategies = List.copyOf(Objects.requireNonNull(waitStrategies, "waitStrategies"));
    guardrailScopes = List.copyOf(Objects.requireNonNull(guardrailScopes, "guardrailScopes"));
  }

  /**
   * Checks whether the native bridge supports the named protocol operation.
   *
   * @param operation exact operation name
   * @return {@code true} if supported
   */
  public boolean supports(String operation) {
    return operations.contains(Objects.requireNonNull(operation, "operation"));
  }

  /**
   * Checks whether the native bridge advertises the named feature flag.
   *
   * @param feature feature identifier
   * @return {@code true} if advertised
   */
  public boolean supportsFeature(String feature) {
    return features.contains(Objects.requireNonNull(feature, "feature"));
  }
}
