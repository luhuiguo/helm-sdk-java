// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.internal;

import com.luhuiguo.helm.CancelToken;
import com.luhuiguo.helm.HelmErrorCode;
import com.luhuiguo.helm.HelmException;
import com.luhuiguo.helm.MutationOutcome;
import java.time.Instant;
import java.time.format.DateTimeParseException;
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

/**
 * Single unified JSON wire protocol engine for all Helm SDK operations. Zeroes serialized UTF-8
 * request byte arrays after every call and maps native error envelopes into typed {@link
 * HelmException} instances with safe structured diagnostics.
 */
public final class Protocol {
  private static final AtomicLong CALL_IDS = new AtomicLong(1L);

  private Protocol() {}

  static JsonObject objectNode() {
    return new JsonObject();
  }

  static JsonArray arrayNode() {
    return new JsonArray();
  }

  static JsonNode call(
      NativeTransport transport, String operation, JsonObject request, CancelToken cancelToken) {
    Objects.requireNonNull(transport, "transport");
    Objects.requireNonNull(operation, "operation");

    long callId = CALL_IDS.getAndIncrement();
    JsonObject envelope = new JsonObject();
    envelope.put("operation", operation);
    envelope.put("callId", callId);
    if (request != null) {
      envelope.set("request", request);
    }

    byte[] payload;
    try {
      payload = JsonCodec.writeUtf8Bytes(envelope);
    } catch (IllegalArgumentException ex) {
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
      root = JsonCodec.parseUtf8(responseBytes);
    } catch (JsonCodec.JsonParseException ex) {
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
    int httpStatus = safeInt(errorNode.path("httpStatus"), 0);
    String k8sReason = optionalText(errorNode, "k8sReason").orElse(null);
    Map<String, String> details = stringMap(errorNode.get("details"));
    return new HelmException(rawCode, message, outcome, httpStatus, k8sReason, details);
  }

  private static int safeInt(JsonNode node, int defaultValue) {
    if (node == null || node.isNull() || node.isMissing()) {
      return defaultValue;
    }
    try {
      return node.asInt(defaultValue);
    } catch (ArithmeticException ex) {
      return defaultValue;
    }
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
    if (value == null || !value.isIntegralNumber() || !value.fitsInLong()) {
      throw new HelmException(
          HelmErrorCode.PROTOCOL_ERROR, "Missing required integer field: " + field);
    }
    long v = value.asLong();
    if (v < Integer.MIN_VALUE || v > Integer.MAX_VALUE) {
      throw new HelmException(
          HelmErrorCode.PROTOCOL_ERROR, "Integer field out of 32-bit range: " + field);
    }
    return (int) v;
  }

  static long requiredLong(JsonNode node, String field) {
    JsonNode value = node.get(field);
    if (value == null || !value.isIntegralNumber() || !value.fitsInLong()) {
      throw new HelmException(
          HelmErrorCode.PROTOCOL_ERROR, "Missing required long field: " + field);
    }
    return value.asLong();
  }

  static OptionalInt optionalPositiveInt(JsonNode node, String field) {
    JsonNode value = node.get(field);
    if (value == null || value.isNull() || !value.isIntegralNumber() || !value.fitsInLong()) {
      return OptionalInt.empty();
    }
    long v = value.asLong();
    return v > 0L && v <= Integer.MAX_VALUE ? OptionalInt.of((int) v) : OptionalInt.empty();
  }

  static OptionalLong optionalPositiveLong(JsonNode node, String field) {
    JsonNode value = node.get(field);
    if (value == null || value.isNull() || !value.isIntegralNumber() || !value.fitsInLong()) {
      return OptionalLong.empty();
    }
    long v = value.asLong();
    return v > 0L ? OptionalLong.of(v) : OptionalLong.empty();
  }

  static Optional<Instant> optionalInstant(JsonNode node, String field) {
    return optionalText(node, field)
        .map(raw -> {
          try {
            return Instant.parse(raw);
          } catch (DateTimeParseException ex) {
            throw new HelmException(
                HelmErrorCode.PROTOCOL_ERROR, "Invalid timestamp in field: " + field, ex);
          }
        });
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
    Objects.requireNonNull(values, "values");
    return JsonCodec.writeGenericObject(values);
  }

  /**
   * Parses canonical JSON object text back into an unmodifiable map tree.
   *
   * @param valuesJson canonical JSON object text
   * @return unmodifiable map snapshot
   */
  public static Map<String, Object> decodeValuesMap(String valuesJson) {
    try {
      return genericMap(JsonCodec.parse(valuesJson));
    } catch (JsonCodec.JsonParseException ex) {
      throw new IllegalStateException("Failed to decode stored values JSON", ex);
    }
  }

  static JsonNode readTree(String json) {
    try {
      return JsonCodec.parse(json);
    } catch (JsonCodec.JsonParseException ex) {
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
      if (!node.fitsInLong()) {
        return node.asBigInteger();
      }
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

  static void putStringArray(JsonObject parent, String field, Iterable<String> values) {
    JsonArray arr = new JsonArray();
    for (String value : values) {
      arr.add(value);
    }
    if (!arr.isEmpty()) {
      parent.set(field, arr);
    }
  }

  static void putStringMap(JsonObject parent, String field, Map<String, String> map) {
    if (map == null || map.isEmpty()) {
      return;
    }
    JsonObject obj = new JsonObject();
    for (Map.Entry<String, String> e : map.entrySet()) {
      obj.put(e.getKey(), e.getValue());
    }
    parent.set(field, obj);
  }
}
