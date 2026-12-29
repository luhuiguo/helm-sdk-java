// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm;

import java.util.Locale;

/**
 * Stable, machine-readable error codes produced by the Helm SDK Java runtime and native Helm Go SDK
 * bridge.
 */
public enum HelmErrorCode {
  /** Request parameters or wire payload failed validation. */
  INVALID_REQUEST,
  /** Values YAML, JSON map, or strvals override expressions were invalid. */
  INVALID_VALUES,
  /** Linked native bridge does not support the requested operation. */
  UNSUPPORTED_OPERATION,
  /** Current host OS or CPU architecture has no matching bundled native classifier. */
  UNSUPPORTED_PLATFORM,
  /** JVM denied native FFM access (add {@code --enable-native-access}). */
  NATIVE_ACCESS_DENIED,
  /** Native shared library could not be extracted or loaded. */
  NATIVE_LOAD_ERROR,
  /** Matching platform native companion artifact was not found on the class loader. */
  NATIVE_ARTIFACT_MISSING,
  /** Multiple, mismatched, or conflicting native companion artifacts were found. */
  NATIVE_ARTIFACT_CONFLICT,
  /** Native binary SHA-256 checksum verification failed. */
  NATIVE_INTEGRITY_ERROR,
  /** Native bridge downcall failed unexpectedly. */
  NATIVE_CALL_ERROR,
  /** Native shared library ABI version does not match the Java SDK. */
  ABI_MISMATCH,
  /** Native bridge returned a malformed JSON envelope. */
  PROTOCOL_ERROR,
  /** Unexpected internal failure inside the native runtime. */
  INTERNAL_ERROR,
  /** Operation was cooperatively cancelled via {@link CancelToken}. */
  CANCELLED,
  /** Operation exceeded its configured timeout. */
  TIMEOUT,
  /** Input exceeded bounded safety limits. */
  INPUT_LIMIT,
  /** Output exceeded bounded safety limits. */
  OUTPUT_LIMIT,
  /** Local chart file or directory path does not exist. */
  CHART_NOT_FOUND,
  /** Chart structure, archive, or metadata is invalid. */
  CHART_INVALID,
  /** Chart archive SHA-256 did not match expected digest pin. */
  CHART_DIGEST_MISMATCH,
  /** Artifact or index SHA-256 digest did not match expected pin. */
  DIGEST_MISMATCH,
  /** Helm template rendering failed. */
  RENDER_ERROR,
  /** Helm chart packaging or reload verification failed. */
  PACKAGE_ERROR,
  /** Helm chart linting could not complete. */
  LINT_ERROR,
  /** Values failed the chart's JSON Schema validation. */
  SCHEMA_VALIDATION_FAILED,
  /** Chart or guardrail Kubernetes version constraint was not satisfied. */
  INCOMPATIBLE_KUBERNETES_VERSION,
  /** Kubernetes API server could not be reached or TLS handshake failed. */
  CLUSTER_UNREACHABLE,
  /** Kubernetes API request exceeded configured timeout. */
  CLUSTER_TIMEOUT,
  /** Kubernetes API rejected credentials (HTTP 401). */
  CLUSTER_UNAUTHORIZED,
  /** Kubernetes API denied RBAC permission (HTTP 403). */
  CLUSTER_FORBIDDEN,
  /** Kubernetes API returned an error response. */
  CLUSTER_ERROR,
  /** Target Helm release or revision was not found. */
  RELEASE_NOT_FOUND,
  /** A Helm release with the requested name already exists. */
  RELEASE_ALREADY_EXISTS,
  /** Stored release revision did not match expected optimistic lock. */
  REVISION_CONFLICT,
  /** Request or rendered manifest violated an attached {@code GuardrailPolicy}. */
  POLICY_VIOLATION,
  /** Approved server-side apply plan digest no longer matches live cluster state. */
  PLAN_STALE,
  /** Target resource or OCI tag already exists or encountered a conflict (HTTP 409). */
  CONFLICT,
  /** Classic chart repository endpoint was unavailable. */
  REPOSITORY_UNAVAILABLE,
  /** Classic chart repository rejected credentials. */
  REPOSITORY_UNAUTHORIZED,
  /** Requested chart or version was not found in the classic repository. */
  REPOSITORY_NOT_FOUND,
  /** Classic chart repository URL or redirect violated connection policy. */
  REPOSITORY_POLICY_DENIED,
  /** Classic chart repository {@code index.yaml} could not be parsed. */
  INDEX_INVALID,
  /** OCI registry endpoint was unavailable. */
  REGISTRY_UNAVAILABLE,
  /** OCI registry rejected credentials. */
  REGISTRY_UNAUTHORIZED,
  /** OCI chart tag, version, or manifest was not found. */
  REGISTRY_NOT_FOUND,
  /** OCI request or redirect violated registry connection policy. */
  REGISTRY_POLICY_DENIED,
  /** OCI manifest or chart config metadata was invalid. */
  MANIFEST_INVALID,
  /** Locked dependency build required an existing {@code Chart.lock}. */
  DEPENDENCY_LOCK_MISSING,
  /** {@code Chart.lock} was invalid or inconsistent with {@code Chart.yaml}. */
  DEPENDENCY_LOCK_INVALID,
  /** Dependency artifacts conflicted with strict pin rules. */
  DEPENDENCY_PIN_CONFLICT,
  /** No approved local artifact satisfied a declared dependency version constraint. */
  DEPENDENCY_VERSION_MISMATCH,
  /** Declared dependency configuration is unsupported. */
  DEPENDENCY_UNSUPPORTED,
  /** OpenPGP key or keyring was invalid, missing, or lacked a sign-capable key. */
  PROVENANCE_KEY_INVALID,
  /** Provenance cryptographic signature or payload verification failed. */
  PROVENANCE_VERIFICATION_FAILED,
  /** Provenance signing or post-sign self-verification failed. */
  PROVENANCE_SIGN_FAILED,
  /** Forward-compatible fallback for unrecognized error codes from a newer bridge. */
  UNKNOWN;

  /**
   * Maps a wire error code string to its typed enum constant, falling back to {@link #UNKNOWN}.
   *
   * @param code raw machine-readable error code
   * @return corresponding enum value
   */
  public static HelmErrorCode fromCode(String code) {
    if (code == null || code.isBlank()) {
      return UNKNOWN;
    }
    try {
      return HelmErrorCode.valueOf(code.trim().toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException e) {
      return UNKNOWN;
    }
  }
}
