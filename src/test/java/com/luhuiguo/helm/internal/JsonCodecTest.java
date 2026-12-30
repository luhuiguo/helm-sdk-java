// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.DoubleAccumulator;
import java.util.concurrent.atomic.DoubleAdder;
import java.util.concurrent.atomic.LongAccumulator;
import java.util.concurrent.atomic.LongAdder;
import org.junit.jupiter.api.Test;

/**
 * Exhaustive RFC 8259 correctness and security tests for the internal zero-dependency JSON codec.
 */
final class JsonCodecTest {

  @Test
  void parsesAndSerializesAllRfc8259TypesIncludingUnicodeAndSurrogates() {
    String input =
        " { \"str\" : \"hello \\\"world\\\" \\\\ \\/ \\b\\f\\n\\r\\t \\u4e2d\\u6587 \\uD83D\\uDE80 🚀\","
            + " \"int\" : -42, \"long\" : 9007199254740993,"
            + " \"big\" : 123456789012345678901234567890,"
            + " \"flt\" : -3.14e+2, \"zero\" : -0,"
            + " \"t\" : true, \"f\" : false, \"n\" : null,"
            + " \"arr\" : [1, \"two\", {}, []], \"emptyObj\" : {} } ";

    JsonNode root = JsonCodec.parseUtf8(input.getBytes(StandardCharsets.UTF_8));
    assertTrue(root.isObject());
    assertEquals("hello \"world\" \\ / \b\f\n\r\t 中文 🚀 🚀", root.get("str").asString());
    assertEquals(-42, root.get("int").asInt());
    assertEquals(9007199254740993L, root.get("long").asLong());
    assertFalse(root.get("big").fitsInLong());
    assertEquals(new BigInteger("123456789012345678901234567890"), root.get("big").asBigInteger());
    assertEquals(-314.0, root.get("flt").asDouble(), 1e-9);
    assertEquals(0L, root.get("zero").asLong());
    assertTrue(root.get("t").asBoolean());
    assertFalse(root.get("f").asBoolean());
    assertTrue(root.get("n").isNull());
    assertTrue(root.get("arr").isArray());
    assertEquals(4, root.get("arr").size());
    assertTrue(root.path("missing").isMissing());
    assertEquals(7, root.path("missing").asInt(7));

    // Round-trip serialization preserves exact tree values
    byte[] roundTripBytes = JsonCodec.writeUtf8Bytes(root);
    JsonNode reparsed = JsonCodec.parseUtf8(roundTripBytes);
    assertEquals(root.get("str").asString(), reparsed.get("str").asString());
    assertEquals(root.get("big").asBigInteger(), reparsed.get("big").asBigInteger());
    assertEquals(root.get("flt").asDouble(), reparsed.get("flt").asDouble(), 1e-9);

    // Generic map decoding preserves Integer, Long, BigInteger, Double, Boolean, null, List, Map
    Map<String, Object> generic = Protocol.decodeValuesMap(input);
    assertEquals(Integer.valueOf(-42), generic.get("int"));
    assertEquals(Long.valueOf(9007199254740993L), generic.get("long"));
    assertEquals(new BigInteger("123456789012345678901234567890"), generic.get("big"));
    assertEquals(Double.valueOf(-314.0), generic.get("flt"));
    assertNull(generic.get("n"));
  }

  @Test
  void rejectsMalformedJsonStrictUtf8SurrogatesControlCharsAndExcessiveDepth() {
    // Empty / whitespace
    assertThrows(JsonCodec.JsonParseException.class, () -> JsonCodec.parse(""));
    assertThrows(JsonCodec.JsonParseException.class, () -> JsonCodec.parse("   "));
    assertThrows(JsonCodec.JsonParseException.class, () -> JsonCodec.parseUtf8(new byte[0]));

    // Invalid UTF-8 byte sequence
    byte[] badUtf8 = new byte[] {'"', (byte) 0xFF, (byte) 0xFE, '"'};
    assertThrows(JsonCodec.JsonParseException.class, () -> JsonCodec.parseUtf8(badUtf8));

    // Leading zeros, trailing commas, trailing tokens, single quotes, unquoted keys
    for (String bad :
        List.of(
            "01",
            "-01",
            "+1",
            "1.",
            ".5",
            "1e",
            "1e+",
            "[1,]",
            "{\"a\":1,}",
            "{'a':1}",
            "{a:1}",
            "{\"a\":1} extra",
            "true false",
            "\"unterminated",
            "\"bad\ncontrol\"",
            "\"bad\\x20escape\"",
            "\"\\uD800\"",
            "\"\\uDC00\"",
            "\"\\uD800\\u0041\"",
            "\"\\u123\"",
            "\"\\uZZZZ\"",
            "\"\\u\uff10\uff10\uff14\uff11\"",
            "\"\\u004\uff21\"",
            "\"\\u004\uff41\"",
            "\"\\u\u0660\u0660\u0664\u0661\"",
            "NaN",
            "Infinity")) {
      assertThrows(
          JsonCodec.JsonParseException.class,
          () -> JsonCodec.parse(bad),
          "Expected parse failure for: " + bad);
    }

    // Excessive nesting depth (> 128)
    String tooDeep = "[".repeat(130) + "]".repeat(130);
    assertThrows(JsonCodec.JsonParseException.class, () -> JsonCodec.parse(tooDeep));
    String okDepth = "[".repeat(64) + "1" + "]".repeat(64);
    assertTrue(JsonCodec.parse(okDepth).isArray());
  }

  @Test
  void encodesGenericValuesMapsAndRejectsNonFiniteNumbersOrUnpairedSurrogates() {
    Map<String, Object> map = new LinkedHashMap<>();
    map.put("str", "a\u0001b");
    map.put("int", 3);
    map.put("long", 1L << 40);
    map.put("float", 1.5f);
    map.put("double", 2.25d);
    map.put("bigInt", new BigInteger("999999999999999999999999"));
    map.put("bigDec", new BigDecimal("12.345"));
    map.put("bool", true);
    map.put("nullVal", null);
    map.put("list", List.of("x", 2));
    map.put("arr", new int[] {10, 20});

    String json = Protocol.encodeValuesMap(map);
    assertTrue(json.contains("\"str\":\"a\\u0001b\""));
    assertTrue(json.contains("\"arr\":[10,20]"));

    Map<String, Object> decoded = Protocol.decodeValuesMap(json);
    assertEquals("a\u0001b", decoded.get("str"));
    assertEquals(3, decoded.get("int"));
    assertEquals(1L << 40, decoded.get("long"));
    assertEquals(List.of(10, 20), decoded.get("arr"));

    // Reject NaN / Infinity and unpaired UTF-16 surrogates
    assertThrows(
        IllegalArgumentException.class, () -> Protocol.encodeValuesMap(Map.of("bad", Double.NaN)));
    assertThrows(
        IllegalArgumentException.class,
        () -> Protocol.encodeValuesMap(Map.of("bad", Double.POSITIVE_INFINITY)));
    assertThrows(
        IllegalArgumentException.class,
        () -> Protocol.encodeValuesMap(Map.of("bad", Float.NEGATIVE_INFINITY)));
    assertThrows(
        IllegalArgumentException.class, () -> Protocol.encodeValuesMap(Map.of("bad", "\uD800")));
    assertThrows(
        IllegalArgumentException.class,
        () -> Protocol.encodeValuesMap(Map.of("bad", new Object())));
  }

  @Test
  void preservesLegacyZeroOneZeroValueEncodingAndRejectsUnknownNumbersOrCycles() {
    long largeExact = 9007199254740993L;
    LongAdder longAdder = new LongAdder();
    longAdder.add(largeExact);
    LongAccumulator longAccumulator = new LongAccumulator(Long::sum, largeExact);
    DoubleAdder doubleAdder = new DoubleAdder();
    doubleAdder.add(1.25d);
    DoubleAccumulator doubleAccumulator = new DoubleAccumulator(Double::sum, 2.5d);

    Map<String, Object> legacy = new LinkedHashMap<>();
    legacy.put("atomicLong", new AtomicLong(largeExact));
    legacy.put("atomicInt", new AtomicInteger(42));
    legacy.put("longAdder", longAdder);
    legacy.put("longAccumulator", longAccumulator);
    legacy.put("doubleAdder", doubleAdder);
    legacy.put("doubleAccumulator", doubleAccumulator);
    legacy.put("atomicBool", new AtomicBoolean(true));
    legacy.put("bytes", new byte[] {1, 2, 3});
    legacy.put("emptyBytes", new byte[0]);
    legacy.put("boxedBytes", new Byte[] {1, 2, 3});
    legacy.put("chars", new char[] {'a', 'b'});
    legacy.put("emptyChars", new char[0]);
    legacy.put("surrogatePairChars", new char[] {'\uD83D', '\uDE80'});
    legacy.put("singleChar", Character.valueOf('z'));

    String json = Protocol.encodeValuesMap(legacy);
    assertTrue(json.contains("\"atomicLong\":9007199254740993"));
    assertTrue(json.contains("\"atomicInt\":42"));
    assertTrue(json.contains("\"longAdder\":9007199254740993"));
    assertTrue(json.contains("\"longAccumulator\":9007199254740993"));
    assertTrue(json.contains("\"doubleAdder\":1.25"));
    assertTrue(json.contains("\"doubleAccumulator\":2.5"));
    assertTrue(json.contains("\"atomicBool\":true"));
    assertTrue(json.contains("\"bytes\":\"AQID\""));
    assertTrue(json.contains("\"emptyBytes\":\"\""));
    assertTrue(json.contains("\"boxedBytes\":[1,2,3]"));
    assertTrue(json.contains("\"chars\":\"ab\""));
    assertTrue(json.contains("\"emptyChars\":\"\""));
    assertTrue(json.contains("\"surrogatePairChars\":\"🚀\""));
    assertTrue(json.contains("\"singleChar\":\"z\""));

    Map<String, Object> decoded = Protocol.decodeValuesMap(json);
    assertEquals(Long.valueOf(largeExact), decoded.get("atomicLong"));
    assertEquals("AQID", decoded.get("bytes"));
    assertEquals("ab", decoded.get("chars"));
    assertEquals("🚀", decoded.get("surrogatePairChars"));
    assertEquals("z", decoded.get("singleChar"));

    // Reject unknown/custom Number subtypes instead of silently rounding via doubleValue()
    Number customNumber =
        new Number() {
          private static final long serialVersionUID = 1L;

          @Override
          public int intValue() {
            return 1;
          }

          @Override
          public long longValue() {
            return largeExact;
          }

          @Override
          public float floatValue() {
            return 1.0f;
          }

          @Override
          public double doubleValue() {
            return (double) largeExact;
          }
        };
    assertThrows(
        IllegalArgumentException.class,
        () -> Protocol.encodeValuesMap(Map.of("custom", customNumber)));

    // Reject non-finite DoubleAdder and unpaired surrogates in char[] / Character
    DoubleAdder nanAdder = new DoubleAdder();
    nanAdder.add(Double.NaN);
    assertThrows(
        IllegalArgumentException.class, () -> Protocol.encodeValuesMap(Map.of("nan", nanAdder)));
    assertThrows(
        IllegalArgumentException.class,
        () -> Protocol.encodeValuesMap(Map.of("badChars", new char[] {'\uD800'})));
    assertThrows(
        IllegalArgumentException.class,
        () -> Protocol.encodeValuesMap(Map.of("badChar", Character.valueOf('\uD800'))));

    // Reject cyclic references in Map, List, and Object[] without StackOverflowError
    Map<String, Object> cyclicMap = new HashMap<>();
    cyclicMap.put("self", cyclicMap);
    assertThrows(IllegalArgumentException.class, () -> Protocol.encodeValuesMap(cyclicMap));

    List<Object> cyclicList = new ArrayList<>();
    cyclicList.add(cyclicList);
    assertThrows(
        IllegalArgumentException.class, () -> Protocol.encodeValuesMap(Map.of("list", cyclicList)));

    Object[] cyclicArr = new Object[1];
    cyclicArr[0] = cyclicArr;
    assertThrows(
        IllegalArgumentException.class, () -> Protocol.encodeValuesMap(Map.of("arr", cyclicArr)));

    // Shared DAG sub-objects across sibling branches remain allowed
    Map<String, Object> shared = Map.of("k", "v");
    List<Object> sharedList = List.of("x", 1);
    Map<String, Object> dag = new LinkedHashMap<>();
    dag.put("a", shared);
    dag.put("b", shared);
    dag.put("l1", sharedList);
    dag.put("l2", sharedList);
    String dagJson = Protocol.encodeValuesMap(dag);
    assertEquals(
        "{\"a\":{\"k\":\"v\"},\"b\":{\"k\":\"v\"},\"l1\":[\"x\",1],\"l2\":[\"x\",1]}", dagJson);
  }
}
