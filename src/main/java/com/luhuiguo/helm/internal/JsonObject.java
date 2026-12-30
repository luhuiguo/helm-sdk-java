// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.internal;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Ordered JSON object node for internal wire encoding and decoding. */
final class JsonObject implements JsonNode {
  private final LinkedHashMap<String, JsonNode> fields;

  JsonObject() {
    this.fields = new LinkedHashMap<>();
  }

  @Override
  public boolean isObject() {
    return true;
  }

  boolean isEmpty() {
    return fields.isEmpty();
  }

  @Override
  public int size() {
    return fields.size();
  }

  @Override
  public boolean has(String field) {
    return fields.containsKey(field);
  }

  @Override
  public JsonNode get(String field) {
    return fields.get(field);
  }

  @Override
  public Set<Map.Entry<String, JsonNode>> properties() {
    return Collections.unmodifiableSet(fields.entrySet());
  }

  JsonObject put(String field, String value) {
    Objects.requireNonNull(field, "field");
    fields.put(field, value == null ? JsonNode.NULL : new JsonNode.StringNode(value));
    return this;
  }

  JsonObject put(String field, boolean value) {
    Objects.requireNonNull(field, "field");
    fields.put(field, JsonNode.BooleanNode.of(value));
    return this;
  }

  JsonObject put(String field, int value) {
    Objects.requireNonNull(field, "field");
    fields.put(field, JsonNode.NumberNode.ofLong(value));
    return this;
  }

  JsonObject put(String field, long value) {
    Objects.requireNonNull(field, "field");
    fields.put(field, JsonNode.NumberNode.ofLong(value));
    return this;
  }

  JsonObject put(String field, float value) {
    Objects.requireNonNull(field, "field");
    fields.put(field, JsonNode.NumberNode.ofFloat(value));
    return this;
  }

  JsonObject put(String field, double value) {
    Objects.requireNonNull(field, "field");
    fields.put(field, JsonNode.NumberNode.ofDouble(value));
    return this;
  }

  JsonObject set(String field, JsonNode value) {
    Objects.requireNonNull(field, "field");
    fields.put(field, value == null ? JsonNode.NULL : value);
    return this;
  }
}
