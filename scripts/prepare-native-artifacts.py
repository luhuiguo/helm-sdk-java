#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0

"""Stage exact verified native resources for Maven classifier JARs; no network."""
from __future__ import annotations

import argparse
import hashlib
import json
from pathlib import Path
import re
import shutil
import struct
import xml.etree.ElementTree as ET
import zipfile

ROOT = Path(__file__).resolve().parents[1]
PLATFORMS = {
    f"{os}-{arch}": lib
    for os, lib in (("linux", "libhelm_sdk.so"), ("windows", "helm_sdk.dll"), ("darwin", "libhelm_sdk.dylib"))
    for arch in ("amd64", "arm64")
}
NS = {"m": "http://maven.apache.org/POM/4.0.0"}


def file_sha(path: Path) -> str:
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def require_file(path: Path) -> Path:
    if path.is_symlink() or not path.is_file():
        raise ValueError(f"Missing/nonregular file: {path}")
    return path


def validate_architecture(path: Path, platform: str) -> None:
    os, arch = platform.split("-")
    with path.open("rb") as stream:
        header = stream.read(64)
        if len(header) < 64:
            raise ValueError(f"Truncated library: {path}")
        if os == "linux":
            expected = {"amd64": 62, "arm64": 183}[arch]
            valid = header[:6] == b"\x7fELF\x02\x01" and struct.unpack_from("<HH", header, 16) == (3, expected)
        elif os == "windows":
            expected = {"amd64": 0x8664, "arm64": 0xAA64}[arch]
            offset = struct.unpack_from("<I", header, 60)[0]
            if header[:2] != b"MZ" or offset < 64 or offset > 1 << 20:
                raise ValueError(f"Invalid PE header: {path}")
            stream.seek(offset)
            pe = stream.read(24)
            valid = len(pe) == 24 and pe[:4] == b"PE\0\0" and struct.unpack_from("<H", pe, 4)[0] == expected and bool(struct.unpack_from("<H", pe, 22)[0] & 0x2000)
        else:
            expected = {"amd64": 0x01000007, "arm64": 0x0100000C}[arch]
            valid = header[:4] == b"\xcf\xfa\xed\xfe" and struct.unpack_from("<I", header, 4)[0] == expected and struct.unpack_from("<I", header, 12)[0] == 6
    if not valid:
        raise ValueError(f"Native library architecture/type does not match {platform}: {path}")


def expected_module_name(platform: str) -> str:
    os_name, arch = platform.split("-")
    return f"com.luhuiguo.helm.runtime.{os_name}.{arch}"


def read_manifest_header(archive: zipfile.ZipFile, header: str) -> str | None:
    if "META-INF/MANIFEST.MF" not in archive.namelist():
        return None
    raw = archive.read("META-INF/MANIFEST.MF").decode("utf-8", errors="replace")
    unfolded: list[str] = []
    for line in raw.splitlines():
        if line.startswith(" ") and unfolded:
            unfolded[-1] += line[1:]
        else:
            unfolded.append(line)
    prefix = f"{header}:"
    for line in unfolded:
        if line.startswith(prefix):
            return line[len(prefix):].strip()
    return None


def stage(platform: str, version: str, verify_only: bool, release: bool = False) -> None:
    library = PLATFORMS[platform]
    build = ROOT / "native" / "build" / platform
    native = require_file(build / library)
    sidecar = require_file(build / f"{library}.sha256")
    digest = file_sha(native)
    if sidecar.read_bytes() != (digest + "\n").encode("ascii"):
        raise ValueError(f"SHA-256 sidecar does not match {platform}")
    validate_architecture(native, platform)
    os, arch = platform.split("-")
    per_platform = (build / "THIRD-PARTY-NOTICES.txt", build / "dependency-metadata.json")
    fallback = (ROOT / "native" / "THIRD-PARTY-NOTICES.txt", ROOT / "native" / "dependency-metadata.json")
    if release:
        # Releases must always carry isolated per-platform notices and nativeToolchain provenance.
        notice, metadata = map(require_file, per_platform)
    elif any(p.exists() for p in per_platform):
        notice, metadata = map(require_file, per_platform)
    else:
        notice, metadata = map(require_file, fallback)
    data = json.loads(metadata.read_text(encoding="utf-8"))
    matches = [a for a in data.get("artifacts", []) if (a.get("os"), a.get("arch"), a.get("file"), a.get("sha256")) == (os, arch, library, digest)]
    if len(matches) != 1 or not data.get("goModules") or not data.get("goToolchain") or notice.stat().st_size == 0:
        raise ValueError(f"License/dependency metadata does not prove exact {platform} binary")
    if release and (len(data.get("artifacts", [])) != 1 or not data.get("nativeToolchain")):
        raise ValueError(f"Release metadata for {platform} must be single-platform and record nativeToolchain")
    dest = ROOT / "native" / "build" / "maven-staging" / platform
    marker = f"groupId=com.luhuiguo.helm\nartifactId=helm-sdk-java\nversion={version}\nclassifier=native-{platform}\n".encode("ascii")
    prefix = f"META-INF/helm-sdk/native/{platform}"
    sources = {f"{prefix}/{library}": native, f"{prefix}/{library}.sha256": sidecar, "META-INF/LICENSE": require_file(ROOT / "LICENSE"), "META-INF/THIRD-PARTY-NOTICES.txt": notice, "META-INF/dependency-metadata.json": metadata}
    marker_name = f"{prefix}/sdk.properties"
    expected = set(sources) | {marker_name}
    if dest.exists():
        if dest.is_symlink():
            raise ValueError(f"Unsafe staging directory {dest}")
        for child in dest.rglob("*"):
            if child.is_symlink() or (child.is_file() and child.relative_to(dest).as_posix() not in expected):
                raise ValueError(f"Unexpected staging resource {child}")
    if not verify_only:
        for rel, src in sources.items():
            target = dest / rel
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(src, target)
        (dest / marker_name).write_bytes(marker)
    for rel, src in sources.items():
        if file_sha(require_file(dest / rel)) != file_sha(src):
            raise ValueError(f"Staging checksum mismatch: {platform}/{rel}")
    if require_file(dest / marker_name).read_bytes() != marker:
        raise ValueError(f"Staging version marker mismatch: {platform}")
    print(f"{platform}: {digest}, verified native resource staging")


def validate_aggregate(version: str) -> None:
    all_pom = ET.parse(ROOT / "all" / "pom.xml").getroot()
    if (all_pom.findtext("m:groupId", namespaces=NS), all_pom.findtext("m:artifactId", namespaces=NS), all_pom.findtext("m:version", namespaces=NS), all_pom.findtext("m:packaging", namespaces=NS)) != ("com.luhuiguo.helm", "helm-sdk-java-all", version, "pom"):
        raise ValueError("Aggregate POM coordinates/version/packaging must match the core")
    actual = []
    for dep in all_pom.findall("m:dependencies/m:dependency", NS):
        actual.append((dep.findtext("m:groupId", namespaces=NS), dep.findtext("m:artifactId", namespaces=NS), dep.findtext("m:version", namespaces=NS), dep.findtext("m:classifier", namespaces=NS)))
    expected = [("${project.groupId}", "helm-sdk-java", "${project.version}", classifier) for classifier in [None, *(f"native-{p}" for p in PLATFORMS)]]
    if sorted(actual, key=str) != sorted(expected, key=str):
        raise ValueError("Aggregate POM must depend on exactly the matching core and all six classifiers")


def zip_file_sha(archive: zipfile.ZipFile, name: str) -> str:
    with archive.open(name) as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def verify_jars(platforms: list[str], version: str, release: bool) -> None:
    prefix = f"helm-sdk-java-{version}"
    target = ROOT / "target"
    with zipfile.ZipFile(require_file(target / f"{prefix}.jar")) as core:
        names = core.namelist()
        if len(names) != len(set(names)) or any(n.startswith("META-INF/helm-sdk/native/") or n.lower().endswith((".dll", ".so", ".dylib")) for n in names):
            raise ValueError("Core JAR contains duplicate entries or native binaries")
        if any(n.startswith(("tools/jackson/", "com/fasterxml/jackson/", "com/luhuiguo/helm/internal/shaded/")) for n in names):
            raise ValueError("Core JAR contains unexpected third-party or shaded Jackson classes")
        core_mod = read_manifest_header(core, "Automatic-Module-Name")
        if core_mod != "com.luhuiguo.helm":
            raise ValueError(f"Core JAR Automatic-Module-Name mismatch: {core_mod}")
        expected = f"groupId=com.luhuiguo.helm\nartifactId=helm-sdk-java\nversion={version}\n"
        if core.read("META-INF/helm-sdk/sdk.properties").decode("ascii").splitlines() != expected.splitlines():
            raise ValueError("Core JAR version marker mismatch")
    for platform in platforms:
        staged = ROOT / "native" / "build" / "maven-staging" / platform
        exact_files = {p.relative_to(staged).as_posix(): p for p in staged.rglob("*") if p.is_file()}
        with zipfile.ZipFile(require_file(target / f"{prefix}-native-{platform}.jar")) as companion:
            names = companion.namelist()
            if len(names) != len(set(names)):
                raise ValueError(f"Duplicate JAR entries: {platform}")
            comp_mod = read_manifest_header(companion, "Automatic-Module-Name")
            if comp_mod != expected_module_name(platform):
                raise ValueError(f"Companion JAR Automatic-Module-Name mismatch for {platform}: {comp_mod}")
            actual_files = {n for n in names if not n.endswith("/")}
            allowed_extras = {"META-INF/MANIFEST.MF", "META-INF/maven/com.luhuiguo.helm/helm-sdk-java/pom.xml", "META-INF/maven/com.luhuiguo.helm/helm-sdk-java/pom.properties"}
            if not set(exact_files) <= actual_files or actual_files - set(exact_files) - allowed_extras:
                raise ValueError(f"Unexpected or missing companion JAR resources: {platform}")
            for name, path in exact_files.items():
                if zip_file_sha(companion, name) != file_sha(path):
                    raise ValueError(f"Packaged JAR checksum mismatch: {platform}/{name}")
        print(f"{platform}: exact packaged classifier JAR verified")
    if release:
        for suffix in ("sources", "javadoc"):
            with zipfile.ZipFile(require_file(target / f"{prefix}-{suffix}.jar")) as info:
                if not any(n.endswith(".java" if suffix == "sources" else ".html") for n in info.namelist()):
                    raise ValueError(f"Absent {suffix} content in release archive")


def main() -> None:
    pom = ET.parse(ROOT / "pom.xml").getroot()
    version = pom.findtext("m:version", namespaces=NS)
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--version", default=version)
    parser.add_argument("--platform", action="append", choices=PLATFORMS)
    parser.add_argument("--verify-only", action="store_true")
    parser.add_argument("--verify-jars", action="store_true")
    parser.add_argument("--release", action="store_true")
    args = parser.parse_args()
    if args.version != version or not re.fullmatch(r"[0-9][0-9A-Za-z.+-]*", args.version or ""):
        raise SystemExit("Version must match the Maven project version")
    selected = list(dict.fromkeys(args.platform or PLATFORMS))
    if args.release and (set(selected) != set(PLATFORMS) or args.version.endswith("-SNAPSHOT")):
        raise SystemExit("Release verification requires a stable version and all six classifiers")
    validate_aggregate(args.version)
    for platform in selected:
        stage(platform, args.version, args.verify_only or args.verify_jars, release=args.release)
    if args.verify_jars:
        verify_jars(selected, args.version, args.release)


if __name__ == "__main__":
    main()
