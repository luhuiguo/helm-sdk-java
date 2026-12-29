// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.internal;

import com.luhuiguo.helm.CancelToken;
import com.luhuiguo.helm.HelmErrorCode;
import com.luhuiguo.helm.HelmException;
import com.luhuiguo.helm.MutationOutcome;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.concurrent.atomic.AtomicLong;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Single unified JSON wire protocol engine for all Helm SDK operations. Zeroes serialized UTF-8
 * request byte arrays after every call and maps native error envelopes into typed {@link
 * HelmException} instances with safe structured diagnostics.
 */
public final class Protocol {
  static final ObjectMapper MAPPER = JsonMapper.builder().build();
  private static final AtomicLong CALL_IDS = new AtomicLong(1L);

  private Protocol() {}

  /**
   * Allocates a new Jackson {@link ObjectNode}.
   *
   * @return empty object node
   */
  public static ObjectNode objectNode() {
    return MAPPER.createObjectNode();
  }

  /**
   * Allocates a new Jackson {@link ArrayNode}.
   *
   * @return empty array node
   */
  public static ArrayNode arrayNode() {
    return MAPPER.createArrayNode();
  }

  /**
   * Executes one named protocol operation over {@code transport} and returns the validated {@code
   * result} JSON node.
   *
   * @param transport native transport
   * @param operation exact protocol operation name
   * @param request optional request object (may be {@code null} for zero-arg ops)
   * @param cancelToken optional cooperative cancellation token
   * @return validated {@code result} JSON node
   */
  public static JsonNode call(
      NativeTransport transport, String operation, ObjectNode request, CancelToken cancelToken) {
    Objects.requireNonNull(transport, "transport");
    Objects.requireNonNull(operation, "operation");

    long callId = CALL_IDS.getAndIncrement();
    ObjectNode envelope = MAPPER.createObjectNode();
    envelope.put("operation", operation);
    envelope.put("callId", callId);
    if (request != null) {
      envelope.set("request", request);
    }

    byte[] payload;
    try {
      payload = MAPPER.writeValueAsBytes(envelope);
    } catch (JacksonException ex) {
      throw new HelmException(
          HelmErrorCode.INVALID_REQUEST, "Failed to serialize Helm request JSON.", ex);
    }

    byte[] responseBytes;
    try {
      responseBytes = transport.call(payload, callId, cancelToken);
    } finally {
      // Zero transient request JSON containing potential secrets/tokens/keys/values.
      Arrays.fill(payload, (byte) 0);
    }
    return parseResponseEnvelope(responseBytes);
  }

  static JsonNode parseResponseEnvelope(byte[] responseBytes) {
    if (responseBytes == null || responseBytes.length == 0) {
      throw new HelmException(
          HelmErrorCode.PROTOCOL_ERROR, "Native bridge returned an empty response.");
    }
    JsonNode root;
    try {
      root = MAPPER.readTree(responseBytes);
    } catch (JacksonException ex) {
      throw new HelmException(
          HelmErrorCode.PROTOCOL_ERROR, "Native bridge returned malformed JSON.", ex);
    }
    if (root == null || !root.isObject() || !root.has("ok") || !root.get("ok").isBoolean()) {
      throw new HelmException(
          HelmErrorCode.PROTOCOL_ERROR, "Native response envelope is missing boolean ok field.");
    }
    if (root.get("ok").asBoolean()) {
      JsonNode result = root.get("result");
      if (result == null || result.isNull()) {
        throw new HelmException(
            HelmErrorCode.PROTOCOL_ERROR, "Native success response is missing result.");
      }
      return result;
    }
    throw decodeErrorEnvelope(root.get("error"));
  }

  private static HelmException decodeErrorEnvelope(JsonNode errorNode) {
    if (errorNode == null || !errorNode.isObject()) {
      throw new HelmException(
          HelmErrorCode.PROTOCOL_ERROR, "Native error response is missing error object.");
    }
    String rawCode = optionalText(errorNode, "code").orElse("INTERNAL_ERROR");
    String message = optionalText(errorNode, "message").orElse("Native Helm operation failed.");
    MutationOutcome outcome =
        optionalText(errorNode, "mutationOutcome").map(Protocol::parseMutationOutcome).orElse(null);
    int httpStatus = errorNode.path("httpStatus").asInt(0);
    String k8sReason = optionalText(errorNode, "k8sReason").orElse(null);
    Map<String, String> details = stringMap(errorNode.get("details"));
    return new HelmException(rawCode, message, outcome, httpStatus, k8sReason, details);
  }

  private static MutationOutcome parseMutationOutcome(String raw) {
    try {
      return MutationOutcome.valueOf(raw);
    } catch (IllegalArgumentException ex) {
      return null;
    }
  }

  static String requiredText(JsonNode node, String field) {
    JsonNode value = node.get(field);
    if (value == null || !value.isString()) {
      throw new HelmException(
          HelmErrorCode.PROTOCOL_ERROR, "Missing required string field: " + field);
    }
    return value.asString();
  }

  static Optional<String> optionalText(JsonNode node, String field) {
    JsonNode value = node.get(field);
    if (value == null || value.isNull()) {
      return Optional.empty();
    }
    if (!value.isString()) {
      throw new HelmException(HelmErrorCode.PROTOCOL_ERROR, "Expected string field: " + field);
    }
    String s = value.asString();
    return s.isEmpty() ? Optional.empty() : Optional.of(s);
  }

  static Optional<String> optionalPreservingEmptyText(JsonNode node, String field) {
    JsonNode value = node.get(field);
    if (value == null || value.isNull()) {
      return Optional.empty();
    }
    if (!value.isString()) {
      throw new HelmException(HelmErrorCode.PROTOCOL_ERROR, "Expected string field: " + field);
    }
    return Optional.of(value.asString());
  }

  static boolean optionalBoolean(JsonNode node, String field) {
    JsonNode value = node.get(field);
    if (value == null || value.isNull()) {
      return false;
    }
    return value.asBoolean();
  }

  static int requiredInt(JsonNode node, String field) {
    JsonNode value = node.get(field);
    if (value == null || !value.isIntegralNumber()) {
      throw new HelmException(
          HelmErrorCode.PROTOCOL_ERROR, "Missing required integer field: " + field);
    }
    return value.asInt();
  }

  static long requiredLong(JsonNode node, String field) {
    JsonNode value = node.get(field);
    if (value == null || !value.isIntegralNumber()) {
      throw new HelmException(
          HelmErrorCode.PROTOCOL_ERROR, "Missing required long field: " + field);
    }
    return value.asLong();
  }

  static OptionalInt optionalPositiveInt(JsonNode node, String field) {
    JsonNode value = node.get(field);
    if (value == null || value.isNull() || !value.isIntegralNumber()) {
      return OptionalInt.empty();
    }
    int v = value.asInt();
    return v > 0 ? OptionalInt.of(v) : OptionalInt.empty();
  }

  static OptionalLong optionalPositiveLong(JsonNode node, String field) {
    JsonNode value = node.get(field);
    if (value == null || value.isNull() || !value.isIntegralNumber()) {
      return OptionalLong.empty();
    }
    long v = value.asLong();
    return v > 0L ? OptionalLong.of(v) : OptionalLong.empty();
  }

  static Optional<Instant> optionalInstant(JsonNode node, String field) {
    return optionalText(node, field).map(Instant::parse);
  }

  static byte[] requiredBase64(JsonNode node, String field) {
    String encoded = requiredText(node, field);
    try {
      return Base64.getDecoder().decode(encoded);
    } catch (IllegalArgumentException ex) {
      throw new HelmException(
          HelmErrorCode.PROTOCOL_ERROR, "Invalid base64 payload in field: " + field, ex);
    }
  }

  static byte[] optionalBase64(JsonNode node, String field) {
    Optional<String> encoded = optionalText(node, field);
    if (encoded.isEmpty()) {
      return null;
    }
    try {
      return Base64.getDecoder().decode(encoded.get());
    } catch (IllegalArgumentException ex) {
      throw new HelmException(
          HelmErrorCode.PROTOCOL_ERROR, "Invalid base64 payload in field: " + field, ex);
    }
  }

  static List<String> stringList(JsonNode node) {
    if (node == null || node.isNull() || !node.isArray()) {
      return List.of();
    }
    List<String> out = new ArrayList<>(node.size());
    for (JsonNode item : node) {
      if (item.isString()) {
        out.add(item.asString());
      }
    }
    return List.copyOf(out);
  }

  static Map<String, String> stringMap(JsonNode node) {
    if (node == null || node.isNull() || !node.isObject()) {
      return Map.of();
    }
    Map<String, String> out = new LinkedHashMap<>();
    for (Map.Entry<String, JsonNode> entry : node.properties()) {
      if (entry.getValue() != null && entry.getValue().isString()) {
        out.put(entry.getKey(), entry.getValue().asString());
      }
    }
    return out.isEmpty() ? Map.of() : Collections.unmodifiableMap(out);
  }

  static Map<String, Object> genericMap(JsonNode node) {
    if (node == null || node.isNull() || !node.isObject()) {
      return Map.of();
    }
    Map<String, Object> out = new LinkedHashMap<>();
    for (Map.Entry<String, JsonNode> entry : node.properties()) {
      out.put(entry.getKey(), genericValue(entry.getValue()));
    }
    return Collections.unmodifiableMap(out);
  }

  /**
   * Serializes a validated values map to canonical JSON text.
   *
   * @param values structured values map
   * @return JSON object text
   */
  public static String encodeValuesMap(Map<String, Object> values) {
    try {
      return MAPPER.writeValueAsString(values);
    } catch (JacksonException ex) {
      throw new IllegalArgumentException("Values map contains non-JSON-serializable entries", ex);
    }
  }

  /**
   * Parses canonical JSON object text back into an unmodifiable map tree.
   *
   * @param valuesJson canonical JSON object text
   * @return unmodifiable map snapshot
   */
  public static Map<String, Object> decodeValuesMap(String valuesJson) {
    try {
      return genericMap(MAPPER.readTree(valuesJson));
    } catch (JacksonException ex) {
      throw new IllegalStateException("Failed to decode stored values JSON", ex);
    }
  }

  static JsonNode readTree(String json) {
    try {
      return MAPPER.readTree(json);
    } catch (JacksonException ex) {
      throw new IllegalStateException("Failed to parse stored JSON", ex);
    }
  }

  private static Object genericValue(JsonNode node) {
    if (node == null || node.isNull()) {
      return null;
    }
    if (node.isObject()) {
      return genericMap(node);
    }
    if (node.isArray()) {
      List<Object> list = new ArrayList<>(node.size());
      for (JsonNode child : node) {
        list.add(genericValue(child));
      }
      return Collections.unmodifiableList(list);
    }
    if (node.isString()) {
      return node.asString();
    }
    if (node.isBoolean()) {
      return node.asBoolean();
    }
    if (node.isIntegralNumber()) {
      long v = node.asLong();
      if (v >= Integer.MIN_VALUE && v <= Integer.MAX_VALUE) {
        return Integer.valueOf((int) v);
      }
      return Long.valueOf(v);
    }
    if (node.isFloatingPointNumber()) {
      return node.asDouble();
    }
    return node.asString();
  }

  static void putStringArray(ObjectNode parent, String field, Iterable<String> values) {
    ArrayNode arr = MAPPER.createArrayNode();
    for (String value : values) {
      arr.add(value);
    }
    if (!arr.isEmpty()) {
      parent.set(field, arr);
    }
  }

  static void putStringMap(ObjectNode parent, String field, Map<String, String> map) {
    if (map == null || map.isEmpty()) {
      return;
    }
    ObjectNode obj = MAPPER.createObjectNode();
    for (Map.Entry<String, String> e : map.entrySet()) {
      obj.put(e.getKey(), e.getValue());
    }
    parent.set(field, obj);
  }
}
