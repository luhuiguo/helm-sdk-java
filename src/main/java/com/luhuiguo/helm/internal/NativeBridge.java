// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.internal;

import com.luhuiguo.helm.CancelToken;
import com.luhuiguo.helm.HelmErrorCode;
import com.luhuiguo.helm.HelmException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.file.Path;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;

/**
 * Stable Java 22+ Foreign Function &amp; Memory (FFM) bridge for C ABI v1 ({@code
 * native/include/helm_sdk.h}).
 *
 * <p>Enforces ABI version verification before the first call, bounded request/response lengths,
 * off-heap request buffer zeroing after each call, guaranteed exactly-once {@code helm_sdk_free} on
 * all paths, cooperative cancellation via {@code helm_sdk_cancel}, and optional platform-thread
 * executor offload for virtual-thread callers.
 */
public final class NativeBridge implements NativeTransport {
  /** Expected C ABI version returned by {@code helm_sdk_abi_version()}. */
  public static final int EXPECTED_ABI_VERSION = 1;

  /** Maximum allowed request JSON size (16 MiB). */
  public static final int MAX_REQUEST_BYTES = 16 * 1024 * 1024;

  /** Maximum allowed response JSON size (16 MiB). */
  public static final int MAX_RESPONSE_BYTES = 16 * 1024 * 1024;

  private final MethodHandle callHandle;
  private final MethodHandle cancelHandle;
  private final MethodHandle responseLengthHandle;
  private final MethodHandle freeHandle;
  private final boolean sizeTIsInt;
  private final Executor executor;

  NativeBridge(SymbolLookup lookup, Linker linker, Executor executor) {
    Objects.requireNonNull(lookup, "lookup");
    Objects.requireNonNull(linker, "linker");
    this.executor = executor;
    ValueLayout sizeT = resolveSizeTLayout(linker);
    this.sizeTIsInt = sizeT.byteSize() == 4;

    MethodHandle abiHandle =
        bind(lookup, linker, "helm_sdk_abi_version", FunctionDescriptor.of(ValueLayout.JAVA_INT));
    this.callHandle =
        bind(
            lookup,
            linker,
            "helm_sdk_call",
            FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS, sizeT));
    this.cancelHandle =
        bind(
            lookup,
            linker,
            "helm_sdk_cancel",
            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG));
    this.responseLengthHandle =
        bind(
            lookup,
            linker,
            "helm_sdk_response_length",
            FunctionDescriptor.of(sizeT, ValueLayout.ADDRESS));
    this.freeHandle =
        bind(lookup, linker, "helm_sdk_free", FunctionDescriptor.ofVoid(ValueLayout.ADDRESS));

    verifyAbiVersion(abiHandle);
  }

  /**
   * Loads an explicit native shared library using {@link Arena#global()} so the process-scoped Go
   * runtime is never unloaded while Go threads may exist.
   *
   * @param libraryPath absolute path on the default host filesystem
   * @param executor optional platform-thread executor for offloading blocking downcalls
   * @return verified native bridge
   */
  public static NativeBridge open(Path libraryPath, Executor executor) {
    Objects.requireNonNull(libraryPath, "libraryPath");
    HostPath.requireAbsoluteHostPath(libraryPath, "libraryPath");
    try {
      SymbolLookup lookup = SymbolLookup.libraryLookup(libraryPath, Arena.global());
      return new NativeBridge(lookup, Linker.nativeLinker(), executor);
    } catch (HelmException ex) {
      throw ex;
    } catch (IllegalCallerException ex) {
      throw new HelmException(
          HelmErrorCode.NATIVE_ACCESS_DENIED,
          "JVM denied restricted native access; pass --enable-native-access for this module.",
          ex);
    } catch (Throwable ex) {
      throw new HelmException(
          HelmErrorCode.NATIVE_LOAD_ERROR, "Failed to load native Helm SDK library.", ex);
    }
  }

  /**
   * Returns a lightweight view of this bridge configured with a different executor without
   * reloading the underlying native shared library.
   *
   * @param newExecutor optional platform-thread executor
   * @return bridge view sharing the same native handles
   */
  public NativeBridge withExecutor(Executor newExecutor) {
    if (this.executor == newExecutor) {
      return this;
    }
    return new NativeBridge(
        callHandle, cancelHandle, responseLengthHandle, freeHandle, sizeTIsInt, newExecutor);
  }

  private NativeBridge(
      MethodHandle callHandle,
      MethodHandle cancelHandle,
      MethodHandle responseLengthHandle,
      MethodHandle freeHandle,
      boolean sizeTIsInt,
      Executor executor) {
    this.callHandle = callHandle;
    this.cancelHandle = cancelHandle;
    this.responseLengthHandle = responseLengthHandle;
    this.freeHandle = freeHandle;
    this.sizeTIsInt = sizeTIsInt;
    this.executor = executor;
  }

  private static ValueLayout resolveSizeTLayout(Linker linker) {
    MemoryLayout layout = linker.canonicalLayouts().get("size_t");
    if (layout instanceof ValueLayout valueLayout
        && (valueLayout.byteSize() == 4 || valueLayout.byteSize() == 8)) {
      return valueLayout;
    }
    return ValueLayout.JAVA_LONG;
  }

  private static MethodHandle bind(
      SymbolLookup lookup, Linker linker, String symbol, FunctionDescriptor descriptor) {
    MemorySegment addr =
        lookup
            .find(symbol)
            .orElseThrow(() ->
                new HelmException(
                    HelmErrorCode.ABI_MISMATCH,
                    "Native library is missing required C ABI symbol: " + symbol));
    return linker.downcallHandle(addr, descriptor);
  }

  private static void verifyAbiVersion(MethodHandle abiHandle) {
    int actual;
    try {
      actual = (int) abiHandle.invokeExact();
    } catch (Throwable ex) {
      throw new HelmException(
          HelmErrorCode.ABI_MISMATCH, "Failed to query native helm_sdk_abi_version().", ex);
    }
    if (actual != EXPECTED_ABI_VERSION) {
      throw new HelmException(
          HelmErrorCode.ABI_MISMATCH,
          "Native library ABI version mismatch: expected "
              + EXPECTED_ABI_VERSION
              + ", got "
              + actual);
    }
  }

  @Override
  public byte[] call(byte[] requestJson, long callId, CancelToken cancelToken) {
    Objects.requireNonNull(requestJson, "requestJson");
    if (requestJson.length == 0 || requestJson.length > MAX_REQUEST_BYTES) {
      throw new HelmException(
          HelmErrorCode.INPUT_LIMIT,
          "Native request JSON length must be between 1 and " + MAX_REQUEST_BYTES + " bytes.");
    }
    if (executor == null) {
      return executeDowncall(requestJson, callId, cancelToken);
    }
    CompletableFuture<byte[]> future =
        CompletableFuture.supplyAsync(
            () -> executeDowncall(requestJson, callId, cancelToken), executor);
    try {
      return future.join();
    } catch (CompletionException ex) {
      Throwable cause = ex.getCause();
      if (cause instanceof HelmException helmEx) {
        throw helmEx;
      }
      if (cause instanceof RuntimeException runtimeEx) {
        throw runtimeEx;
      }
      throw new HelmException(HelmErrorCode.INTERNAL_ERROR, "Native call executor failed.", cause);
    }
  }

  /**
   * Signals cooperative cancellation to an active native call identified by {@code callId}.
   *
   * @param callId active call identifier
   * @return {@code true} if an in-flight Go call was found and signalled
   */
  public boolean cancel(long callId) {
    if (callId == 0L) {
      return false;
    }
    try {
      return ((int) cancelHandle.invokeExact(callId)) != 0;
    } catch (Throwable ex) {
      return false;
    }
  }

  private byte[] executeDowncall(byte[] requestJson, long callId, CancelToken cancelToken) {
    if (cancelToken != null && cancelToken.isCancelled()) {
      throw new HelmException(
          HelmErrorCode.CANCELLED, "Helm operation was cancelled before native dispatch.");
    }
    if (cancelToken != null && callId != 0L) {
      cancelToken.bind(() -> cancel(callId));
    }
    try (Arena arena = Arena.ofConfined()) {
      MemorySegment reqSeg = arena.allocate((long) requestJson.length + 1L, 1L);
      MemorySegment.copy(requestJson, 0, reqSeg, ValueLayout.JAVA_BYTE, 0L, requestJson.length);
      reqSeg.set(ValueLayout.JAVA_BYTE, requestJson.length, (byte) 0);

      MemorySegment responsePtr = MemorySegment.NULL;
      Throwable primary = null;
      try {
        responsePtr = invokeCall(reqSeg, requestJson.length);
        return readResponseAndValidate(responsePtr);
      } catch (Throwable ex) {
        primary = ex;
        throw ex;
      } finally {
        // Scrub sensitive credentials/keys/values from off-heap request memory before arena free.
        reqSeg.fill((byte) 0);
        if (responsePtr != null && responsePtr.address() != 0L) {
          freeResponseSafely(responsePtr, primary);
        }
      }
    } finally {
      if (cancelToken != null) {
        cancelToken.clear();
      }
    }
  }

  private void freeResponseSafely(MemorySegment responsePtr, Throwable primary) {
    runCleanupSafely(() -> invokeFree(responsePtr), primary);
  }

  static void runCleanupSafely(Runnable cleanup, Throwable primary) {
    try {
      cleanup.run();
    } catch (Throwable cleanupEx) {
      if (primary != null) {
        primary.addSuppressed(cleanupEx);
      } else {
        throw cleanupEx;
      }
    }
  }

  private MemorySegment invokeCall(MemorySegment reqSeg, int length) {
    try {
      if (sizeTIsInt) {
        return (MemorySegment) callHandle.invokeExact(reqSeg, length);
      }
      return (MemorySegment) callHandle.invokeExact(reqSeg, (long) length);
    } catch (Throwable ex) {
      throw new HelmException(
          HelmErrorCode.NATIVE_CALL_ERROR, "Native helm_sdk_call invocation failed.", ex);
    }
  }

  private long invokeResponseLength(MemorySegment responsePtr) {
    try {
      if (sizeTIsInt) {
        return Integer.toUnsignedLong((int) responseLengthHandle.invokeExact(responsePtr));
      }
      return (long) responseLengthHandle.invokeExact(responsePtr);
    } catch (Throwable ex) {
      throw new HelmException(
          HelmErrorCode.PROTOCOL_ERROR, "Native helm_sdk_response_length invocation failed.", ex);
    }
  }

  private void invokeFree(MemorySegment responsePtr) {
    try {
      freeHandle.invokeExact(responsePtr);
    } catch (Throwable ex) {
      throw new HelmException(
          HelmErrorCode.NATIVE_CALL_ERROR, "Native helm_sdk_free invocation failed.", ex);
    }
  }

  private byte[] readResponseAndValidate(MemorySegment responsePtr) {
    if (responsePtr == null || responsePtr.address() == 0L) {
      throw new HelmException(HelmErrorCode.PROTOCOL_ERROR, "Native helm_sdk_call returned NULL.");
    }
    long len = invokeResponseLength(responsePtr);
    if (len <= 0L || len > MAX_RESPONSE_BYTES) {
      throw new HelmException(
          HelmErrorCode.PROTOCOL_ERROR, "Native response length out of bounds: " + len);
    }
    MemorySegment bounded = responsePtr.reinterpret(len + 1L);
    if (bounded.get(ValueLayout.JAVA_BYTE, len) != 0) {
      throw new HelmException(
          HelmErrorCode.PROTOCOL_ERROR, "Native response was not NUL-terminated.");
    }
    byte[] bytes = new byte[(int) len];
    MemorySegment.copy(bounded, ValueLayout.JAVA_BYTE, 0L, bytes, 0, (int) len);
    return bytes;
  }
}
