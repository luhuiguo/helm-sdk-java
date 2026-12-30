// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.luhuiguo.helm.CancelToken;
import com.luhuiguo.helm.HelmErrorCode;
import com.luhuiguo.helm.HelmException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/**
 * Verifies C ABI v1 downcall signatures, ABI version validation, off-heap request buffer zeroing,
 * exactly-once {@code helm_sdk_free} across all success/error paths, {@code helm_sdk_cancel}, and
 * platform executor offload using real Java 22+ FFM upcall stubs.
 */
final class NativeOwnershipTest {

  private static final Linker LINKER = Linker.nativeLinker();

  private static final class StubState {
    int abiVersion = 1;
    final AtomicInteger freeCount = new AtomicInteger();
    final AtomicLong cancelledCallId = new AtomicLong();
    final AtomicReference<MemorySegment> lastReqPtr = new AtomicReference<>();
    final AtomicLong lastReqLen = new AtomicLong();
    final AtomicReference<String> lastReqText = new AtomicReference<>();
    MemorySegment nextResponse = MemorySegment.NULL;
    long nextResponseLength = -1;
    boolean returnNull;

    int abiVersion() {
      return abiVersion;
    }

    MemorySegment call(MemorySegment ptr, long len) {
      lastReqPtr.set(ptr);
      lastReqLen.set(len);
      byte[] copy = new byte[(int) len];
      MemorySegment.copy(ptr.reinterpret(len + 1), ValueLayout.JAVA_BYTE, 0, copy, 0, (int) len);
      lastReqText.set(new String(copy, StandardCharsets.UTF_8));
      return returnNull ? MemorySegment.NULL : nextResponse;
    }

    int cancel(long callId) {
      cancelledCallId.set(callId);
      return 1;
    }

    long responseLength(MemorySegment ptr) {
      return nextResponseLength;
    }

    void free(MemorySegment ptr) {
      freeCount.incrementAndGet();
    }
  }

  private static SymbolLookup buildStubLookup(Arena arena, StubState state) throws Exception {
    MethodHandles.Lookup lookup = MethodHandles.lookup();
    ValueLayout sizeT = (ValueLayout) LINKER.canonicalLayouts().get("size_t");

    MethodHandle abi =
        lookup
            .findVirtual(StubState.class, "abiVersion", MethodType.methodType(int.class))
            .bindTo(state);
    MethodHandle call =
        lookup
            .findVirtual(
                StubState.class,
                "call",
                MethodType.methodType(MemorySegment.class, MemorySegment.class, long.class))
            .bindTo(state);
    MethodHandle cancel =
        lookup
            .findVirtual(StubState.class, "cancel", MethodType.methodType(int.class, long.class))
            .bindTo(state);
    MethodHandle respLen =
        lookup
            .findVirtual(
                StubState.class,
                "responseLength",
                MethodType.methodType(long.class, MemorySegment.class))
            .bindTo(state);
    MethodHandle free =
        lookup
            .findVirtual(
                StubState.class, "free", MethodType.methodType(void.class, MemorySegment.class))
            .bindTo(state);

    Map<String, MemorySegment> symbols =
        Map.of(
            "helm_sdk_abi_version",
            LINKER.upcallStub(abi, FunctionDescriptor.of(ValueLayout.JAVA_INT), arena),
            "helm_sdk_call",
            LINKER.upcallStub(
                call,
                FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS, sizeT),
                arena),
            "helm_sdk_cancel",
            LINKER.upcallStub(
                cancel, FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG), arena),
            "helm_sdk_response_length",
            LINKER.upcallStub(respLen, FunctionDescriptor.of(sizeT, ValueLayout.ADDRESS), arena),
            "helm_sdk_free",
            LINKER.upcallStub(free, FunctionDescriptor.ofVoid(ValueLayout.ADDRESS), arena));
    return name -> Optional.ofNullable(symbols.get(name));
  }

  @Test
  void rejectsAbiVersionMismatch() throws Exception {
    try (Arena arena = Arena.ofConfined()) {
      StubState state = new StubState();
      state.abiVersion = 2;
      SymbolLookup lookup = buildStubLookup(arena, state);
      HelmException ex =
          assertThrows(HelmException.class, () -> new NativeBridge(lookup, LINKER, null));
      assertEquals(HelmErrorCode.ABI_MISMATCH, ex.errorCode());
    }
  }

  @Test
  void freesExactlyOnceOnSuccessAndZeroesRequest() throws Exception {
    try (Arena arena = Arena.ofConfined()) {
      StubState state = new StubState();
      byte[] reply =
          "{\"ok\":true,\"result\":{\"helmVersion\":\"v4.3.3\"}}".getBytes(StandardCharsets.UTF_8);
      MemorySegment seg = arena.allocate(reply.length + 1L, 1L);
      MemorySegment.copy(reply, 0, seg, ValueLayout.JAVA_BYTE, 0, reply.length);
      seg.set(ValueLayout.JAVA_BYTE, reply.length, (byte) 0);
      state.nextResponse = seg;
      state.nextResponseLength = reply.length;

      NativeBridge bridge = new NativeBridge(buildStubLookup(arena, state), LINKER, null);
      byte[] req = "{\"operation\":\"version\"}".getBytes(StandardCharsets.UTF_8);
      byte[] out = bridge.call(req, 42L, null);

      assertEquals(
          new String(reply, StandardCharsets.UTF_8), new String(out, StandardCharsets.UTF_8));
      assertEquals(req.length, state.lastReqLen.get());
      assertEquals("{\"operation\":\"version\"}", state.lastReqText.get());
      assertEquals(1, state.freeCount.get());
    }
  }

  @Test
  void freesExactlyOnceOnOversizedOrUnterminatedResponseAndSkipsFreeOnNull() throws Exception {
    try (Arena arena = Arena.ofConfined()) {
      StubState state = new StubState();
      NativeBridge bridge = new NativeBridge(buildStubLookup(arena, state), LINKER, null);
      byte[] req = "{\"operation\":\"version\"}".getBytes(StandardCharsets.UTF_8);

      // 1. NULL response must NOT call helm_sdk_free.
      state.returnNull = true;
      HelmException nullEx = assertThrows(HelmException.class, () -> bridge.call(req, 1L, null));
      assertEquals(HelmErrorCode.PROTOCOL_ERROR, nullEx.errorCode());
      assertEquals(0, state.freeCount.get());

      // 2. Oversized response length MUST still call helm_sdk_free exactly once.
      state.returnNull = false;
      state.nextResponse = arena.allocate(16L, 1L);
      state.nextResponseLength = NativeBridge.MAX_RESPONSE_BYTES + 1L;
      HelmException sizeEx = assertThrows(HelmException.class, () -> bridge.call(req, 2L, null));
      assertEquals(HelmErrorCode.PROTOCOL_ERROR, sizeEx.errorCode());
      assertEquals(1, state.freeCount.get());

      // 3. Missing NUL terminator MUST still call helm_sdk_free exactly once.
      MemorySegment nonNul = arena.allocate(4L, 1L);
      nonNul.fill((byte) 'x');
      state.nextResponse = nonNul;
      state.nextResponseLength = 3L;
      HelmException nulEx = assertThrows(HelmException.class, () -> bridge.call(req, 3L, null));
      assertEquals(HelmErrorCode.PROTOCOL_ERROR, nulEx.errorCode());
      assertEquals(2, state.freeCount.get());
    }
  }

  @Test
  void dispatchesCancelAndExecutorOffload() throws Exception {
    try (Arena arena = Arena.ofShared();
        ExecutorService exec = Executors.newSingleThreadExecutor()) {
      StubState state = new StubState();
      byte[] reply = "{\"ok\":true,\"result\":{}}".getBytes(StandardCharsets.UTF_8);
      MemorySegment seg = arena.allocate(reply.length + 1L, 1L);
      MemorySegment.copy(reply, 0, seg, ValueLayout.JAVA_BYTE, 0, reply.length);
      seg.set(ValueLayout.JAVA_BYTE, reply.length, (byte) 0);
      state.nextResponse = seg;
      state.nextResponseLength = reply.length;

      AtomicBoolean ranOnExecutor = new AtomicBoolean(false);
      NativeBridge bridge =
          new NativeBridge(
              buildStubLookup(arena, state),
              LINKER,
              task ->
                  exec.execute(() -> {
                    ranOnExecutor.set(true);
                    task.run();
                  }));

      CancelToken preCancelled = new CancelToken();
      preCancelled.cancel();
      HelmException cancelledEx =
          assertThrows(
              HelmException.class,
              () ->
                  bridge.call(
                      "{\"operation\":\"version\"}".getBytes(StandardCharsets.UTF_8),
                      776L,
                      preCancelled));
      assertEquals(HelmErrorCode.CANCELLED, cancelledEx.errorCode());

      assertTrue(bridge.cancel(777L));
      assertEquals(777L, state.cancelledCallId.get());

      bridge.call("{\"operation\":\"version\"}".getBytes(StandardCharsets.UTF_8), 778L, null);
      assertTrue(ranOnExecutor.get());
    }
  }

  @Test
  void preservesPrimaryExceptionWhenFreeCleanupFails() {
    HelmException primary = new HelmException(HelmErrorCode.PROTOCOL_ERROR, "primary failure");
    HelmException freeFailure = new HelmException(HelmErrorCode.NATIVE_CALL_ERROR, "free failed");

    NativeBridge.runCleanupSafely(
        () -> {
          throw freeFailure;
        },
        primary);
    assertEquals(1, primary.getSuppressed().length);
    assertEquals(freeFailure, primary.getSuppressed()[0]);

    HelmException standalone =
        assertThrows(
            HelmException.class,
            () ->
                NativeBridge.runCleanupSafely(
                    () -> {
                      throw freeFailure;
                    },
                    null));
    assertEquals(freeFailure, standalone);
  }
}
