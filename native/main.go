// SPDX-License-Identifier: Apache-2.0

package main

/*
#include <stddef.h>
#include <stdint.h>
*/
import "C"
import (
	"io"
	"log"
	"log/slog"
	"unsafe"

	"github.com/go-logr/logr"
	"k8s.io/klog/v2"

	"github.com/luhuiguo/helm-sdk-java/native/sdk"
)

// Helm's Go SDK and client-go log to global loggers that can emit raw values
// or transport details. Silence them inside this private c-shared Go runtime
// without touching host process stdout/stderr or JVM loggers.
func init() {
	log.SetOutput(io.Discard)
	slog.SetDefault(slog.New(slog.NewTextHandler(io.Discard, nil)))
	klog.SetLogger(logr.Discard())
}

//export helmSDKCallGo
func helmSDKCallGo(request *C.char, n C.size_t) (response *C.char) {
	defer func() {
		if recover() != nil {
			response = C.CString(sdk.InternalError)
		}
	}()
	if n > sdk.MaxRequest {
		return C.CString(sdk.RequestTooLarge)
	}
	if request == nil || n == 0 {
		return C.CString(sdk.InvalidRequest)
	}
	return C.CString(string(sdk.Dispatch(C.GoBytes(unsafe.Pointer(request), C.int(n)))))
}

//export helmSDKCancelGo
func helmSDKCancelGo(callID C.uint64_t) (cancelled C.int) {
	defer func() {
		if recover() != nil {
			cancelled = 0
		}
	}()
	if sdk.Cancel(uint64(callID)) {
		return 1
	}
	return 0
}

func main() {}
