// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.internal;

import java.lang.reflect.Array;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.DoubleAccumulator;
import java.util.concurrent.atomic.DoubleAdder;
import java.util.concurrent.atomic.LongAccumulator;
import java.util.concurrent.atomic.LongAdder;

/**
 * Strict, zero-dependency RFC 8259 JSON parser and serializer for the internal FFM wire protocol.
 *
 * <p>Enforces strict UTF-8 decoding, bounded nesting depth ({@value #MAX_DEPTH}), exact RFC 8259
 * number and string escape syntax (including UTF-16 surrogate pair validation), single root value
 * termination, and finite numeric encoding.
 */
final class JsonCodec {
  static final int MAX_DEPTH = 128;
  private static final char[] HEX = "0123456789abcdef".toCharArray();

  private JsonCodec() {}

  /** Thrown when JSON input violates RFC 8259 or depth/UTF-8 safety constraints. */
  static final class JsonParseException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    JsonParseException(String message) {
      super(message);
    }

    JsonParseException(String message, Throwable cause) {
      super(message, cause);
    }
  }

  static JsonNode parseUtf8(byte[] utf8) {
    if (utf8 == null || utf8.length == 0) {
      throw new JsonParseException("Empty JSON input");
    }
    String text = decodeStrictUtf8(utf8);
    return parse(text);
  }

  static JsonNode parse(String text) {
    if (text == null || text.isEmpty()) {
      throw new JsonParseException("Empty JSON text");
    }
    Parser parser = new Parser(text);
    JsonNode value = parser.parseRoot();
    return value;
  }

  static byte[] writeUtf8Bytes(JsonNode node) {
    StringBuilder sb = new StringBuilder(256);
    char[] chars = null;
    try {
      writeNode(sb, node, 0);
      // Encode directly from a temporary char[] so sensitive payload text can be zeroed.
      chars = new char[sb.length()];
      sb.getChars(0, chars.length, chars, 0);
      scrubBuilder(sb);
      ByteBuffer encoded =
          StandardCharsets.UTF_8
              .newEncoder()
              .onMalformedInput(CodingErrorAction.REPORT)
              .onUnmappableCharacter(CodingErrorAction.REPORT)
              .encode(CharBuffer.wrap(chars));
      byte[] out = new byte[encoded.remaining()];
      encoded.get(out);
      if (encoded.hasArray()) {
        Arrays.fill(encoded.array(), (byte) 0);
      }
      return out;
    } catch (CharacterCodingException ex) {
      throw new IllegalArgumentException("Request contains unpaired UTF-16 surrogates", ex);
    } finally {
      scrubBuilder(sb);
      if (chars != null) {
        Arrays.fill(chars, '\0');
      }
    }
  }

  private static void scrubBuilder(StringBuilder sb) {
    for (int i = 0; i < sb.length(); i++) {
      sb.setCharAt(i, '\0');
    }
    sb.setLength(0);
  }

  static String writeString(JsonNode node) {
    StringBuilder sb = new StringBuilder(128);
    writeNode(sb, node, 0);
    return sb.toString();
  }

  static String writeGenericObject(Map<String, Object> values) {
    StringBuilder sb = new StringBuilder(128);
    IdentityHashMap<Object, Boolean> visiting = new IdentityHashMap<>();
    writeGenericMap(sb, values, 0, visiting);
    return sb.toString();
  }

  private static String decodeStrictUtf8(byte[] utf8) {
    CharsetDecoder decoder =
        StandardCharsets.UTF_8
            .newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT);
    try {
      return decoder.decode(ByteBuffer.wrap(utf8)).toString();
    } catch (CharacterCodingException ex) {
      throw new JsonParseException("Invalid UTF-8 byte sequence in JSON", ex);
    }
  }

  // --- Serialization ---

  private static void writeNode(StringBuilder sb, JsonNode node, int depth) {
    if (depth > MAX_DEPTH) {
      throw new IllegalArgumentException("JSON nesting exceeds maximum depth " + MAX_DEPTH);
    }
    if (node == null || node.isNull()) {
      sb.append("null");
      return;
    }
    if (node instanceof JsonNode.BooleanNode b) {
      sb.append(b.asBoolean() ? "true" : "false");
      return;
    }
    if (node instanceof JsonNode.StringNode s) {
      writeString(sb, s.asString());
      return;
    }
    if (node instanceof JsonNode.NumberNode n) {
      sb.append(n.rawLexeme());
      return;
    }
    if (node instanceof JsonObject obj) {
      writeJsonObject(sb, obj, depth + 1);
      return;
    }
    if (node instanceof JsonArray arr) {
      writeJsonArray(sb, arr, depth + 1);
      return;
    }
    throw new IllegalArgumentException("Unsupported JSON node type: " + node.getClass().getName());
  }

  private static void writeJsonObject(StringBuilder sb, JsonObject obj, int depth) {
    sb.append('{');
    boolean first = true;
    for (Map.Entry<String, JsonNode> entry : obj.properties()) {
      if (!first) {
        sb.append(',');
      }
      first = false;
      writeString(sb, entry.getKey());
      sb.append(':');
      writeNode(sb, entry.getValue(), depth);
    }
    sb.append('}');
  }

  private static void writeJsonArray(StringBuilder sb, JsonArray arr, int depth) {
    sb.append('[');
    boolean first = true;
    for (JsonNode elem : arr) {
      if (!first) {
        sb.append(',');
      }
      first = false;
      writeNode(sb, elem, depth);
    }
    sb.append(']');
  }

  private static void writeGenericMap(
      StringBuilder sb, Map<?, ?> map, int depth, IdentityHashMap<Object, Boolean> visiting) {
    if (depth > MAX_DEPTH) {
      throw new IllegalArgumentException("Values map nesting exceeds maximum depth " + MAX_DEPTH);
    }
    if (visiting.put(map, Boolean.TRUE) != null) {
      throw new IllegalArgumentException("Values map contains cyclic reference");
    }
    try {
      sb.append('{');
      boolean first = true;
      for (Map.Entry<?, ?> entry : map.entrySet()) {
        if (!(entry.getKey() instanceof String key)) {
          throw new IllegalArgumentException("Values map keys must be strings");
        }
        if (!first) {
          sb.append(',');
        }
        first = false;
        writeString(sb, key);
        sb.append(':');
        writeGenericValue(sb, entry.getValue(), depth + 1, visiting);
      }
      sb.append('}');
    } finally {
      visiting.remove(map);
    }
  }

  private static void writeGenericValue(
      StringBuilder sb, Object value, int depth, IdentityHashMap<Object, Boolean> visiting) {
    if (depth > MAX_DEPTH) {
      throw new IllegalArgumentException("Values nesting exceeds maximum depth " + MAX_DEPTH);
    }
    if (value == null) {
      sb.append("null");
    } else if (value instanceof CharSequence cs) {
      writeString(sb, cs.toString());
    } else if (value instanceof Character ch) {
      if (Character.isSurrogate(ch)) {
        throw new IllegalArgumentException("Values map contains unpaired UTF-16 surrogate");
      }
      writeString(sb, String.valueOf(ch));
    } else if (value instanceof Boolean b) {
      sb.append(b ? "true" : "false");
    } else if (value instanceof AtomicBoolean ab) {
      sb.append(ab.get() ? "true" : "false");
    } else if (value instanceof Number n) {
      writeGenericNumber(sb, n);
    } else if (value instanceof byte[] bytes) {
      writeString(sb, Base64.getEncoder().encodeToString(bytes));
    } else if (value instanceof char[] chars) {
      writeString(sb, new String(chars));
    } else if (value instanceof Map<?, ?> m) {
      writeGenericMap(sb, m, depth, visiting);
    } else if (value instanceof Iterable<?> it) {
      writeGenericIterable(sb, it, depth, visiting);
    } else if (value.getClass().isArray()) {
      writeGenericArray(sb, value, depth, visiting);
    } else {
      throw new IllegalArgumentException(
          "Values map contains non-JSON-serializable type: " + value.getClass().getName());
    }
  }

  private static void writeGenericIterable(
      StringBuilder sb, Iterable<?> it, int depth, IdentityHashMap<Object, Boolean> visiting) {
    if (visiting.put(it, Boolean.TRUE) != null) {
      throw new IllegalArgumentException("Values map contains cyclic reference");
    }
    try {
      sb.append('[');
      boolean first = true;
      for (Object elem : it) {
        if (!first) {
          sb.append(',');
        }
        first = false;
        writeGenericValue(sb, elem, depth + 1, visiting);
      }
      sb.append(']');
    } finally {
      visiting.remove(it);
    }
  }

  private static void writeGenericArray(
      StringBuilder sb, Object array, int depth, IdentityHashMap<Object, Boolean> visiting) {
    boolean trackCycle = !array.getClass().getComponentType().isPrimitive();
    if (trackCycle && visiting.put(array, Boolean.TRUE) != null) {
      throw new IllegalArgumentException("Values map contains cyclic reference");
    }
    try {
      sb.append('[');
      int len = Array.getLength(array);
      for (int i = 0; i < len; i++) {
        if (i > 0) {
          sb.append(',');
        }
        writeGenericValue(sb, Array.get(array, i), depth + 1, visiting);
      }
      sb.append(']');
    } finally {
      if (trackCycle) {
        visiting.remove(array);
      }
    }
  }

  private static void writeGenericNumber(StringBuilder sb, Number n) {
    if (n instanceof Byte
        || n instanceof Short
        || n instanceof Integer
        || n instanceof Long
        || n instanceof AtomicInteger
        || n instanceof AtomicLong
        || n instanceof LongAdder
        || n instanceof LongAccumulator) {
      sb.append(n.longValue());
      return;
    }
    if (n instanceof BigInteger bi) {
      sb.append(bi.toString());
      return;
    }
    if (n instanceof BigDecimal bd) {
      sb.append(bd.toString());
      return;
    }
    if (n instanceof Float f) {
      if (!Float.isFinite(f)) {
        throw new IllegalArgumentException("JSON numbers must be finite (NaN/Infinity disallowed)");
      }
      sb.append(f.floatValue());
      return;
    }
    if (n instanceof Double || n instanceof DoubleAdder || n instanceof DoubleAccumulator) {
      double d = n.doubleValue();
      if (!Double.isFinite(d)) {
        throw new IllegalArgumentException("JSON numbers must be finite (NaN/Infinity disallowed)");
      }
      sb.append(d);
      return;
    }
    throw new IllegalArgumentException(
        "Unsupported Number type in values map (cannot guarantee exact JSON encoding): "
            + n.getClass().getName());
  }

  private static void writeString(StringBuilder sb, String s) {
    sb.append('"');
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      if (Character.isHighSurrogate(c)) {
        if (i + 1 >= s.length() || !Character.isLowSurrogate(s.charAt(i + 1))) {
          throw new IllegalArgumentException("String contains unpaired high UTF-16 surrogate");
        }
        sb.append(c).append(s.charAt(++i));
      } else if (Character.isLowSurrogate(c)) {
        throw new IllegalArgumentException("String contains unpaired low UTF-16 surrogate");
      } else {
        appendEscapedChar(sb, c);
      }
    }
    sb.append('"');
  }

  private static void appendEscapedChar(StringBuilder sb, char c) {
    switch (c) {
      case '"' -> sb.append("\\\"");
      case '\\' -> sb.append("\\\\");
      case '\b' -> sb.append("\\b");
      case '\f' -> sb.append("\\f");
      case '\n' -> sb.append("\\n");
      case '\r' -> sb.append("\\r");
      case '\t' -> sb.append("\\t");
      default -> {
        if (c < 0x20) {
          sb.append("\\u00").append(HEX[(c >>> 4) & 0xF]).append(HEX[c & 0xF]);
        } else {
          sb.append(c);
        }
      }
    }
  }

  // --- Strict RFC 8259 Parser ---

  private static final class Parser {
    private final String text;
    private final int len;
    private int pos;

    private Parser(String text) {
      this.text = text;
      this.len = text.length();
    }

    private JsonNode parseRoot() {
      skipWhitespace();
      JsonNode root = parseValue(0);
      skipWhitespace();
      if (pos != len) {
        throw new JsonParseException("Unexpected trailing JSON tokens at index " + pos);
      }
      return root;
    }

    private JsonNode parseValue(int depth) {
      if (depth > MAX_DEPTH) {
        throw new JsonParseException("JSON nesting exceeds maximum depth " + MAX_DEPTH);
      }
      if (pos >= len) {
        throw new JsonParseException("Unexpected end of JSON input");
      }
      char c = text.charAt(pos);
      return switch (c) {
        case '{' -> parseObject(depth + 1);
        case '[' -> parseArray(depth + 1);
        case '"' -> new JsonNode.StringNode(parseString());
        case 't' -> parseLiteral("true", JsonNode.BooleanNode.TRUE);
        case 'f' -> parseLiteral("false", JsonNode.BooleanNode.FALSE);
        case 'n' -> parseLiteral("null", JsonNode.NULL);
        default -> {
          if (c == '-' || (c >= '0' && c <= '9')) {
            yield parseNumber();
          }
          throw new JsonParseException("Unexpected character '" + c + "' at index " + pos);
        }
      };
    }

    private JsonObject parseObject(int depth) {
      pos++; // '{'
      JsonObject obj = new JsonObject();
      skipWhitespace();
      if (pos < len && text.charAt(pos) == '}') {
        pos++;
        return obj;
      }
      while (true) {
        skipWhitespace();
        if (pos >= len || text.charAt(pos) != '"') {
          throw new JsonParseException("Expected object key string at index " + pos);
        }
        String key = parseString();
        skipWhitespace();
        if (pos >= len || text.charAt(pos) != ':') {
          throw new JsonParseException("Expected ':' after object key at index " + pos);
        }
        pos++;
        skipWhitespace();
        obj.set(key, parseValue(depth));
        skipWhitespace();
        if (pos >= len) {
          throw new JsonParseException("Unterminated JSON object");
        }
        char sep = text.charAt(pos++);
        if (sep == '}') {
          return obj;
        }
        if (sep != ',') {
          throw new JsonParseException("Expected ',' or '}' in JSON object at index " + (pos - 1));
        }
      }
    }

    private JsonArray parseArray(int depth) {
      pos++; // '['
      JsonArray arr = new JsonArray();
      skipWhitespace();
      if (pos < len && text.charAt(pos) == ']') {
        pos++;
        return arr;
      }
      while (true) {
        skipWhitespace();
        arr.add(parseValue(depth));
        skipWhitespace();
        if (pos >= len) {
          throw new JsonParseException("Unterminated JSON array");
        }
        char sep = text.charAt(pos++);
        if (sep == ']') {
          return arr;
        }
        if (sep != ',') {
          throw new JsonParseException("Expected ',' or ']' in JSON array at index " + (pos - 1));
        }
      }
    }

    private String parseString() {
      pos++; // opening '"'
      int start = pos;
      // Fast path when no escapes or surrogates appear.
      while (pos < len) {
        char c = text.charAt(pos);
        if (c == '"') {
          String s = text.substring(start, pos);
          pos++;
          return s;
        }
        if (c == '\\' || c < 0x20 || Character.isSurrogate(c)) {
          break;
        }
        pos++;
      }
      StringBuilder sb = new StringBuilder(Math.max(16, pos - start + 16));
      sb.append(text, start, pos);
      return parseStringSlow(sb);
    }

    private String parseStringSlow(StringBuilder sb) {
      while (pos < len) {
        char c = text.charAt(pos++);
        if (c == '"') {
          return sb.toString();
        }
        if (c < 0x20) {
          throw new JsonParseException("Unescaped control character in JSON string");
        }
        if (c == '\\') {
          parseEscape(sb);
        } else if (Character.isHighSurrogate(c)) {
          if (pos >= len || !Character.isLowSurrogate(text.charAt(pos))) {
            throw new JsonParseException("Unpaired high surrogate in JSON string");
          }
          sb.append(c).append(text.charAt(pos++));
        } else if (Character.isLowSurrogate(c)) {
          throw new JsonParseException("Unpaired low surrogate in JSON string");
        } else {
          sb.append(c);
        }
      }
      throw new JsonParseException("Unterminated JSON string");
    }

    private void parseEscape(StringBuilder sb) {
      if (pos >= len) {
        throw new JsonParseException("Unterminated escape sequence in JSON string");
      }
      char esc = text.charAt(pos++);
      switch (esc) {
        case '"' -> sb.append('"');
        case '\\' -> sb.append('\\');
        case '/' -> sb.append('/');
        case 'b' -> sb.append('\b');
        case 'f' -> sb.append('\f');
        case 'n' -> sb.append('\n');
        case 'r' -> sb.append('\r');
        case 't' -> sb.append('\t');
        case 'u' -> parseUnicodeEscape(sb);
        default -> throw new JsonParseException("Invalid escape character '\\" + esc + "'");
      }
    }

    private void parseUnicodeEscape(StringBuilder sb) {
      char first = readHex4();
      if (Character.isHighSurrogate(first)) {
        if (pos + 6 > len || text.charAt(pos) != '\\' || text.charAt(pos + 1) != 'u') {
          throw new JsonParseException("Unpaired high surrogate escape in JSON string");
        }
        pos += 2;
        char second = readHex4();
        if (!Character.isLowSurrogate(second)) {
          throw new JsonParseException("Invalid low surrogate escape in JSON string");
        }
        sb.append(first).append(second);
      } else if (Character.isLowSurrogate(first)) {
        throw new JsonParseException("Unpaired low surrogate escape in JSON string");
      } else {
        sb.append(first);
      }
    }

    private char readHex4() {
      if (pos + 4 > len) {
        throw new JsonParseException("Truncated \\uXXXX escape in JSON string");
      }
      int code = 0;
      for (int i = 0; i < 4; i++) {
        int d = asciiHexDigit(text.charAt(pos++));
        if (d < 0) {
          throw new JsonParseException("Invalid hex digit in \\uXXXX escape");
        }
        code = (code << 4) | d;
      }
      return (char) code;
    }

    private static int asciiHexDigit(char c) {
      if (c >= '0' && c <= '9') {
        return c - '0';
      }
      if (c >= 'a' && c <= 'f') {
        return c - 'a' + 10;
      }
      if (c >= 'A' && c <= 'F') {
        return c - 'A' + 10;
      }
      return -1;
    }

    private JsonNode parseNumber() {
      int start = pos;
      if (text.charAt(pos) == '-') {
        pos++;
        if (pos >= len) {
          throw new JsonParseException("Truncated negative number");
        }
      }
      parseIntegerDigits();
      boolean integral = true;
      if (pos < len && text.charAt(pos) == '.') {
        integral = false;
        pos++;
        requireDigits("Expected fraction digit");
      }
      if (pos < len && (text.charAt(pos) == 'e' || text.charAt(pos) == 'E')) {
        integral = false;
        pos++;
        if (pos < len && (text.charAt(pos) == '+' || text.charAt(pos) == '-')) {
          pos++;
        }
        requireDigits("Expected exponent digit");
      }
      String raw = text.substring(start, pos);
      try {
        return JsonNode.NumberNode.fromLexeme(raw, integral);
      } catch (IllegalArgumentException ex) {
        throw new JsonParseException("Invalid JSON number: " + raw, ex);
      }
    }

    private void parseIntegerDigits() {
      char first = text.charAt(pos);
      if (first == '0') {
        pos++;
        if (pos < len && text.charAt(pos) >= '0' && text.charAt(pos) <= '9') {
          throw new JsonParseException("Leading zeros are not permitted in JSON numbers");
        }
      } else if (first >= '1' && first <= '9') {
        pos++;
        while (pos < len && text.charAt(pos) >= '0' && text.charAt(pos) <= '9') {
          pos++;
        }
      } else {
        throw new JsonParseException("Invalid JSON number start at index " + pos);
      }
    }

    private void requireDigits(String errMsg) {
      int digitStart = pos;
      while (pos < len && text.charAt(pos) >= '0' && text.charAt(pos) <= '9') {
        pos++;
      }
      if (pos == digitStart) {
        throw new JsonParseException(errMsg + " at index " + pos);
      }
    }

    private JsonNode parseLiteral(String literal, JsonNode result) {
      if (!text.regionMatches(pos, literal, 0, literal.length())) {
        throw new JsonParseException("Invalid JSON literal at index " + pos);
      }
      pos += literal.length();
      return result;
    }

    private void skipWhitespace() {
      while (pos < len) {
        char c = text.charAt(pos);
        if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
          pos++;
        } else {
          break;
        }
      }
    }
  }
}
