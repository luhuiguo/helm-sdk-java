// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.internal;

import java.math.BigInteger;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Minimal internal RFC 8259 JSON tree node used exclusively by the FFM wire protocol layer. Avoids
 * external JSON dependencies and shading overhead in the published core JAR.
 */
interface JsonNode extends Iterable<JsonNode> {

  JsonNode MISSING = new MissingNode();
  JsonNode NULL = new NullNode();

  default boolean isObject() {
    return false;
  }

  default boolean isArray() {
    return false;
  }

  default boolean isString() {
    return false;
  }

  default boolean isBoolean() {
    return false;
  }

  default boolean isNull() {
    return false;
  }

  default boolean isMissing() {
    return false;
  }

  default boolean isIntegralNumber() {
    return false;
  }

  default boolean isFloatingPointNumber() {
    return false;
  }

  default String asString() {
    throw new IllegalStateException("JSON node is not a string");
  }

  default boolean asBoolean() {
    return false;
  }

  default int asInt() {
    return asInt(0);
  }

  default int asInt(int defaultValue) {
    return defaultValue;
  }

  default long asLong() {
    return asLong(0L);
  }

  default long asLong(long defaultValue) {
    return defaultValue;
  }

  default double asDouble() {
    throw new IllegalStateException("JSON node is not a number");
  }

  default BigInteger asBigInteger() {
    throw new IllegalStateException("JSON node is not an integral number");
  }

  default boolean fitsInLong() {
    return false;
  }

  default JsonNode get(String field) {
    return null;
  }

  default JsonNode path(String field) {
    JsonNode v = get(field);
    return v == null ? MISSING : v;
  }

  default boolean has(String field) {
    return false;
  }

  default boolean hasNonNull(String field) {
    JsonNode v = get(field);
    return v != null && !v.isNull();
  }

  default int size() {
    return 0;
  }

  default Set<Map.Entry<String, JsonNode>> properties() {
    return Set.of();
  }

  @Override
  default Iterator<JsonNode> iterator() {
    return List.<JsonNode>of().iterator();
  }

  /** Sentinel node returned by {@link #path(String)} when a field is absent. */
  final class MissingNode implements JsonNode {
    @Override
    public boolean isMissing() {
      return true;
    }
  }

  /** JSON {@code null} singleton node. */
  final class NullNode implements JsonNode {
    @Override
    public boolean isNull() {
      return true;
    }
  }

  /** JSON boolean node. */
  final class BooleanNode implements JsonNode {
    static final BooleanNode TRUE = new BooleanNode(true);
    static final BooleanNode FALSE = new BooleanNode(false);

    private final boolean value;

    private BooleanNode(boolean value) {
      this.value = value;
    }

    static BooleanNode of(boolean value) {
      return value ? TRUE : FALSE;
    }

    @Override
    public boolean isBoolean() {
      return true;
    }

    @Override
    public boolean asBoolean() {
      return value;
    }
  }

  /** JSON string node. */
  final class StringNode implements JsonNode {
    private final String value;

    StringNode(String value) {
      this.value = value;
    }

    @Override
    public boolean isString() {
      return true;
    }

    @Override
    public String asString() {
      return value;
    }
  }

  /** JSON number node preserving raw RFC 8259 numeric lexeme and exact integral semantics. */
  final class NumberNode implements JsonNode {
    private final String raw;
    private final boolean integral;
    private final Long longValue;
    private final BigInteger bigIntValue;
    private final double doubleValue;

    private NumberNode(
        String raw, boolean integral, Long longValue, BigInteger bigIntValue, double doubleValue) {
      this.raw = raw;
      this.integral = integral;
      this.longValue = longValue;
      this.bigIntValue = bigIntValue;
      this.doubleValue = doubleValue;
    }

    static NumberNode ofLong(long value) {
      return new NumberNode(Long.toString(value), true, value, null, (double) value);
    }

    static NumberNode ofFloat(float value) {
      if (!Float.isFinite(value)) {
        throw new IllegalArgumentException("JSON numbers must be finite");
      }
      return new NumberNode(Float.toString(value), false, null, null, (double) value);
    }

    static NumberNode ofDouble(double value) {
      if (!Double.isFinite(value)) {
        throw new IllegalArgumentException("JSON numbers must be finite");
      }
      return new NumberNode(Double.toString(value), false, null, null, value);
    }

    static NumberNode fromLexeme(String raw, boolean integral) {
      if (integral) {
        try {
          long lv = Long.parseLong(raw);
          return new NumberNode(raw, true, lv, null, (double) lv);
        } catch (NumberFormatException overflow) {
          BigInteger bi = new BigInteger(raw);
          return new NumberNode(raw, true, null, bi, bi.doubleValue());
        }
      }
      double dv = Double.parseDouble(raw);
      if (!Double.isFinite(dv)) {
        throw new IllegalArgumentException("JSON floating-point number out of finite double range");
      }
      return new NumberNode(raw, false, null, null, dv);
    }

    String rawLexeme() {
      return raw;
    }

    @Override
    public boolean isIntegralNumber() {
      return integral;
    }

    @Override
    public boolean isFloatingPointNumber() {
      return !integral;
    }

    @Override
    public boolean fitsInLong() {
      return longValue != null;
    }

    @Override
    public int asInt(int defaultValue) {
      if (longValue != null) {
        return Math.toIntExact(longValue);
      }
      if (bigIntValue != null) {
        return bigIntValue.intValueExact();
      }
      return (int) doubleValue;
    }

    @Override
    public long asLong(long defaultValue) {
      if (longValue != null) {
        return longValue;
      }
      if (bigIntValue != null) {
        return bigIntValue.longValueExact();
      }
      return (long) doubleValue;
    }

    @Override
    public BigInteger asBigInteger() {
      if (bigIntValue != null) {
        return bigIntValue;
      }
      if (longValue != null) {
        return BigInteger.valueOf(longValue);
      }
      throw new IllegalStateException("JSON node is not an integral number");
    }

    @Override
    public double asDouble() {
      return doubleValue;
    }
  }
}
