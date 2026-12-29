// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.internal;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Path;
import java.util.Objects;

/** Validation helper for absolute paths on the default host filesystem. */
public final class HostPath {
  private static final int MAX_PATH_CHARS = 4096;

  private HostPath() {}

  /**
   * Validates that {@code path} is an absolute path on the default host filesystem whose string
   * representation round-trips cleanly as UTF-8 without NUL bytes or unpaired surrogates.
   *
   * @param path path to validate
   * @param field field name for error reporting
   * @return validated absolute path string
   */
  public static String requireAbsoluteHostPath(Path path, String field) {
    Objects.requireNonNull(path, field);
    if (!FileSystems.getDefault().equals(path.getFileSystem())) {
      throw new IllegalArgumentException(field + " must reside on the default host filesystem");
    }
    if (!path.isAbsolute()) {
      throw new IllegalArgumentException(field + " must be an absolute path");
    }
    String text = path.normalize().toString();
    if (text.isEmpty() || text.length() > MAX_PATH_CHARS) {
      throw new IllegalArgumentException(field + " exceeds maximum path length");
    }
    if (text.indexOf('\0') >= 0) {
      throw new IllegalArgumentException(field + " must not contain NUL characters");
    }
    verifyStrictUtf8RoundTrip(text, field);
    return text;
  }

  private static void verifyStrictUtf8RoundTrip(String text, String field) {
    CharsetEncoder encoder =
        StandardCharsets.UTF_8
            .newEncoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT);
    CharsetDecoder decoder =
        StandardCharsets.UTF_8
            .newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT);
    try {
      ByteBuffer encoded = encoder.encode(CharBuffer.wrap(text));
      CharBuffer decoded = decoder.decode(encoded);
      if (!text.equals(decoded.toString())) {
        throw new IllegalArgumentException(field + " does not round-trip cleanly as UTF-8");
      }
    } catch (CharacterCodingException ex) {
      throw new IllegalArgumentException(field + " contains invalid UTF-8 characters", ex);
    }
  }
}
