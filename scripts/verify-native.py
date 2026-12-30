# SPDX-License-Identifier: Apache-2.0

"""Verify target architecture and native checksum, including actual JVM architecture."""
from __future__ import annotations

import hashlib
import json
import pathlib
import platform
import re
import struct
import subprocess
import sys
import xml.etree.ElementTree as ET

ROOT = pathlib.Path(__file__).resolve().parents[1]
NAMES = {"linux": "libhelm_sdk.so", "darwin": "libhelm_sdk.dylib", "windows": "helm_sdk.dll"}


def run(*args):
    return subprocess.check_output(args, cwd=ROOT, stderr=subprocess.STDOUT, text=True, encoding="utf-8", errors="replace")


def arch_name(value: str) -> str:
    return {"x86_64": "amd64", "x64": "amd64", "amd64": "amd64",
            "arm64": "arm64", "aarch64": "arm64"}.get(value.lower(), value.lower())


def target_arch(path: pathlib.Path, os_name: str) -> str:
    with path.open("rb") as f:
        prefix = f.read(64)
        if os_name == "windows":
            if prefix[:2] != b"MZ":
                raise ValueError("Expected a Windows PE library")
            f.seek(struct.unpack_from("<I", prefix, 60)[0])
            pe = f.read(24)
            if pe[:4] != b"PE\x00\x00" or not (struct.unpack_from("<H", pe, 22)[0] & 0x2000):
                raise ValueError("Expected a PE DLL")
            return {0x8664: "amd64", 0xAA64: "arm64"}[struct.unpack_from("<H", pe, 4)[0]]
        if os_name == "linux":
            if prefix[:6] != b"\x7fELF\x02\x01" or struct.unpack_from("<H", prefix, 16)[0] != 3:
                raise ValueError("Expected a 64-bit little-endian ELF shared library")
            return {62: "amd64", 183: "arm64"}[struct.unpack_from("<H", prefix, 18)[0]]
        if os_name == "darwin":
            if prefix[:4] != b"\xcf\xfa\xed\xfe" or struct.unpack_from("<I", prefix, 12)[0] != 6:
                raise ValueError("Expected a thin 64-bit Mach-O dylib")
            return {0x01000007: "amd64", 0x0100000C: "arm64"}[struct.unpack_from("<I", prefix, 4)[0]]
        raise ValueError(f"Unknown OS {os_name}")


def verify_host(os_name, arch):
    os_actual = platform.system().lower()
    if os_actual != os_name or arch_name(platform.machine()) != arch:
        raise RuntimeError(f"Wrong runner/Python architecture: {os_actual}/{platform.machine()}")
    info = re.findall(r"^\s*os\.arch\s*=\s*(\S+)", run("java", "-XshowSettings:properties", "-version"), re.M)
    if len(info) != 1 or arch_name(info[0]) != arch:
        raise RuntimeError(f"The JVM is not native {arch}: {info}")
    for key, expected in (("GOOS", os_name), ("GOHOSTOS", os_name), ("GOARCH", arch), ("GOHOSTARCH", arch)):
        if run("go", "env", key).strip() != expected:
            raise RuntimeError(f"Wrong Go {key}; refusing cross/emulated CI acceptance")


def verify_binary(os_name, arch):
    binary = ROOT / "native" / "build" / f"{os_name}-{arch}" / NAMES[os_name]
    if target_arch(binary, os_name) != arch:
        raise RuntimeError(f"Incorrect native file machine type for {binary}")
    with binary.open("rb") as f:
        digest = hashlib.file_digest(f, "sha256").hexdigest()
    if pathlib.Path(str(binary) + ".sha256").read_bytes() != (digest + "\n").encode("ascii"):
        raise RuntimeError("Native checksum mismatch")
    build = json.loads(run("go", "version", "-m", "-json", str(binary)))
    settings = {item["Key"]: item.get("Value") for item in build["Settings"]}
    for key, expected in (("GOOS", os_name), ("GOARCH", arch), ("CGO_ENABLED", "1")):
        if settings.get(key) != expected:
            raise RuntimeError(f"Incorrect native Go build metadata {key}")
    # Read the module model, not the presentation of single/grouped requirements.
    mod = json.loads(run("go", "mod", "edit", "-json", str(ROOT / "native/go.mod")))
    helm_requirements = [r for r in mod["Require"] if r["Path"] == "helm.sh/helm/v4"]
    if len(helm_requirements) != 1 or helm_requirements[0].get("Indirect"):
        raise RuntimeError("Missing direct official Helm SDK requirement in go.mod")
    pin = helm_requirements[0]["Version"]
    deps = [d for d in build["Deps"] if d["Path"] == "helm.sh/helm/v4"]
    if len(deps) != 1 or deps[0]["Version"] != pin or deps[0].get("Replace"):
        raise RuntimeError("Native Helm SDK module does not match go.mod")
    if os_name == "darwin":
        linked = run("otool", "-L", str(binary)).splitlines()[1:]
        # A non-system dylib would make the extracted library nonportable.
        # otool also lists the dylib's own install name, which is not a dependency.
        own = run("otool", "-D", str(binary)).splitlines()[-1].strip()
        for line in linked:
            name = line.strip().split(" (", 1)[0]
            if name != own and not name.startswith(("/usr/lib/", "/System/Library/")):
                raise RuntimeError(f"Unexpected non-system dylib dependency: {name}")
    print(f"Verified {os_name}/{arch}: {binary.name}, SHA-256={digest}, Helm {pin}")


def verify_linked_libraries(os_name, arch):
    binary = ROOT / "native" / "build" / f"{os_name}-{arch}" / NAMES[os_name]
    if os_name == "windows":
        import shutil
        inspector = shutil.which("llvm-objdump") or shutil.which("objdump")
        if not inspector:
            raise RuntimeError("The pinned Windows toolchain's object inspector is missing")
        names = {name.lower() for name in re.findall(r"DLL Name:\s*([^\s]+)", run(inspector, "-p", str(binary)))}
        system = {"kernel32.dll", "kernelbase.dll", "msvcrt.dll", "ucrtbase.dll", "ntdll.dll",
                  "advapi32.dll", "bcrypt.dll", "crypt32.dll", "ncrypt.dll", "secur32.dll",
                  "ws2_32.dll", "iphlpapi.dll", "user32.dll", "shell32.dll", "ole32.dll",
                  "oleaut32.dll", "version.dll", "dbghelp.dll", "psapi.dll", "winmm.dll"}
        unexpected = names - system
        if not names or any(not name.startswith(("api-ms-win-", "ext-ms-win-")) for name in unexpected):
            raise RuntimeError(f"Unexpected Windows DLL imports (or inspection failed): {sorted(names)}")
    elif os_name == "linux":
        names = set(re.findall(r"\(NEEDED\).*?\[([^\]]+)\]", run("readelf", "-d", str(binary))))
        system = {"libc.so.6", "libpthread.so.0", "libdl.so.2", "librt.so.1", "libm.so.6", "libgcc_s.so.1",
                  "ld-linux-x86-64.so.2", "ld-linux-aarch64.so.1"}
        if not names or names - system:
            raise RuntimeError(f"Unexpected Linux shared-library dependencies: {sorted(names)}")
    else:
        # Mach-O dynamic dependencies have already been checked by verify_binary.
        names = set()
    if names:
        print("Linked system libraries:", ", ".join(sorted(names)))

REQUIRED_FFM_REPORT = "TEST-com.luhuiguo.helm.NativeHelmIntegrationTest.xml"


def _parse_passing_suite(report: pathlib.Path) -> int:
    suite = ET.parse(report).getroot()
    tests = int(suite.attrib["tests"])
    if tests < 1 or any(int(suite.attrib.get(k, 0)) for k in ("errors", "failures", "skipped")):
        raise RuntimeError(f"Java native test suite failed or skipped tests: {report.name}")
    return tests


def verify_ffm_report():
    reports_dir = ROOT / "target/surefire-reports"
    integration_report = reports_dir / REQUIRED_FFM_REPORT
    if not integration_report.is_file():
        raise RuntimeError(f"Missing required real FFM integration report: {REQUIRED_FFM_REPORT}")
    integration_tests = _parse_passing_suite(integration_report)

    stub_reports = [
        report
        for report in sorted(reports_dir.glob("TEST-com.luhuiguo.helm.*Native*Test.xml"))
        if report.name != REQUIRED_FFM_REPORT
    ]
    stub_tests = 0
    for report in stub_reports:
        stub_tests += _parse_passing_suite(report)

    summary = f"Verified {integration_tests} real Java FFM integration test(s) ({REQUIRED_FFM_REPORT})"
    if stub_reports:
        summary += (
            f"; verified {stub_tests} native stub/ownership test(s) separately "
            f"across {len(stub_reports)} report(s)"
        )
    print(summary)
    return integration_tests, stub_tests


if __name__ == "__main__":
    mode, os_name, arch = sys.argv[1:]
    assert os_name in NAMES and arch in {"amd64", "arm64"}
    if mode == "host":
        verify_host(os_name, arch)
    elif mode == "binary":
        verify_host(os_name, arch)
        verify_binary(os_name, arch)
    elif mode == "linked":
        verify_linked_libraries(os_name, arch)
    elif mode == "ffm":
        verify_ffm_report()
    else:
        raise ValueError(f"Unknown mode: {mode}")
