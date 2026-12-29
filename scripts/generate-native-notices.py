# SPDX-License-Identifier: Apache-2.0

"""Generate native release notices from built Go metadata, without network access.

Run from any directory after building both release libraries. Requires Python 3,
Go, its module cache (already populated by the native build), and the pinned
toolchain notice files under native/license-sources/runtime.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import pathlib
import re
import subprocess


ROOT = pathlib.Path(__file__).resolve().parents[1] / "native"
NAMES = {"linux": "libhelm_sdk.so", "darwin": "libhelm_sdk.dylib", "windows": "helm_sdk.dll"}
BINARIES = [
    ROOT / "build/linux-amd64/libhelm_sdk.so",
    ROOT / "build/windows-amd64/helm_sdk.dll",
]
LEGAL = re.compile(r"^(?:LICENSE|LICENCE|COPYING|NOTICE|COPYRIGHT|PATENTS)(?:$|[_.-])", re.I)
EXCLUDED = {"testdata", "fixtures", "examples", "example", "tests", ".github"}
RUNTIME_URLS = {
    "mingw-w64-v14.0.0-runtime.txt": "https://github.com/mingw-w64/mingw-w64/blob/v14.0.0/COPYING.MinGW-w64-runtime/COPYING.MinGW-w64-runtime.txt",
    "mingw-w64-v14.0.0-winpthreads.txt": "https://github.com/mingw-w64/mingw-w64/blob/v14.0.0/mingw-w64-libraries/winpthreads/COPYING",
    "gcc-16.2.0-COPYING3.txt": "https://github.com/gcc-mirror/gcc/blob/releases/gcc-16.2.0/COPYING3",
    "gcc-16.2.0-COPYING.RUNTIME.txt": "https://github.com/gcc-mirror/gcc/blob/releases/gcc-16.2.0/COPYING.RUNTIME",
    "ubuntu-libgcc-15-copyright.txt": "https://packages.ubuntu.com/search?keywords=libgcc-15-dev",
}


def go(*args: str) -> str:
    return subprocess.check_output(["go", *args], text=True, encoding="utf-8", cwd=ROOT).strip()


def sha(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def file_sha(path: pathlib.Path) -> str:
    with path.open("rb") as f:
        return hashlib.file_digest(f, "sha256").hexdigest()


def escaped(path: str) -> str:
    return re.sub("[A-Z]", lambda m: "!" + m[0].lower(), path)


def legal_files(base: pathlib.Path):
    for f in sorted(base.rglob("*"), key=lambda p: p.as_posix().lower()):
        rel = f.relative_to(base)
        if any(part.lower() in EXCLUDED for part in rel.parts[:-1]):
            continue
        if f.is_file() and LEGAL.search(f.name) and f.suffix.lower() not in {".go", ".c", ".h", ".py", ".sh"}:
            yield f


def platform_runtime(os_name, arch, compiler):
    """Return pinned or installed legal files and the actual compiler version."""
    version = subprocess.check_output([compiler, "--version"], text=True, encoding="utf-8", errors="replace").strip()
    triple = subprocess.check_output([compiler, "-dumpmachine"], text=True, encoding="utf-8", errors="replace").strip()
    expected = ("x86_64",) if arch == "amd64" else ("aarch64", "arm64")
    if not triple.startswith(expected):
        raise RuntimeError(f"C compiler target mismatch: {triple}")
    runtime_dir = ROOT / "license-sources/runtime"
    if os_name == "windows":
        if arch == "amd64":
            if "16.2.0" not in version or "mingw" not in triple:
                raise RuntimeError("Windows amd64 requires the pinned w64devkit v2.9.1")
            sources = {n: url for n, url in RUNTIME_URLS.items() if not n.startswith("ubuntu-")}
            source = "https://github.com/skeeto/w64devkit/tree/v2.9.1"
            archive_sha = "9208c19755cd4964b7915b9afcf02c66d493a4c870c4b3e83f6c538d9c1237a5"
        else:
            if "23.1.8" not in version or not ("windows" in triple or "mingw" in triple):
                raise RuntimeError("Windows arm64 requires the pinned llvm-mingw 20261215 toolchain")
            sources = {
                "llvm-23.1.8-compiler-rt.txt": "https://github.com/llvm/llvm-project/blob/llvmorg-23.1.8/compiler-rt/LICENSE.TXT",
                "llvm-23.1.8-llvm.txt": "https://github.com/llvm/llvm-project/blob/llvmorg-23.1.8/llvm/LICENSE.TXT",
                "llvm-mingw-20261215-mingw-runtime.txt": "https://github.com/mingw-w64/mingw-w64/blob/6bbf64ca2c67b4571e8bd46024f6cdfe2f9c4875/COPYING.MinGW-w64-runtime/COPYING.MinGW-w64-runtime.txt",
                "llvm-mingw-20261215-winpthreads.txt": "https://github.com/mingw-w64/mingw-w64/blob/6bbf64ca2c67b4571e8bd46024f6cdfe2f9c4875/mingw-w64-libraries/winpthreads/COPYING",
            }
            source = "https://github.com/mstorsjo/llvm-mingw/tree/20261215"
            archive_sha = "229e7ee3a76c1a8a1814691508bbd1671976262f7b63b9c260aeac3bad047bc6"
        files = [(runtime_dir / n, runtime_dir, url) for n, url in sorted(sources.items())]
    elif os_name == "darwin":
        if arch == "arm64":
            if "clang version 20.1.8" not in version or "apple-darwin" not in triple:
                raise RuntimeError("macOS arm64 requires the runner-image Homebrew LLVM 20.1.8 compiler")
            sources = {
                "llvm-20.1.8-compiler-rt.txt": "https://github.com/llvm/llvm-project/blob/llvmorg-20.1.8/compiler-rt/LICENSE.TXT",
                "llvm-20.1.8-llvm.txt": "https://github.com/llvm/llvm-project/blob/llvmorg-20.1.8/llvm/LICENSE.TXT",
            }
            source = "https://github.com/llvm/llvm-project/tree/llvmorg-20.1.8"
        else:
            if "clang version 18.1.8" not in version or "apple-darwin" not in triple:
                raise RuntimeError("macOS amd64 requires the runner-image Homebrew LLVM 18.1.8 compiler")
            sources = {
                "llvm-18.1.8-compiler-rt.txt": "https://github.com/llvm/llvm-project/blob/llvmorg-18.1.8/compiler-rt/LICENSE.TXT",
                "llvm-18.1.8-llvm.txt": "https://github.com/llvm/llvm-project/blob/llvmorg-18.1.8/llvm/LICENSE.TXT",
            }
            source = "https://github.com/llvm/llvm-project/tree/llvmorg-18.1.8"
        files = [(runtime_dir / n, runtime_dir, url) for n, url in sorted(sources.items())]
        archive_sha = None
    elif os_name == "linux":
        libgcc = subprocess.check_output([compiler, "-print-libgcc-file-name"], text=True, encoding="utf-8").strip()
        owner = subprocess.check_output(["dpkg-query", "-S", libgcc], text=True, encoding="utf-8").strip()
        package = owner.split(": ", 1)[0]
        package_name = package.split(":", 1)[0]
        pkgver = subprocess.check_output(["dpkg-query", "-W", "-f=${Version}", package], text=True, encoding="utf-8").strip()
        copyright_file = pathlib.Path("/usr/share/doc") / package_name / "copyright"
        source = f"https://packages.ubuntu.com/search?keywords={package_name}"
        files = [(copyright_file, copyright_file.parent, source)]
        archive_sha = None
    else:
        raise RuntimeError("Unknown native platform")
    info = {"compilerVersion": version, "targetTriple": triple, "source": source}
    if archive_sha:
        info["compilerArchiveSha256"] = archive_sha
    if os_name == "linux":
        info["runtimePackage"] = package
        info["runtimePackageVersion"] = pkgver
    return files, info


def dependency_membership(builds):
    """Exact modules per platform; platform-specific dependencies may differ."""
    membership = {}
    versions = {}
    platforms = set()
    for build in builds:
        settings = {s["Key"]: s.get("Value", "") for s in build["Settings"]}
        platform = f'{settings["GOOS"]}-{settings["GOARCH"]}'
        if platform in platforms:
            raise RuntimeError("Duplicate native build platform.")
        platforms.add(platform)
        for dependency in build["Deps"]:
            if dependency.get("Replace"):
                raise RuntimeError("Replaced dependencies require manual notice inventory.")
            key = (dependency["Path"], dependency["Version"], dependency["Sum"])
            if versions.setdefault(key[0], key[1:]) != key[1:]:
                raise RuntimeError("Conflicting module versions/checksums across native builds.")
            members = membership.setdefault(key, set())
            if platform in members:
                raise RuntimeError("Duplicate module in native build metadata.")
            members.add(platform)
    return membership


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--platform", choices=[f"{os}-{arch}" for os in NAMES for arch in ("amd64", "arm64")])
    parser.add_argument("--compiler", help="Path to actual compiler used for the platform build")
    args = parser.parse_args()
    if args.platform:
        if not args.compiler:
            parser.error("--platform requires --compiler")
        os_name, arch = args.platform.split("-")
        output = ROOT / "build" / args.platform
        binaries = [output / NAMES[os_name]]
    else:
        if args.compiler:
            parser.error("--compiler requires --platform")
        output, binaries = ROOT, BINARIES
    builds = [json.loads(go("version", "-m", "-json", str(b))) for b in binaries]
    membership = dependency_membership(builds)
    if not all(b["GoVersion"] == builds[0]["GoVersion"] for b in builds):
        raise RuntimeError("Platform builds have different Go toolchains; review separately.")
    ver = builds[0]["GoVersion"]
    if go("env", "GOVERSION") != ver:
        raise RuntimeError("Use the Go toolchain matching the native binaries.")
    modcache = pathlib.Path(go("env", "GOMODCACHE"))
    goroot = pathlib.Path(go("env", "GOROOT"))
    texts: dict[str, tuple[bytes, list[str]]] = {}

    def record(f, base, label):
        data = f.read_bytes()
        dig = sha(data)
        relative = f.relative_to(base).as_posix()
        texts.setdefault(dig, (data, []))[1].append(f"{label}: {relative}")
        return {"path": relative, "textSha256": dig}

    modules = []
    for path, version, modsum in sorted(membership):
        base = modcache / (escaped(path) + "@" + version)
        if not base.is_dir():
            raise RuntimeError(f"Module not in local cache: {path}@{version}")
        files = [record(f, base, f"{path}@{version}") for f in legal_files(base)]
        if not files or not any("/" not in f["path"] for f in files):
            raise RuntimeError(f"No module-root license discovered: {path}@{version}")
        modules.append({"path": path, "version": version, "goSum": modsum,
                        "source": f"https://proxy.golang.org/{escaped(path)}/@v/{version}.zip",
                        "legalFiles": files})
        if not args.platform:
            modules[-1]["linkedPlatforms"] = sorted(membership[(path, version, modsum)])
    go_files = [goroot / "LICENSE", goroot / "PATENTS"]
    go_files.extend(legal_files(goroot / "src/vendor"))
    go_files.extend(legal_files(goroot / "src/crypto"))
    go_legal = [record(f, goroot, ver) for f in sorted(go_files)]
    if args.platform:
        runtime_files, toolchain = platform_runtime(os_name, arch, args.compiler)
    else:
        runtime_dir = ROOT / "license-sources/runtime"
        runtime_files = [(runtime_dir / n, runtime_dir, url) for n, url in sorted(RUNTIME_URLS.items())]
        toolchain = None
    runtime = [{**record(file, base, "C runtime"), "source": url} for file, base, url in runtime_files]
    artifacts = []
    for binary, build in zip(binaries, builds):
        settings = {s["Key"]: s.get("Value", "") for s in build["Settings"]}
        digest = file_sha(binary)
        if pathlib.Path(str(binary) + ".sha256").read_bytes() != (digest + "\n").encode("ascii"):
            raise RuntimeError(f"Missing or mismatched checksum sidecar: {binary.name}")
        artifacts.append({"os": settings["GOOS"], "arch": settings["GOARCH"],
                          "file": binary.name, "sha256": digest})
    metadata = {"scope": "native libraries only; Java dependencies tracked separately",
                "goToolchain": {"version": ver, "source": f"https://go.dev/dl/{ver}.src.tar.gz", "legalFiles": go_legal},
                "artifacts": artifacts, "goModules": modules, "cRuntimeNoticeFiles": runtime}
    if args.platform:
        if len(artifacts) != 1 or f"{artifacts[0]['os']}-{artifacts[0]['arch']}" != args.platform:
            raise RuntimeError("Platform-specific notice metadata does not match the binary")
        metadata["nativeToolchain"] = toolchain
    (output / "dependency-metadata.json").write_text(json.dumps(metadata, ensure_ascii=False, indent=2) + "\n", encoding="utf-8", newline="\n")
    preamble = """THIRD-PARTY NOTICES FOR THE HELM SDK JAVA NATIVE LIBRARIES

Scope: native Windows and Linux x86-64 binaries; Go modules extracted from
their actual build information. The combined inventory identifies each module's linked platforms.
Platform-specific classifier notices still contain only their own linked modules.
This is a conservative source-file inventory,
not an automated legal determination. It includes nested module notices that
may apply to non-linked code; the Java dependencies are covered separately.
For exact module versions, legal source file paths, source downloads, binary
checksums and notice-text digests, see dependency-metadata.json.

Go standard library/runtime and selected vendored notices are included.
Windows uses GCC 16.2.0 and MinGW-w64 14.0.0 from w64devkit v2.9.1:
https://github.com/skeeto/w64devkit/tree/v2.9.1
The MinGW-w64 runtime and winpthreads texts identified by that release's
build recipe, GPLv3 and GCC Runtime Library Exception 3.1 are included.
Linux was built with Ubuntu GCC 15.2.0; its libgcc development package
copyright notice is included. System DLLs and glibc are not redistributed.

filepath-securejoin publishes both BSD-3-Clause and MPL-2.0 terms; the
root and internal/consts package used by the pinned Helm build carry BSD
file headers. Both license texts and the source archive link are provided
for conservative notice coverage. Review package selection and C compiler
runtime redistribution terms for any new platform/compiler/dependency.

The following source notices are reproduced with original attribution;
identical original byte sequences are included once with all references.
"""
    if args.platform:
        preamble = f"""THIRD-PARTY NOTICES FOR HELM SDK JAVA NATIVE: {args.platform}

These notices are derived from the actual native binary's linked Go modules,
Go toolchain, and the recorded C toolchain. Compiler version:
{toolchain["compilerVersion"]}
Target: {toolchain["targetTriple"]}
Toolchain source: {toolchain["source"]}

See dependency-metadata.json for the exact source URLs, module versions,
binary checksum, notice-text digests, and C toolchain identity.
This inventory does not constitute legal certification and may include
notices for unlinked code in the same source module. It covers native
components only, not Java dependencies. System libraries are not bundled.
Identical original notice texts appear once with all references.
"""
    with (output / "THIRD-PARTY-NOTICES.txt").open("wb") as out:
        out.write(preamble.encode("utf-8"))
        for digest, (data, labels) in sorted(texts.items()):
            out.write(("\n" + "=" * 72 + f"\nSHA-256: {digest}\n" +
                       "\n".join(labels) + "\n" + "-" * 72 + "\n").encode("utf-8"))
            out.write(data + b"\n")
    print(f"Wrote notices: {len(modules)} modules, {len(texts)} distinct notice texts, {len(artifacts)} native libraries.")


if __name__ == "__main__":
    main()
