# SPDX-License-Identifier: Apache-2.0

[CmdletBinding()]
param(
    # Absolute path to a compiler matching the Go target (e.g. w64devkit\bin\gcc.exe).
    [string]$CompilerPath,
    [switch]$ChecksumOnly
)
$ErrorActionPreference = 'Stop'
Push-Location (Join-Path $PSScriptRoot '../native')
$oldCgo = $env:CGO_ENABLED
$oldCC = $env:CC
$oldPath = $env:PATH
try {
    $os = (go env GOOS)
    if ($LASTEXITCODE -ne 0) { throw 'Go is required.' }
    $arch = (go env GOARCH)
    $name = switch ($os) {
        'windows' { 'helm_sdk.dll' }
        'linux' { 'libhelm_sdk.so' }
        'darwin' { 'libhelm_sdk.dylib' }
        default { throw "Unsupported GOOS: $os" }
    }
    if (-not $ChecksumOnly -and $CompilerPath) {
        $compiler = Get-Item -LiteralPath $CompilerPath -ErrorAction Stop
        if ($compiler.PSIsContainer) { throw 'CompilerPath must name a C compiler executable.' }
        $env:PATH = $compiler.DirectoryName + [IO.Path]::PathSeparator + $env:PATH
        $env:CC = $compiler.Name
    } elseif (-not $ChecksumOnly -and -not $env:CC -and $os -eq 'windows' -and -not (Get-Command gcc -ErrorAction SilentlyContinue)) {
        throw 'Windows requires a MinGW-w64 C compiler. Supply -CompilerPath C:\path\to\w64devkit\bin\gcc.exe or set CC.'
    }
    $out = Join-Path "build/$os-$arch" $name
    if (-not $ChecksumOnly) {
        New-Item -ItemType Directory -Force (Split-Path -Parent $out) | Out-Null
        $env:CGO_ENABLED = '1'
        go build -mod=readonly -buildvcs=false -trimpath -buildmode=c-shared '-ldflags=-s -w' -o $out .
        if ($LASTEXITCODE -ne 0) { throw 'Native build failed; configure a matching Go toolchain and C compiler.' }
    }
    $binary = (Resolve-Path -LiteralPath $out).Path
    $digest = (Get-FileHash -LiteralPath $binary -Algorithm SHA256).Hash.ToLowerInvariant()
    if ($digest -cnotmatch '^[0-9a-f]{64}$') { throw 'Unexpected SHA-256 digest.' }
    [IO.File]::WriteAllText("$binary.sha256", $digest + [char]10, [Text.Encoding]::ASCII)
    $binary
} finally {
    $env:CGO_ENABLED = $oldCgo
    $env:CC = $oldCC
    $env:PATH = $oldPath
    Pop-Location
}
