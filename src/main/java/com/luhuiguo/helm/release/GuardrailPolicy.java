// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * Optional, composable compliance guardrail policy that callers may attach to Helm lifecycle and
 * preview operations without restricting general-purpose Helm SDK usage.
 *
 * <p>Includes built-in presets ({@link #namedConfigMapsOnly()} and {@link
 * #strictApplicationProfile()}) as well as a fluent {@link Builder} for custom organizational
 * policies.
 */
public final class GuardrailPolicy {
  private static final int MAX_METADATA_KEY_PATTERNS = 128;
  private static final int MAX_METADATA_KEY_LENGTH = 256;

  private final boolean requireSupportedKubeVersion;
  private final List<String> allowedKinds;
  private final int maxResources;
  private final boolean requireSameResourceSet;
  private final boolean disallowExternalServiceExposure;
  private final boolean disallowHooks;
  private final ReleaseTestHookPolicy testHookPolicy;
  private final boolean disallowCrds;
  private final int expectedLatestRevision;
  private final String expectedManifestSha256;
  private final String expectedTargetManifestSha256;
  private final boolean requireHelmOwnership;
  private final List<String> forbiddenAnnotationKeys;
  private final List<String> forbiddenLabelKeys;

  private GuardrailPolicy(Builder b) {
    this.requireSupportedKubeVersion = b.requireSupportedKubeVersion;
    this.allowedKinds = List.copyOf(b.allowedKinds);
    if (b.maxResources < 0) {
      throw new IllegalArgumentException("maxResources must be >= 0");
    }
    if (b.expectedLatestRevision < 0) {
      throw new IllegalArgumentException("expectedLatestRevision must be >= 0");
    }
    this.maxResources = b.maxResources;
    this.requireSameResourceSet = b.requireSameResourceSet;
    this.disallowExternalServiceExposure = b.disallowExternalServiceExposure;
    this.disallowHooks = b.disallowHooks;
    this.testHookPolicy = b.testHookPolicy;
    this.disallowCrds = b.disallowCrds;
    this.expectedLatestRevision = b.expectedLatestRevision;
    this.expectedManifestSha256 =
        validateOptionalSha256(b.expectedManifestSha256, "expectedManifestSha256");
    this.expectedTargetManifestSha256 =
        validateOptionalSha256(b.expectedTargetManifestSha256, "expectedTargetManifestSha256");
    this.requireHelmOwnership = b.requireHelmOwnership;
    this.forbiddenAnnotationKeys =
        List.copyOf(validateMetadataPatterns(b.forbiddenAnnotationKeys, "forbiddenAnnotationKeys"));
    this.forbiddenLabelKeys =
        List.copyOf(validateMetadataPatterns(b.forbiddenLabelKeys, "forbiddenLabelKeys"));
  }

  private static String validateOptionalSha256(String raw, String field) {
    if (raw == null) {
      return null;
    }
    if (raw.length() != 64) {
      throw new IllegalArgumentException(field + " must be a lowercase 64-char SHA-256 hex string");
    }
    for (int i = 0; i < 64; i++) {
      char c = raw.charAt(i);
      if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))) {
        throw new IllegalArgumentException(
            field + " must be a lowercase 64-char SHA-256 hex string");
      }
    }
    return raw;
  }

  private static List<String> validateMetadataPatterns(List<String> raw, String field) {
    if (raw.isEmpty()) {
      return List.of();
    }
    if (raw.size() > MAX_METADATA_KEY_PATTERNS) {
      throw new IllegalArgumentException(
          field + " must not exceed " + MAX_METADATA_KEY_PATTERNS + " patterns");
    }
    List<String> out = new ArrayList<>(raw.size());
    for (String entry : raw) {
      out.add(validateMetadataPattern(entry, field));
    }
    return List.copyOf(out);
  }

  private static String validateMetadataPattern(String entry, String field) {
    String trimmed = Objects.requireNonNull(entry, field + " element").trim();
    if (trimmed.isEmpty() || trimmed.length() > MAX_METADATA_KEY_LENGTH) {
      throw new IllegalArgumentException(field + " pattern must be 1..256 characters");
    }
    for (int i = 0; i < trimmed.length(); i++) {
      char c = trimmed.charAt(i);
      if (c < 0x20 || c == 0x7F) {
        throw new IllegalArgumentException(field + " pattern must not contain control characters");
      }
    }
    int star = trimmed.indexOf('*');
    if (star >= 0) {
      if (!trimmed.endsWith("/*") || trimmed.length() < 3 || star != trimmed.length() - 1) {
        throw new IllegalArgumentException(
            field + " wildcard patterns must be of the form '<prefix>/*' (got '" + trimmed + "')");
      }
    }
    return trimmed;
  }

  /**
   * Starts a custom guardrail policy builder.
   *
   * @return policy builder
   */
  public static Builder builder() {
    return new Builder();
  }

  /**
   * Creates a mutable {@link Builder} initialized with an independent copy of this policy's fields
   * and rule order.
   *
   * @return pre-populated guardrail policy builder
   */
  public Builder toBuilder() {
    return new Builder(this);
  }

  /**
   * Preset limiting manifests to {@code v1/ConfigMap} only with no hooks or CRDs.
   *
   * @return ConfigMap-only guardrail policy
   */
  public static GuardrailPolicy namedConfigMapsOnly() {
    return builder()
        .allowedKinds(List.of("v1/ConfigMap"))
        .disallowHooks(true)
        .disallowCrds(true)
        .build();
  }

  /**
   * Preset limiting manifests to standard namespace-scoped application resources ({@code
   * v1/ConfigMap}, {@code v1/Service}, {@code apps/v1/Deployment}) with no external Service
   * exposure and no CRDs.
   *
   * <p>Does not hard-block clusters outside Helm 4.3.x's tested Kubernetes 1.34–1.37 window (a
   * non-blocking {@code ClusterVersionInfo.compatibilityWarning()} is returned instead). Callers
   * requiring strict version-window gating may opt in via {@link
   * Builder#requireSupportedKubeVersion(boolean)}.
   *
   * @return strict application guardrail policy
   */
  public static GuardrailPolicy strictApplicationProfile() {
    return builder()
        .allowedKinds(List.of("v1/ConfigMap", "v1/Service", "apps/v1/Deployment"))
        .disallowExternalServiceExposure(true)
        .disallowCrds(true)
        .build();
  }

  /**
   * Whether the cluster server version must fall inside Helm 4.3.x's supported Kubernetes 1.34-1.37
   * window.
   *
   * @return flag
   */
  public boolean requireSupportedKubeVersion() {
    return requireSupportedKubeVersion;
  }

  /**
   * Optional allowlist of Kubernetes {@code apiVersion/Kind} entries (empty means unrestricted).
   *
   * @return immutable allowlist
   */
  public List<String> allowedKinds() {
    return allowedKinds;
  }

  /**
   * Optional maximum rendered resource count (empty when unrestricted).
   *
   * @return optional max resources
   */
  public OptionalInt maxResources() {
    return maxResources > 0 ? OptionalInt.of(maxResources) : OptionalInt.empty();
  }

  /**
   * Whether upgrade/rollback must keep the exact same resource identity set as the prior revision.
   *
   * @return flag
   */
  public boolean requireSameResourceSet() {
    return requireSameResourceSet;
  }

  /**
   * Whether {@code v1/Service} manifests must forbid NodePort, LoadBalancer, ExternalName,
   * externalIPs, and external load-balancer fields.
   *
   * @return flag
   */
  public boolean disallowExternalServiceExposure() {
    return disallowExternalServiceExposure;
  }

  /**
   * Whether any Helm hooks are forbidden.
   *
   * @return flag
   */
  public boolean disallowHooks() {
    return disallowHooks;
  }

  /**
   * Optional test hook handling guardrail policy.
   *
   * @return optional test hook policy
   */
  public Optional<ReleaseTestHookPolicy> testHookPolicy() {
    return Optional.ofNullable(testHookPolicy);
  }

  /**
   * Whether chart CRDs are forbidden.
   *
   * @return flag
   */
  public boolean disallowCrds() {
    return disallowCrds;
  }

  /**
   * Optional optimistic-concurrency pin on the current latest release revision.
   *
   * @return optional expected latest revision
   */
  public OptionalInt expectedLatestRevision() {
    return expectedLatestRevision > 0
        ? OptionalInt.of(expectedLatestRevision)
        : OptionalInt.empty();
  }

  /**
   * Optional optimistic-concurrency SHA-256 pin on the stored current manifest.
   *
   * @return optional expected manifest SHA-256
   */
  public Optional<String> expectedManifestSha256() {
    return Optional.ofNullable(expectedManifestSha256);
  }

  /**
   * Optional SHA-256 pin on the target historical manifest for rollback operations.
   *
   * @return optional expected target manifest SHA-256
   */
  public Optional<String> expectedTargetManifestSha256() {
    return Optional.ofNullable(expectedTargetManifestSha256);
  }

  /**
   * Whether existing cluster objects must already carry Helm ownership labels/annotations.
   *
   * @return flag
   */
  public boolean requireHelmOwnership() {
    return requireHelmOwnership;
  }

  /**
   * Optional list of forbidden Kubernetes annotation key patterns (exact key or trailing {@code
   * prefix/*} wildcard) rejected on both rendered manifests and existing live cluster objects.
   *
   * @return immutable list of forbidden annotation key patterns
   */
  public List<String> forbiddenAnnotationKeys() {
    return forbiddenAnnotationKeys;
  }

  /**
   * Optional list of forbidden Kubernetes label key patterns (exact key or trailing {@code
   * prefix/*} wildcard) rejected on both rendered manifests and existing live cluster objects.
   *
   * @return immutable list of forbidden label key patterns
   */
  public List<String> forbiddenLabelKeys() {
    return forbiddenLabelKeys;
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (!(obj instanceof GuardrailPolicy other)) {
      return false;
    }
    return requireSupportedKubeVersion == other.requireSupportedKubeVersion
        && maxResources == other.maxResources
        && requireSameResourceSet == other.requireSameResourceSet
        && disallowExternalServiceExposure == other.disallowExternalServiceExposure
        && disallowHooks == other.disallowHooks
        && disallowCrds == other.disallowCrds
        && expectedLatestRevision == other.expectedLatestRevision
        && requireHelmOwnership == other.requireHelmOwnership
        && allowedKinds.equals(other.allowedKinds)
        && testHookPolicy == other.testHookPolicy
        && Objects.equals(expectedManifestSha256, other.expectedManifestSha256)
        && Objects.equals(expectedTargetManifestSha256, other.expectedTargetManifestSha256)
        && forbiddenAnnotationKeys.equals(other.forbiddenAnnotationKeys)
        && forbiddenLabelKeys.equals(other.forbiddenLabelKeys);
  }

  @Override
  public int hashCode() {
    return Objects.hash(
        requireSupportedKubeVersion,
        allowedKinds,
        maxResources,
        requireSameResourceSet,
        disallowExternalServiceExposure,
        disallowHooks,
        testHookPolicy,
        disallowCrds,
        expectedLatestRevision,
        expectedManifestSha256,
        expectedTargetManifestSha256,
        requireHelmOwnership,
        forbiddenAnnotationKeys,
        forbiddenLabelKeys);
  }

  /** Fluent builder for {@link GuardrailPolicy}. */
  public static final class Builder {
    private boolean requireSupportedKubeVersion;
    private final List<String> allowedKinds = new ArrayList<>();
    private int maxResources;
    private boolean requireSameResourceSet;
    private boolean disallowExternalServiceExposure;
    private boolean disallowHooks;
    private ReleaseTestHookPolicy testHookPolicy;
    private boolean disallowCrds;
    private int expectedLatestRevision;
    private String expectedManifestSha256;
    private String expectedTargetManifestSha256;
    private boolean requireHelmOwnership;
    private final List<String> forbiddenAnnotationKeys = new ArrayList<>();
    private final List<String> forbiddenLabelKeys = new ArrayList<>();

    private Builder() {}

    private Builder(GuardrailPolicy source) {
      this.requireSupportedKubeVersion = source.requireSupportedKubeVersion;
      this.allowedKinds.addAll(source.allowedKinds);
      this.maxResources = source.maxResources;
      this.requireSameResourceSet = source.requireSameResourceSet;
      this.disallowExternalServiceExposure = source.disallowExternalServiceExposure;
      this.disallowHooks = source.disallowHooks;
      this.testHookPolicy = source.testHookPolicy;
      this.disallowCrds = source.disallowCrds;
      this.expectedLatestRevision = source.expectedLatestRevision;
      this.expectedManifestSha256 = source.expectedManifestSha256;
      this.expectedTargetManifestSha256 = source.expectedTargetManifestSha256;
      this.requireHelmOwnership = source.requireHelmOwnership;
      this.forbiddenAnnotationKeys.addAll(source.forbiddenAnnotationKeys);
      this.forbiddenLabelKeys.addAll(source.forbiddenLabelKeys);
    }

    /**
     * Requires the cluster Kubernetes version to be in Helm 4.3.x's supported 1.34-1.37 window.
     *
     * @param require flag
     * @return this builder
     */
    public Builder requireSupportedKubeVersion(boolean require) {
      this.requireSupportedKubeVersion = require;
      return this;
    }

    /**
     * Restricts rendered resources to the given {@code apiVersion/Kind} strings.
     *
     * @param kinds allowed {@code apiVersion/Kind} strings
     * @return this builder
     */
    public Builder allowedKinds(Collection<String> kinds) {
      this.allowedKinds.clear();
      if (kinds != null) {
        for (String kind : kinds) {
          this.allowedKinds.add(Objects.requireNonNull(kind, "kind"));
        }
      }
      return this;
    }

    /**
     * Caps the maximum number of rendered resources permitted.
     *
     * @param maxResources max count (0 for unlimited)
     * @return this builder
     */
    public Builder maxResources(int maxResources) {
      this.maxResources = maxResources;
      return this;
    }

    /**
     * Requires upgrades/rollbacks to preserve the exact same resource identity set.
     *
     * @param require flag
     * @return this builder
     */
    public Builder requireSameResourceSet(boolean require) {
      this.requireSameResourceSet = require;
      return this;
    }

    /**
     * Forbids external exposure fields on {@code v1/Service} manifests.
     *
     * @param disallow flag
     * @return this builder
     */
    public Builder disallowExternalServiceExposure(boolean disallow) {
      this.disallowExternalServiceExposure = disallow;
      return this;
    }

    /**
     * Forbids Helm hooks.
     *
     * @param disallow flag
     * @return this builder
     */
    public Builder disallowHooks(boolean disallow) {
      this.disallowHooks = disallow;
      return this;
    }

    /**
     * Sets the test hook guardrail policy.
     *
     * @param policy test hook policy
     * @return this builder
     */
    public Builder testHookPolicy(ReleaseTestHookPolicy policy) {
      this.testHookPolicy = policy;
      return this;
    }

    /**
     * Forbids chart CRDs.
     *
     * @param disallow flag
     * @return this builder
     */
    public Builder disallowCrds(boolean disallow) {
      this.disallowCrds = disallow;
      return this;
    }

    /**
     * Pins the current latest release revision for optimistic concurrency.
     *
     * @param revision expected latest revision
     * @return this builder
     */
    public Builder expectedLatestRevision(int revision) {
      this.expectedLatestRevision = revision;
      return this;
    }

    /**
     * Pins the stored current manifest SHA-256 digest.
     *
     * @param sha256 lower-case 64-char SHA-256 hex string
     * @return this builder
     */
    public Builder expectedManifestSha256(String sha256) {
      this.expectedManifestSha256 = sha256;
      return this;
    }

    /**
     * Pins the target historical manifest SHA-256 digest for rollback.
     *
     * @param sha256 lower-case 64-char SHA-256 hex string
     * @return this builder
     */
    public Builder expectedTargetManifestSha256(String sha256) {
      this.expectedTargetManifestSha256 = sha256;
      return this;
    }

    /**
     * Requires live objects to already carry Helm ownership metadata.
     *
     * @param require flag
     * @return this builder
     */
    public Builder requireHelmOwnership(boolean require) {
      this.requireHelmOwnership = require;
      return this;
    }

    /**
     * Replaces forbidden Kubernetes annotation key patterns (exact keys or trailing {@code
     * prefix/*} wildcards).
     *
     * @param patterns forbidden annotation key patterns
     * @return this builder
     */
    public Builder forbiddenAnnotationKeys(Collection<String> patterns) {
      this.forbiddenAnnotationKeys.clear();
      if (patterns != null) {
        for (String p : patterns) {
          this.forbiddenAnnotationKeys.add(Objects.requireNonNull(p, "pattern"));
        }
      }
      return this;
    }

    /**
     * Adds one forbidden Kubernetes annotation key pattern (exact key or trailing {@code
     * prefix/*}).
     *
     * @param pattern forbidden annotation key pattern
     * @return this builder
     */
    public Builder addForbiddenAnnotationKey(String pattern) {
      this.forbiddenAnnotationKeys.add(Objects.requireNonNull(pattern, "pattern"));
      return this;
    }

    /**
     * Replaces forbidden Kubernetes label key patterns (exact keys or trailing {@code prefix/*}
     * wildcards).
     *
     * @param patterns forbidden label key patterns
     * @return this builder
     */
    public Builder forbiddenLabelKeys(Collection<String> patterns) {
      this.forbiddenLabelKeys.clear();
      if (patterns != null) {
        for (String p : patterns) {
          this.forbiddenLabelKeys.add(Objects.requireNonNull(p, "pattern"));
        }
      }
      return this;
    }

    /**
     * Adds one forbidden Kubernetes label key pattern (exact key or trailing {@code prefix/*}).
     *
     * @param pattern forbidden label key pattern
     * @return this builder
     */
    public Builder addForbiddenLabelKey(String pattern) {
      this.forbiddenLabelKeys.add(Objects.requireNonNull(pattern, "pattern"));
      return this;
    }

    /**
     * Builds the immutable {@link GuardrailPolicy}.
     *
     * @return guardrail policy
     */
    public GuardrailPolicy build() {
      return new GuardrailPolicy(this);
    }
  }
}
