# SPDX-License-Identifier: Apache-2.0

[CmdletBinding()]
param([Parameter(Mandatory)][ValidateSet('amd64', 'arm64')][string]$Arch)
# Runs only on disposable CI hosts. Do not install a compiler globally.
$ErrorActionPreference = 'Stop'
if ($Arch -eq 'amd64') {
    $spec = @{
        Url = 'https://github.com/skeeto/w64devkit/releases/download/v2.9.1/w64devkit-x64-2.9.1.7z.exe'
        Size = 61462208
        Digest = '9208c19755cd4964b7915b9afcf02c66d493a4c870c4b3e83f6c538d9c1237a5'
        Compiler = 'gcc.exe'
        Triple = '^x86_64-w64-mingw32$'
    }
} else {
    $spec = @{
        Url = 'https://github.com/mstorsjo/llvm-mingw/releases/download/20261215/llvm-mingw-20261215-ucrt-aarch64.zip'
        Size = 185840583
        Digest = '229e7ee3a76c1a8a1814691508bbd1671976262f7b63b9c260aeac3bad047bc6'
        Compiler = 'aarch64-w64-mingw32-clang.exe'
        Triple = '^aarch64-w64-(windows-gnu|mingw32)$'
    }
}
if (-not $env:GITHUB_ENV -or -not $env:RUNNER_TEMP) {
    throw 'This script is intended for a disposable GitHub Actions runner.'
}
$root = Join-Path $env:RUNNER_TEMP "helm-native-compiler-$Arch"
if (Test-Path -LiteralPath $root) { throw "Unexpected existing compiler directory: $root" }
New-Item -ItemType Directory $root | Out-Null
$archive = Join-Path $root ([IO.Path]::GetFileName($spec.Url))
curl.exe --fail --silent --show-error --location --retry 2 --max-time 600 --output $archive $spec.Url
if ($LASTEXITCODE -ne 0) { throw 'Pinned compiler download failed.' }
if ((Get-Item -LiteralPath $archive).Length -ne $spec.Size -or
    (Get-FileHash -LiteralPath $archive -Algorithm SHA256).Hash.ToLowerInvariant() -cne $spec.Digest) {
    throw 'Pinned compiler archive verification failed.'
}
$dest = Join-Path $root 'unpacked'
New-Item -ItemType Directory $dest | Out-Null
# bsdtar can unpack the authenticated 7z-SFX and the ZIP without executing installer scripts.
tar.exe -xf $archive -C $dest
if ($LASTEXITCODE -ne 0) { throw 'Compiler extraction failed.' }
$matches = @(Get-ChildItem -LiteralPath $dest -Recurse -File -Filter $spec.Compiler |
    Where-Object {$_.Directory.Name -eq 'bin'})
if ($matches.Count -ne 1) { throw "Unable to find the unique pinned C compiler: $($spec.Compiler)" }
$cc = $matches[0]
# Reject a compiler executable built for a different native architecture.
$stream = [IO.File]::OpenRead($cc.FullName)
try {
    $reader = [IO.BinaryReader]::new($stream)
    if ($reader.ReadUInt16() -ne 0x5a4d) { throw 'Compiler is not a PE executable.' }
    $stream.Position = 60
    $offset = $reader.ReadUInt32()
    $stream.Position = $offset
    if ($reader.ReadUInt32() -ne 0x4550) { throw 'Compiler PE signature invalid.' }
    $machine = $reader.ReadUInt16()
    $expected = if ($Arch -eq 'amd64') { 0x8664 } else { 0xaa64 }
    if ($machine -ne $expected) { throw "Compiler executable architecture does not match runner: $machine" }
} finally { $stream.Dispose() }
$env:PATH = $cc.DirectoryName + [IO.Path]::PathSeparator + $env:PATH
$triple = (& $cc.FullName -dumpmachine).Trim()
if ($LASTEXITCODE -ne 0 -or $triple -notmatch $spec.Triple) {
    throw "Pinned compiler has wrong target triple: $triple"
}
& $cc.FullName --version
if ($LASTEXITCODE -ne 0) { throw 'C compiler is unusable.' }
# Only the job environment receives this compiler. No persistent PATH change.
"CC=$($cc.Name)" >> $env:GITHUB_ENV
"HELM_NATIVE_COMPILER=$($cc.FullName)" >> $env:GITHUB_ENV
$cc.DirectoryName >> $env:GITHUB_PATH
