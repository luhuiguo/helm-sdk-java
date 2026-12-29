// SPDX-License-Identifier: Apache-2.0

#ifndef HELM_SDK_H
#define HELM_SDK_H
#include <stddef.h>
#include <stdint.h>
#if defined(_WIN32)
# define HELM_SDK_API __declspec(dllexport)
#else
# define HELM_SDK_API __attribute__((visibility("default")))
#endif
#ifdef __cplusplus
extern "C" {
#endif
HELM_SDK_API int helm_sdk_abi_version(void);
/* Input is a borrowed UTF-8 JSON buffer of exact byte length request_len (max 16 MiB).
 * Output is owned by the caller: free exactly once with helm_sdk_free.
 * The response never aliases the request. NULL input yields a JSON error. */
HELM_SDK_API char *helm_sdk_call(const char *request_json, size_t request_len);
/* Cooperatively cancels an in-flight call identified by call_id.
 * Returns 1 if an active call was cancelled, 0 otherwise. */
HELM_SDK_API int helm_sdk_cancel(uint64_t call_id);
/* Only pass a live pointer returned by helm_sdk_call, or NULL. Excludes NUL. */
HELM_SDK_API size_t helm_sdk_response_length(const char *response);
HELM_SDK_API void helm_sdk_free(char *response);
#ifdef __cplusplus
}
#endif
#endif
