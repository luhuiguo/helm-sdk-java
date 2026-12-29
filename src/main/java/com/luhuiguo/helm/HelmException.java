// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * Structured runtime exception for Helm rendering, cluster, registry, dependency, provenance, or
 * native bridge failures. Carries a stable {@link HelmErrorCode}, optional {@link MutationOutcome},
 * optional HTTP/Kubernetes metadata, and safe non-sensitive structured diagnostic details.
 */
public final class HelmException extends RuntimeException {
  private static final long serialVersionUID = 2L;

  /**
   * Raw machine-readable error code string.
   *
   * @serial Wire error code.
   */
  private final String code;

  /**
   * Typed machine-readable error code.
   *
   * @serial Enum error code.
   */
  private final HelmErrorCode errorCode;

  /**
   * Optional side-effect classification for failed mutations.
   *
   * @serial Mutation outcome or null.
   */
  private final MutationOutcome mutationOutcome;

  /**
   * Optional HTTP status code (0 if absent).
   *
   * @serial HTTP status code.
   */
  private final int httpStatus;

  /**
   * Optional Kubernetes StatusReason.
   *
   * @serial Kubernetes API reason or null.
   */
  private final String k8sReason;

  /**
   * Safe non-sensitive structured diagnostic metadata.
   *
   * @serial Diagnostic key/value pairs.
   */
  private final Map<String, String> details;

  /**
   * Creates an exception with code and message.
   *
   * @param errorCode typed error code
   * @param message safe diagnostic summary
   */
  public HelmException(HelmErrorCode errorCode, String message) {
    this(
        Objects.requireNonNull(errorCode, "errorCode").name(),
        errorCode,
        message,
        null,
        null,
        0,
        null,
        Map.of());
  }

  /**
   * Creates an exception with code, message, and cause.
   *
   * @param errorCode typed error code
   * @param message safe diagnostic summary
   * @param cause underlying exception
   */
  public HelmException(HelmErrorCode errorCode, String message, Throwable cause) {
    this(
        Objects.requireNonNull(errorCode, "errorCode").name(),
        errorCode,
        message,
        cause,
        null,
        0,
        null,
        Map.of());
  }

  /**
   * Creates a fully structured Helm exception from native or bridge diagnostics.
   *
   * @param rawCode wire error code
   * @param message safe diagnostic summary
   * @param mutationOutcome optional mutation side-effect classification
   * @param httpStatus HTTP status code or 0 if not applicable
   * @param k8sReason Kubernetes StatusReason or null
   * @param details optional safe key/value diagnostic fields
   */
  public HelmException(
      String rawCode,
      String message,
      MutationOutcome mutationOutcome,
      int httpStatus,
      String k8sReason,
      Map<String, String> details) {
    this(
        Objects.requireNonNull(rawCode, "rawCode"),
        HelmErrorCode.fromCode(rawCode),
        message,
        null,
        mutationOutcome,
        httpStatus,
        k8sReason,
        details);
  }

  private HelmException(
      String code,
      HelmErrorCode errorCode,
      String message,
      Throwable cause,
      MutationOutcome mutationOutcome,
      int httpStatus,
      String k8sReason,
      Map<String, String> details) {
    super(message, cause);
    this.code = code;
    this.errorCode = errorCode;
    this.mutationOutcome = mutationOutcome;
    this.httpStatus = Math.max(httpStatus, 0);
    this.k8sReason = (k8sReason == null || k8sReason.isBlank()) ? null : k8sReason;
    if (details == null || details.isEmpty()) {
      this.details = Map.of();
    } else {
      this.details = Collections.unmodifiableMap(new LinkedHashMap<>(details));
    }
  }

  /**
   * Returns the raw machine-readable error code string.
   *
   * @return stable error code string
   */
  public String code() {
    return code;
  }

  /**
   * Returns the typed machine-readable error code.
   *
   * @return typed error code enum
   */
  public HelmErrorCode errorCode() {
    return errorCode;
  }

  /**
   * Returns the mutation side-effect classification for failed write operations.
   *
   * @return optional mutation outcome
   */
  public Optional<MutationOutcome> mutationOutcome() {
    return Optional.ofNullable(mutationOutcome);
  }

  /**
   * Returns the remote HTTP status code when the failure originated from an HTTP/Kubernetes call.
   *
   * @return optional HTTP status code
   */
  public OptionalInt httpStatus() {
    return httpStatus > 0 ? OptionalInt.of(httpStatus) : OptionalInt.empty();
  }

  /**
   * Returns the Kubernetes {@code Status.reason} when available.
   *
   * @return optional Kubernetes status reason
   */
  public Optional<String> k8sReason() {
    return Optional.ofNullable(k8sReason);
  }

  /**
   * Returns immutable, safe non-sensitive diagnostic fields (e.g., template file/line, offending
   * request field, dependency name).
   *
   * @return unmodifiable diagnostic map
   */
  public Map<String, String> details() {
    return details;
  }
}
