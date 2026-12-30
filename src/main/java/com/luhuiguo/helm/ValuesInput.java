// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm;

import com.luhuiguo.helm.internal.Protocol;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Immutable Helm values overrides supporting single or layered YAML documents, structured {@code
 * Map<String, Object>} trees, and Helm {@code --set-json}/{@code --set}/{@code --set-string}/{@code
 * --set-file}/{@code --set-literal} expressions merged in official Helm precedence order. Values
 * may contain secrets and are redacted in {@link #toString()}.
 */
public final class ValuesInput {
  private static final int MAX_VALUES_FILE_BYTES = 2 * 1024 * 1024;
  private static final int MAX_VALUES_NESTING_DEPTH = 128;
  private static final ValuesInput EMPTY = builder().build();

  private final String[] yamlDocuments;
  private final String valuesJson;
  private final String[] set;
  private final String[] setString;
  private final String[] setJson;
  private final String[] setFileKeys;
  private final String[] setFileContents;
  private final String[] setLiteral;

  private ValuesInput(Builder builder) {
    this.yamlDocuments = builder.yamlDocuments.toArray(String[]::new);
    this.valuesJson = builder.valuesJson;
    this.set = builder.set.toArray(String[]::new);
    this.setString = builder.setString.toArray(String[]::new);
    this.setJson = builder.setJson.toArray(String[]::new);
    this.setFileKeys = builder.setFileKeys.toArray(String[]::new);
    this.setFileContents = builder.setFileContents.toArray(String[]::new);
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
   * Creates a mutable {@link Builder} initialized with an independent copy of this input's YAML
   * documents, structured values map, and ordered override layers.
   *
   * @return pre-populated values builder
   */
  public Builder toBuilder() {
    return new Builder(this);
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
   * Helm {@code --set-file} key/content overrides read from disk (each up to 2 MiB UTF-8).
   *
   * @return unmodifiable insertion-ordered map of key to file text
   */
  public Map<String, String> fileOverrides() {
    if (setFileKeys.length == 0) {
      return Map.of();
    }
    Map<String, String> out = new LinkedHashMap<>(setFileKeys.length);
    for (int i = 0; i < setFileKeys.length; i++) {
      out.put(setFileKeys[i], setFileContents[i]);
    }
    return Collections.unmodifiableMap(out);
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
        && setFileKeys.length == 0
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
        && Arrays.equals(setFileKeys, other.setFileKeys)
        && Arrays.equals(setFileContents, other.setFileContents)
        && Arrays.equals(setLiteral, other.setLiteral);
  }

  @Override
  public int hashCode() {
    int h = Objects.hash(valuesJson);
    h = 31 * h + Arrays.hashCode(yamlDocuments);
    h = 31 * h + Arrays.hashCode(set);
    h = 31 * h + Arrays.hashCode(setString);
    h = 31 * h + Arrays.hashCode(setJson);
    h = 31 * h + Arrays.hashCode(setFileKeys);
    h = 31 * h + Arrays.hashCode(setFileContents);
    return 31 * h + Arrays.hashCode(setLiteral);
  }

  @Override
  public String toString() {
    return "ValuesInput[yamlDocs="
        + yamlDocuments.length
        + ", hasMap="
        + (valuesJson != null)
        + ", overrides="
        + (set.length + setString.length + setJson.length + setFileKeys.length + setLiteral.length)
        + ", content=<redacted>]";
  }

  private static Map<String, Object> validateMap(Map<String, Object> input) {
    IdentityHashMap<Object, Boolean> visiting = new IdentityHashMap<>();
    return validateMap(input, 0, visiting);
  }

  private static Map<String, Object> validateMap(
      Map<?, ?> input, int depth, IdentityHashMap<Object, Boolean> visiting) {
    if (depth > MAX_VALUES_NESTING_DEPTH) {
      throw new IllegalArgumentException(
          "Values map nesting exceeds maximum depth " + MAX_VALUES_NESTING_DEPTH);
    }
    if (visiting.put(input, Boolean.TRUE) != null) {
      throw new IllegalArgumentException("Values map contains cyclic reference");
    }
    try {
      Map<String, Object> copy = new LinkedHashMap<>();
      for (Map.Entry<?, ?> entry : input.entrySet()) {
        Object rawKey = entry.getKey();
        if (depth == 0) {
          Objects.requireNonNull(rawKey, "values map key");
        }
        if (!(rawKey instanceof String key)) {
          throw new IllegalArgumentException("Nested values map keys must be strings");
        }
        copy.put(key, validateValue(entry.getValue(), depth + 1, visiting));
      }
      return copy;
    } finally {
      visiting.remove(input);
    }
  }

  private static Object validateValue(
      Object value, int depth, IdentityHashMap<Object, Boolean> visiting) {
    if (depth > MAX_VALUES_NESTING_DEPTH) {
      throw new IllegalArgumentException(
          "Values nesting exceeds maximum depth " + MAX_VALUES_NESTING_DEPTH);
    }
    if (value instanceof Map<?, ?> map) {
      return validateMap(map, depth, visiting);
    }
    if (value instanceof Iterable<?> iterable) {
      if (visiting.put(iterable, Boolean.TRUE) != null) {
        throw new IllegalArgumentException("Values map contains cyclic reference");
      }
      try {
        List<Object> nested = new ArrayList<>();
        for (Object elem : iterable) {
          nested.add(validateValue(elem, depth + 1, visiting));
        }
        return nested;
      } finally {
        visiting.remove(iterable);
      }
    }
    if (value != null && value.getClass().isArray()) {
      if (value instanceof byte[] || value instanceof char[]) {
        return value;
      }
      if (value.getClass().getComponentType().isPrimitive()) {
        return value;
      }
      if (visiting.put(value, Boolean.TRUE) != null) {
        throw new IllegalArgumentException("Values map contains cyclic reference");
      }
      try {
        Object[] arr = (Object[]) value;
        List<Object> nested = new ArrayList<>(arr.length);
        for (Object elem : arr) {
          nested.add(validateValue(elem, depth + 1, visiting));
        }
        return nested;
      } finally {
        visiting.remove(value);
      }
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
    private final List<String> setFileKeys = new ArrayList<>();
    private final List<String> setFileContents = new ArrayList<>();
    private final List<String> setLiteral = new ArrayList<>();

    private Builder() {}

    private Builder(ValuesInput source) {
      Collections.addAll(this.yamlDocuments, source.yamlDocuments);
      this.valuesJson = source.valuesJson;
      Collections.addAll(this.set, source.set);
      Collections.addAll(this.setString, source.setString);
      Collections.addAll(this.setJson, source.setJson);
      Collections.addAll(this.setFileKeys, source.setFileKeys);
      Collections.addAll(this.setFileContents, source.setFileContents);
      Collections.addAll(this.setLiteral, source.setLiteral);
    }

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
     * Reads a bounded UTF-8 YAML values file (up to 2 MiB) from disk and appends it as a values
     * layer (equivalent to {@code helm -f <file>}).
     *
     * @param yamlFile path to a regular UTF-8 YAML file
     * @return this builder
     * @throws IllegalArgumentException if the file does not exist, is not a regular file, exceeds 2
     *     MiB, or contains invalid UTF-8
     * @throws UncheckedIOException if reading the file fails
     */
    public Builder addYamlFile(Path yamlFile) {
      String text = readBoundedUtf8File(yamlFile, "yamlFile");
      return addYaml(text);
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
     * Adds a typed Helm {@code --set} override affecting only the specified {@code key}. Special
     * strvals characters ({@code \}, {@code ,}, {@code &#123;}, {@code &#125;}) in the value are
     * escaped so one call never injects additional keys. Use the single-argument {@link
     * #set(String)} overload when passing raw Helm strvals expressions.
     *
     * @param key values key path (must not be blank or contain {@code =}, {@code ,}, or NUL)
     * @param value override value (converted via {@link String#valueOf(Object)})
     * @return this builder
     */
    public Builder set(String key, Object value) {
      String k = validateStrvalsKey(key);
      Objects.requireNonNull(value, "value");
      set.add(k + "=" + escapeStrvalsScalar(String.valueOf(value)));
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
     * Adds a Helm {@code --set-string} override affecting only the specified {@code key}. Special
     * strvals characters ({@code \}, {@code ,}, {@code &#123;}, {@code &#125;}) are escaped so the
     * exact string value is preserved without splitting into additional keys.
     *
     * @param key values key path (must not be blank or contain {@code =}, {@code ,}, or NUL)
     * @param value string value
     * @return this builder
     */
    public Builder setString(String key, String value) {
      String k = validateStrvalsKey(key);
      Objects.requireNonNull(value, "value");
      setString.add(k + "=" + escapeStrvalsScalar(value));
      return this;
    }

    /**
     * Adds a Helm {@code --set-json} expression (supports both {@code key=jsonValue} and root JSON
     * objects {@code {"key": ...}}).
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
     * Adds a Helm {@code --set-literal} override for a key and verbatim string value.
     *
     * @param key values key path (must not be blank or contain {@code =} or NUL)
     * @param value verbatim literal string value
     * @return this builder
     */
    public Builder setLiteral(String key, String value) {
      String k = validateOverrideKey(key);
      Objects.requireNonNull(value, "value");
      setLiteral.add(k + "=" + value);
      return this;
    }

    /**
     * Reads a bounded UTF-8 file (up to 2 MiB) from disk and sets its verbatim text content as a
     * file value override at {@code key} (equivalent to {@code helm --set-file key=path}).
     *
     * @param key values key path (must not be blank or contain {@code =} or NUL)
     * @param file path to a regular UTF-8 file
     * @return this builder
     * @throws IllegalArgumentException if the key is invalid or the file is missing, non-regular,
     *     exceeds 2 MiB, or contains invalid UTF-8
     * @throws UncheckedIOException if reading the file fails
     */
    public Builder setFile(String key, Path file) {
      String k = validateOverrideKey(key);
      String content = readBoundedUtf8File(file, "file");
      setFileKeys.add(k);
      setFileContents.add(content);
      return this;
    }

    private static String validateStrvalsKey(String key) {
      String k = validateOverrideKey(key);
      if (k.indexOf(',') >= 0) {
        throw new IllegalArgumentException(
            "Override key must not contain ',' for two-argument set/setString");
      }
      return k;
    }

    private static String validateOverrideKey(String key) {
      Objects.requireNonNull(key, "key");
      if (key.isBlank() || key.indexOf('=') >= 0 || key.indexOf('\0') >= 0) {
        throw new IllegalArgumentException(
            "Override key must not be blank or contain '=' or NUL characters");
      }
      return key;
    }

    private static String escapeStrvalsScalar(String value) {
      StringBuilder sb = new StringBuilder(value.length());
      for (int i = 0; i < value.length(); i++) {
        char c = value.charAt(i);
        if (c == '\\' || c == ',' || c == '{' || c == '}') {
          sb.append('\\');
        }
        sb.append(c);
      }
      return sb.toString();
    }

    private static String readBoundedUtf8File(Path path, String field) {
      Objects.requireNonNull(path, field);
      if (!Files.isRegularFile(path)) {
        throw new IllegalArgumentException(field + " must be an existing regular file");
      }
      try {
        long size = Files.size(path);
        if (size > MAX_VALUES_FILE_BYTES) {
          throw new IllegalArgumentException(
              field + " exceeds maximum allowed size of " + MAX_VALUES_FILE_BYTES + " bytes");
        }
        byte[] raw = Files.readAllBytes(path);
        if (raw.length > MAX_VALUES_FILE_BYTES) {
          throw new IllegalArgumentException(
              field + " exceeds maximum allowed size of " + MAX_VALUES_FILE_BYTES + " bytes");
        }
        return StandardCharsets.UTF_8
            .newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(raw))
            .toString();
      } catch (CharacterCodingException ex) {
        throw new IllegalArgumentException(field + " is not valid UTF-8 text", ex);
      } catch (IOException ex) {
        throw new UncheckedIOException("Failed to read " + field, ex);
      }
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
