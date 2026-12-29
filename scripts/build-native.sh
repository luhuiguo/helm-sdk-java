#!/usr/bin/env sh
# SPDX-License-Identifier: Apache-2.0

# Build only for the current host; set CC to the matching C compiler if needed.
set -eu
checksum_only=false
case "${1-}" in
    "") ;;
    --checksum-only) checksum_only=true ;;
    *) echo "Usage: scripts/build-native.sh [--checksum-only]" >&2; exit 2 ;;
esac
if [ "$#" -gt 1 ]; then
    echo "Usage: scripts/build-native.sh [--checksum-only]" >&2; exit 2
fi
root=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
cd "$root/native"
os=$(go env GOOS)
arch=$(go env GOARCH)
case "$os" in
    linux) name=libhelm_sdk.so ;;
    darwin) name=libhelm_sdk.dylib ;;
    windows) name=helm_sdk.dll ;;
    *) echo "Unsupported GOOS: $os" >&2; exit 1 ;;
esac
out="build/$os-$arch"
binary="$out/$name"
if [ "$checksum_only" = false ]; then
    mkdir -p "$out"
    ldflags="-s -w"
    if [ "$os" = "linux" ]; then
        ldflags="-s -w -extldflags=-Wl,--version-script=$root/native/helm_sdk.version"
    fi
    CGO_ENABLED=1 go build -mod=readonly -buildvcs=false -trimpath -buildmode=c-shared -ldflags="$ldflags" -o "$binary" .
fi
if [ ! -f "$binary" ]; then
    echo "Native library is missing: $binary" >&2; exit 1
fi
if command -v sha256sum >/dev/null 2>&1; then
    sum=$(sha256sum "$binary")
elif command -v shasum >/dev/null 2>&1; then
    sum=$(shasum -a 256 "$binary")
else
    echo "sha256sum or shasum is required." >&2; exit 1
fi
digest=${sum%% *}
case "$digest" in
    *[!0-9a-f]*|"") echo "Unexpected SHA-256 digest" >&2; exit 1 ;;
esac
if [ "${#digest}" -ne 64 ]; then
    echo "Unexpected SHA-256 digest length" >&2; exit 1
fi
printf '%s\n' "$digest" > "$binary.sha256"
printf '%s\n' "$root/native/$out/$name"
