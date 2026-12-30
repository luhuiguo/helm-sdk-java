// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.internal;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;

/** Ordered JSON array node for internal wire encoding and decoding. */
final class JsonArray implements JsonNode {
  private final List<JsonNode> elements;

  JsonArray() {
    this.elements = new ArrayList<>();
  }

  @Override
  public boolean isArray() {
    return true;
  }

  boolean isEmpty() {
    return elements.isEmpty();
  }

  @Override
  public int size() {
    return elements.size();
  }

  JsonNode get(int index) {
    return elements.get(index);
  }

  JsonArray add(String value) {
    elements.add(value == null ? JsonNode.NULL : new JsonNode.StringNode(value));
    return this;
  }

  JsonArray add(JsonNode value) {
    elements.add(value == null ? JsonNode.NULL : value);
    return this;
  }

  @Override
  public Iterator<JsonNode> iterator() {
    return Collections.unmodifiableList(elements).iterator();
  }
}
