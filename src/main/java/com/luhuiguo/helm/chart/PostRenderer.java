// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.chart;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Safe, in-process, declarative Helm v4 post-renderer executed inside the native Go SDK without
 * spawning external binaries.
 *
 * <p>Supports label/annotation injection (on resources and Pod templates), container image registry
 * prefixing and prefix rewrites, RFC 7396 JSON Merge Patches, and RFC 6902 JSON Patches with
 * configurable {@link PostRenderStrategy}.
 */
public final class PostRenderer {
  private final PostRenderStrategy strategy;
  private final Map<String, String> addLabels;
  private final Map<String, String> addAnnotations;
  private final Map<String, String> addPodTemplateLabels;
  private final Map<String, String> addPodTemplateAnnotations;
  private final String imageRegistryPrefix;
  private final List<ImageRewriteRule> imageRewrites;
  private final List<ManifestPatchRule> mergePatches;
  private final List<ManifestPatchRule> jsonPatches;

  private PostRenderer(Builder b) {
    this.strategy = b.strategy == null ? PostRenderStrategy.COMBINED : b.strategy;
    this.addLabels = immutableOrderedCopy(b.addLabels);
    this.addAnnotations = immutableOrderedCopy(b.addAnnotations);
    this.addPodTemplateLabels = immutableOrderedCopy(b.addPodTemplateLabels);
    this.addPodTemplateAnnotations = immutableOrderedCopy(b.addPodTemplateAnnotations);
    this.imageRegistryPrefix = b.imageRegistryPrefix;
    this.imageRewrites = List.copyOf(b.imageRewrites);
    this.mergePatches = List.copyOf(b.mergePatches);
    this.jsonPatches = List.copyOf(b.jsonPatches);
  }

  private static Map<String, String> immutableOrderedCopy(Map<String, String> source) {
    return source.isEmpty() ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(source));
  }

  /**
   * Starts a builder for a declarative {@link PostRenderer}.
   *
   * @return post-renderer builder
   */
  public static Builder builder() {
    return new Builder();
  }

  /**
   * Creates a mutable {@link Builder} initialized with an independent copy of this post-renderer's
   * strategy, metadata maps, image rewrites, and patch rules in their exact order.
   *
   * @return pre-populated post-renderer builder
   */
  public Builder toBuilder() {
    return new Builder(this);
  }

  /**
   * Returns the Helm v4 post-render strategy.
   *
   * @return strategy
   */
  public PostRenderStrategy strategy() {
    return strategy;
  }

  /**
   * Labels added to rendered Kubernetes objects' {@code metadata.labels}.
   *
   * @return immutable map
   */
  public Map<String, String> labels() {
    return addLabels.isEmpty()
        ? Map.of()
        : Collections.unmodifiableMap(new LinkedHashMap<>(addLabels));
  }

  /**
   * Annotations added to rendered Kubernetes objects' {@code metadata.annotations}.
   *
   * @return immutable map
   */
  public Map<String, String> annotations() {
    return addAnnotations.isEmpty()
        ? Map.of()
        : Collections.unmodifiableMap(new LinkedHashMap<>(addAnnotations));
  }

  /**
   * Labels added to workload Pod template {@code metadata.labels}.
   *
   * @return immutable map
   */
  public Map<String, String> podTemplateLabels() {
    return addPodTemplateLabels.isEmpty()
        ? Map.of()
        : Collections.unmodifiableMap(new LinkedHashMap<>(addPodTemplateLabels));
  }

  /**
   * Annotations added to workload Pod template {@code metadata.annotations}.
   *
   * @return immutable map
   */
  public Map<String, String> podTemplateAnnotations() {
    return addPodTemplateAnnotations.isEmpty()
        ? Map.of()
        : Collections.unmodifiableMap(new LinkedHashMap<>(addPodTemplateAnnotations));
  }

  /**
   * Optional default registry prefix prepended to container images not matching an explicit rewrite
   * rule.
   *
   * @return optional registry prefix
   */
  public Optional<String> imageRegistryPrefix() {
    return Optional.ofNullable(imageRegistryPrefix);
  }

  /**
   * Ordered container image prefix rewrite rules.
   *
   * @return immutable list
   */
  public List<ImageRewriteRule> imageRewrites() {
    return imageRewrites;
  }

  /**
   * Ordered RFC 7396 JSON Merge Patch rules.
   *
   * @return immutable list
   */
  public List<ManifestPatchRule> mergePatches() {
    return mergePatches;
  }

  /**
   * Ordered RFC 6902 JSON Patch rules.
   *
   * @return immutable list
   */
  public List<ManifestPatchRule> jsonPatches() {
    return jsonPatches;
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (!(obj instanceof PostRenderer other)) {
      return false;
    }
    return strategy == other.strategy
        && addLabels.equals(other.addLabels)
        && addAnnotations.equals(other.addAnnotations)
        && addPodTemplateLabels.equals(other.addPodTemplateLabels)
        && addPodTemplateAnnotations.equals(other.addPodTemplateAnnotations)
        && Objects.equals(imageRegistryPrefix, other.imageRegistryPrefix)
        && imageRewrites.equals(other.imageRewrites)
        && mergePatches.equals(other.mergePatches)
        && jsonPatches.equals(other.jsonPatches);
  }

  @Override
  public int hashCode() {
    return Objects.hash(
        strategy,
        addLabels,
        addAnnotations,
        addPodTemplateLabels,
        addPodTemplateAnnotations,
        imageRegistryPrefix,
        imageRewrites,
        mergePatches,
        jsonPatches);
  }

  /** Fluent builder for {@link PostRenderer}. */
  public static final class Builder {
    private PostRenderStrategy strategy = PostRenderStrategy.COMBINED;
    private final Map<String, String> addLabels = new LinkedHashMap<>();
    private final Map<String, String> addAnnotations = new LinkedHashMap<>();
    private final Map<String, String> addPodTemplateLabels = new LinkedHashMap<>();
    private final Map<String, String> addPodTemplateAnnotations = new LinkedHashMap<>();
    private String imageRegistryPrefix;
    private final List<ImageRewriteRule> imageRewrites = new ArrayList<>();
    private final List<ManifestPatchRule> mergePatches = new ArrayList<>();
    private final List<ManifestPatchRule> jsonPatches = new ArrayList<>();

    private Builder() {}

    private Builder(PostRenderer source) {
      this.strategy = source.strategy;
      this.addLabels.putAll(source.addLabels);
      this.addAnnotations.putAll(source.addAnnotations);
      this.addPodTemplateLabels.putAll(source.addPodTemplateLabels);
      this.addPodTemplateAnnotations.putAll(source.addPodTemplateAnnotations);
      this.imageRegistryPrefix = source.imageRegistryPrefix;
      this.imageRewrites.addAll(source.imageRewrites);
      this.mergePatches.addAll(source.mergePatches);
      this.jsonPatches.addAll(source.jsonPatches);
    }

    /**
     * Sets how Helm v4 passes hooks and templates to the post-renderer.
     *
     * @param strategy strategy
     * @return this builder
     */
    public Builder strategy(PostRenderStrategy strategy) {
      this.strategy = Objects.requireNonNull(strategy, "strategy");
      return this;
    }

    /**
     * Adds one label to all rendered resources' {@code metadata.labels}.
     *
     * @param key label key
     * @param value label value
     * @return this builder
     */
    public Builder addLabel(String key, String value) {
      this.addLabels.put(
          Objects.requireNonNull(key, "key"), Objects.requireNonNull(value, "value"));
      return this;
    }

    /**
     * Adds all entries to rendered resources' {@code metadata.labels}.
     *
     * @param labels label map
     * @return this builder
     */
    public Builder addLabels(Map<String, String> labels) {
      Objects.requireNonNull(labels, "labels").forEach(this::addLabel);
      return this;
    }

    /**
     * Adds one annotation to all rendered resources' {@code metadata.annotations}.
     *
     * @param key annotation key
     * @param value annotation value
     * @return this builder
     */
    public Builder addAnnotation(String key, String value) {
      this.addAnnotations.put(
          Objects.requireNonNull(key, "key"), Objects.requireNonNull(value, "value"));
      return this;
    }

    /**
     * Adds all entries to rendered resources' {@code metadata.annotations}.
     *
     * @param annotations annotation map
     * @return this builder
     */
    public Builder addAnnotations(Map<String, String> annotations) {
      Objects.requireNonNull(annotations, "annotations").forEach(this::addAnnotation);
      return this;
    }

    /**
     * Adds a label to workload Pod templates ({@code spec.template.metadata.labels}).
     *
     * @param key label key
     * @param value label value
     * @return this builder
     */
    public Builder addPodTemplateLabel(String key, String value) {
      this.addPodTemplateLabels.put(
          Objects.requireNonNull(key, "key"), Objects.requireNonNull(value, "value"));
      return this;
    }

    /**
     * Adds an annotation to workload Pod templates ({@code spec.template.metadata.annotations}).
     *
     * @param key annotation key
     * @param value annotation value
     * @return this builder
     */
    public Builder addPodTemplateAnnotation(String key, String value) {
      this.addPodTemplateAnnotations.put(
          Objects.requireNonNull(key, "key"), Objects.requireNonNull(value, "value"));
      return this;
    }

    /**
     * Prepends a registry mirror prefix to container images not rewritten by an explicit rule.
     * Passing {@code null} or a blank string disables default registry prefixing.
     *
     * @param prefix registry prefix such as {@code mirror.corp.example/docker}, or {@code
     *     null}/blank to disable
     * @return this builder
     */
    public Builder imageRegistryPrefix(String prefix) {
      if (prefix == null || prefix.isBlank()) {
        this.imageRegistryPrefix = null;
      } else {
        this.imageRegistryPrefix = prefix.trim();
      }
      return this;
    }

    /**
     * Adds an explicit container image prefix rewrite rule.
     *
     * @param fromPrefix source prefix
     * @param toPrefix replacement prefix
     * @return this builder
     */
    public Builder addImageRewrite(String fromPrefix, String toPrefix) {
      this.imageRewrites.add(new ImageRewriteRule(fromPrefix, toPrefix));
      return this;
    }

    /**
     * Adds a targeted RFC 7396 JSON Merge Patch rule.
     *
     * @param rule merge patch rule
     * @return this builder
     */
    public Builder addMergePatch(ManifestPatchRule rule) {
      this.mergePatches.add(Objects.requireNonNull(rule, "rule"));
      return this;
    }

    /**
     * Adds a targeted RFC 6902 JSON Patch rule.
     *
     * @param rule JSON patch rule
     * @return this builder
     */
    public Builder addJsonPatch(ManifestPatchRule rule) {
      this.jsonPatches.add(Objects.requireNonNull(rule, "rule"));
      return this;
    }

    /**
     * Builds the immutable {@link PostRenderer}.
     *
     * @return post-renderer
     */
    public PostRenderer build() {
      return new PostRenderer(this);
    }
  }
}
