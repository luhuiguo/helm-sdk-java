// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.internal;

import com.luhuiguo.helm.CancelToken;

/** Internal transport abstraction between the JSON wire protocol and the native FFM bridge. */
@FunctionalInterface
public interface NativeTransport {

  /**
   * Executes one UTF-8 JSON request against the native bridge and returns the raw UTF-8 JSON
   * response bytes.
   *
   * @param requestJson UTF-8 encoded JSON envelope
   * @param callId monotonically unique call identifier for cooperative cancellation (0 if none)
   * @param cancelToken optional cooperative cancellation token
   * @return raw UTF-8 JSON response bytes
   */
  byte[] call(byte[] requestJson, long callId, CancelToken cancelToken);
}
