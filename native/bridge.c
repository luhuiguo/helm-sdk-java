// SPDX-License-Identifier: Apache-2.0

#include "include/helm_sdk.h"
#include "_cgo_export.h"
#include <stdlib.h>
#include <string.h>

int helm_sdk_abi_version(void) { return 1; }

char *helm_sdk_call(const char *request_json, size_t request_len) {
    if (request_json == NULL) {
        return helmSDKCallGo(NULL, 0);
    }
    return helmSDKCallGo((char *)request_json, request_len);
}

int helm_sdk_cancel(uint64_t call_id) {
    return helmSDKCancelGo(call_id);
}

size_t helm_sdk_response_length(const char *response) {
    return response == NULL ? 0u : strlen(response);
}

void helm_sdk_free(char *response) { free(response); }
