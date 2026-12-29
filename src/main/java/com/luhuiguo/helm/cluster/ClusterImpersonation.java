// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.cluster;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Explicit Kubernetes API user impersonation configuration ({@code Impersonate-User}, {@code
 * Impersonate-Uid}, {@code Impersonate-Group}, and {@code Impersonate-Extra-*} headers).
 */
public final class ClusterImpersonation {
  private final String userName;
  private final String uid;
  private final List<String> groups;
  private final Map<String, List<String>> extra;

  private ClusterImpersonation(Builder b) {
    Objects.requireNonNull(b.userName, "userName");
    if (b.userName.isBlank()) {
      throw new IllegalArgumentException("userName must not be blank");
    }
    this.userName = b.userName;
    this.uid = b.uid;
    this.groups = List.copyOf(b.groups);
    Map<String, List<String>> copied = new LinkedHashMap<>();
    for (Map.Entry<String, List<String>> e : b.extra.entrySet()) {
      copied.put(e.getKey(), List.copyOf(e.getValue()));
    }
    this.extra = Map.copyOf(copied);
  }

  /**
   * Creates an impersonation configuration targeting only a Kubernetes username.
   *
   * @param userName Kubernetes username to impersonate
   * @return impersonation config
   */
  public static ClusterImpersonation ofUser(String userName) {
    return builder(userName).build();
  }

  /**
   * Starts a builder for Kubernetes user impersonation.
   *
   * @param userName Kubernetes username to impersonate
   * @return builder
   */
  public static Builder builder(String userName) {
    return new Builder(userName);
  }

  /**
   * Username to impersonate ({@code Impersonate-User}).
   *
   * @return username
   */
  public String userName() {
    return userName;
  }

  /**
   * Optional UID to impersonate ({@code Impersonate-Uid}).
   *
   * @return optional UID
   */
  public Optional<String> uid() {
    return Optional.ofNullable(uid);
  }

  /**
   * Optional groups to impersonate ({@code Impersonate-Group}).
   *
   * @return immutable group list
   */
  public List<String> groups() {
    return groups;
  }

  /**
   * Optional extra impersonation attributes ({@code Impersonate-Extra-*}).
   *
   * @return immutable extra attribute map
   */
  public Map<String, List<String>> extra() {
    return extra;
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (!(obj instanceof ClusterImpersonation other)) {
      return false;
    }
    return userName.equals(other.userName)
        && Objects.equals(uid, other.uid)
        && groups.equals(other.groups)
        && extra.equals(other.extra);
  }

  @Override
  public int hashCode() {
    return Objects.hash(userName, uid, groups, extra);
  }

  @Override
  public String toString() {
    return "ClusterImpersonation[groups=" + groups.size() + ", extraKeys=" + extra.size() + "]";
  }

  /** Fluent builder for {@link ClusterImpersonation}. */
  public static final class Builder {
    private final String userName;
    private String uid;
    private final List<String> groups = new ArrayList<>();
    private final Map<String, List<String>> extra = new LinkedHashMap<>();

    private Builder(String userName) {
      this.userName = Objects.requireNonNull(userName, "userName");
    }

    /**
     * Sets the impersonated UID.
     *
     * @param uid user UID
     * @return this builder
     */
    public Builder uid(String uid) {
      this.uid = uid;
      return this;
    }

    /**
     * Adds an impersonated Kubernetes group.
     *
     * @param group group name
     * @return this builder
     */
    public Builder addGroup(String group) {
      this.groups.add(Objects.requireNonNull(group, "group"));
      return this;
    }

    /**
     * Sets all impersonated Kubernetes groups.
     *
     * @param groups group names
     * @return this builder
     */
    public Builder groups(Collection<String> groups) {
      this.groups.clear();
      if (groups != null) {
        groups.forEach(this::addGroup);
      }
      return this;
    }

    /**
     * Sets one {@code Impersonate-Extra-<key>} attribute with one or more values.
     *
     * @param key extra key
     * @param values non-empty list of values
     * @return this builder
     */
    public Builder putExtra(String key, List<String> values) {
      Objects.requireNonNull(key, "key");
      Objects.requireNonNull(values, "values");
      if (values.isEmpty()) {
        throw new IllegalArgumentException("extra values must not be empty");
      }
      List<String> copy = new ArrayList<>(values.size());
      for (String v : values) {
        copy.add(Objects.requireNonNull(v, "extra value"));
      }
      this.extra.put(key, copy);
      return this;
    }

    /**
     * Builds the immutable {@link ClusterImpersonation}.
     *
     * @return impersonation configuration
     */
    public ClusterImpersonation build() {
      return new ClusterImpersonation(this);
    }
  }
}
