// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm;

import com.luhuiguo.helm.internal.Protocol;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Immutable Helm values overrides supporting single or layered YAML documents, structured {@code
 * Map<String, Object>} trees, and Helm {@code --set}/{@code --set-string}/{@code --set-json}/{@code
 * --set-literal} expressions. Values may contain secrets and are redacted in {@link #toString()}.
 */
public final class ValuesInput {
  private static final ValuesInput EMPTY = builder().build();

  private final String[] yamlDocuments;
  private final String valuesJson;
  private final String[] set;
  private final String[] setString;
  private final String[] setJson;
  private final String[] setLiteral;

  private ValuesInput(Builder builder) {
    this.yamlDocuments = builder.yamlDocuments.toArray(String[]::new);
    this.valuesJson = builder.valuesJson;
    this.set = builder.set.toArray(String[]::new);
    this.setString = builder.setString.toArray(String[]::new);
    this.setJson = builder.setJson.toArray(String[]::new);
    this.setLiteral = builder.setLiteral.toArray(String[]::new);
  }

  /**
   * Returns an empty values input (use chart defaults).
   *
   * @return empty values input
   */
  public static ValuesInput empty() {
    return EMPTY;
  }

  /**
   * Creates a values input from a single YAML document string.
   *
   * @param yaml YAML mapping text (empty string for none)
   * @return values input
   */
  public static ValuesInput ofYaml(String yaml) {
    Objects.requireNonNull(yaml, "yaml");
    return yaml.isEmpty() ? EMPTY : builder().addYaml(yaml).build();
  }

  /**
   * Creates a values input from a structured Java map.
   *
   * @param values structured values map
   * @return values input
   */
  public static ValuesInput ofMap(Map<String, Object> values) {
    Objects.requireNonNull(values, "values");
    return values.isEmpty() ? EMPTY : builder().values(values).build();
  }

  /**
   * Creates a fluent builder for layered values and strvals overrides.
   *
   * @return values builder
   */
  public static Builder builder() {
    return new Builder();
  }

  /**
   * Ordered YAML documents merged left-to-right.
   *
   * @return immutable list of YAML strings
   */
  public List<String> yamlDocuments() {
    return List.of(yamlDocuments);
  }

  /**
   * Structured values map applied on top of YAML documents.
   *
   * @return unmodifiable map snapshot
   */
  public Map<String, Object> values() {
    return valuesJson == null ? Map.of() : Protocol.decodeValuesMap(valuesJson);
  }

  /**
   * Optional canonical JSON serialization of the structured values map.
   *
   * @return optional JSON object text
   */
  public Optional<String> valuesJson() {
    return Optional.ofNullable(valuesJson);
  }

  /**
   * Helm {@code --set} override expressions.
   *
   * @return immutable list of expressions
   */
  public List<String> overrides() {
    return List.of(set);
  }

  /**
   * Helm {@code --set-string} override expressions.
   *
   * @return immutable list of expressions
   */
  public List<String> stringOverrides() {
    return List.of(setString);
  }

  /**
   * Helm {@code --set-json} override expressions.
   *
   * @return immutable list of expressions
   */
  public List<String> jsonOverrides() {
    return List.of(setJson);
  }

  /**
   * Helm {@code --set-literal} override expressions.
   *
   * @return immutable list of expressions
   */
  public List<String> literalOverrides() {
    return List.of(setLiteral);
  }

  /**
   * Returns {@code true} if no values or overrides are present.
   *
   * @return whether empty
   */
  public boolean isEmpty() {
    return yamlDocuments.length == 0
        && valuesJson == null
        && set.length == 0
        && setString.length == 0
        && setJson.length == 0
        && setLiteral.length == 0;
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (!(obj instanceof ValuesInput other)) {
      return false;
    }
    return Arrays.equals(yamlDocuments, other.yamlDocuments)
        && Objects.equals(valuesJson, other.valuesJson)
        && Arrays.equals(set, other.set)
        && Arrays.equals(setString, other.setString)
        && Arrays.equals(setJson, other.setJson)
        && Arrays.equals(setLiteral, other.setLiteral);
  }

  @Override
  public int hashCode() {
    int h = Objects.hash(valuesJson);
    h = 31 * h + Arrays.hashCode(yamlDocuments);
    h = 31 * h + Arrays.hashCode(set);
    h = 31 * h + Arrays.hashCode(setString);
    h = 31 * h + Arrays.hashCode(setJson);
    return 31 * h + Arrays.hashCode(setLiteral);
  }

  @Override
  public String toString() {
    return "ValuesInput[yamlDocs="
        + yamlDocuments.length
        + ", hasMap="
        + (valuesJson != null)
        + ", overrides="
        + (set.length + setString.length + setJson.length + setLiteral.length)
        + ", content=<redacted>]";
  }

  private static Map<String, Object> validateMap(Map<String, Object> input) {
    Map<String, Object> copy = new LinkedHashMap<>();
    for (Map.Entry<String, Object> entry : input.entrySet()) {
      Objects.requireNonNull(entry.getKey(), "values map key");
      copy.put(entry.getKey(), validateValue(entry.getValue()));
    }
    return copy;
  }

  private static Object validateValue(Object value) {
    if (value instanceof Map<?, ?> map) {
      Map<String, Object> nested = new LinkedHashMap<>();
      for (Map.Entry<?, ?> entry : map.entrySet()) {
        if (!(entry.getKey() instanceof String key)) {
          throw new IllegalArgumentException("Nested values map keys must be strings");
        }
        nested.put(key, validateValue(entry.getValue()));
      }
      return nested;
    }
    if (value instanceof List<?> list) {
      List<Object> nested = new ArrayList<>(list.size());
      for (Object elem : list) {
        nested.add(validateValue(elem));
      }
      return nested;
    }
    return value;
  }

  /** Fluent builder for {@link ValuesInput}. */
  public static final class Builder {
    private final List<String> yamlDocuments = new ArrayList<>();
    private String valuesJson;
    private final List<String> set = new ArrayList<>();
    private final List<String> setString = new ArrayList<>();
    private final List<String> setJson = new ArrayList<>();
    private final List<String> setLiteral = new ArrayList<>();

    private Builder() {}

    /**
     * Appends a YAML values document (later documents override earlier ones).
     *
     * @param yaml YAML mapping text
     * @return this builder
     */
    public Builder addYaml(String yaml) {
      Objects.requireNonNull(yaml, "yaml");
      if (!yaml.isEmpty()) {
        yamlDocuments.add(yaml);
      }
      return this;
    }

    /**
     * Sets a structured Java values map applied on top of YAML documents.
     *
     * @param values structured values map
     * @return this builder
     */
    public Builder values(Map<String, Object> values) {
      Objects.requireNonNull(values, "values");
      this.valuesJson = values.isEmpty() ? null : Protocol.encodeValuesMap(validateMap(values));
      return this;
    }

    /**
     * Adds a Helm {@code --set} expression (e.g., {@code replicaCount=3}).
     *
     * @param expr strvals expression
     * @return this builder
     */
    public Builder set(String expr) {
      set.add(Objects.requireNonNull(expr, "expr"));
      return this;
    }

    /**
     * Adds a Helm {@code --set-string} expression.
     *
     * @param expr strvals string expression
     * @return this builder
     */
    public Builder setString(String expr) {
      setString.add(Objects.requireNonNull(expr, "expr"));
      return this;
    }

    /**
     * Adds a Helm {@code --set-json} expression.
     *
     * @param expr strvals JSON expression
     * @return this builder
     */
    public Builder setJson(String expr) {
      setJson.add(Objects.requireNonNull(expr, "expr"));
      return this;
    }

    /**
     * Adds a Helm {@code --set-literal} expression.
     *
     * @param expr strvals literal expression
     * @return this builder
     */
    public Builder setLiteral(String expr) {
      setLiteral.add(Objects.requireNonNull(expr, "expr"));
      return this;
    }

    /**
     * Builds the immutable {@link ValuesInput}.
     *
     * @return immutable values input
     */
    public ValuesInput build() {
      return new ValuesInput(this);
    }
  }
}
