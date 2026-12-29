# SPDX-License-Identifier: Apache-2.0

"""Unit tests for classifier staging and pre-sign checks (synthetic files only)."""
import hashlib
import importlib.util
import json
from pathlib import Path
import struct
import tempfile
import unittest
from unittest.mock import patch
import zipfile

SPEC = importlib.util.spec_from_file_location("preparer", Path(__file__).with_name("prepare-native-artifacts.py"))
assert SPEC and SPEC.loader
MODULE = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(MODULE)
VERSION, PLATFORM, LIB = "0.1.0-SNAPSHOT", "linux-amd64", "libhelm_sdk.so"


class PackagingTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        patcher = patch.object(MODULE, "ROOT", self.root)
        patcher.start()
        self.addCleanup(patcher.stop)
        self.build = self.root / "native" / "build" / PLATFORM
        self.build.mkdir(parents=True)
        self.stage = self.root / "native" / "build" / "maven-staging" / PLATFORM
        self.target = self.root / "target"
        self.target.mkdir()
        (self.root / "LICENSE").write_text("test license", encoding="utf-8")
        binary = bytearray(64)
        binary[:6] = b"\x7fELF\x02\x01"
        struct.pack_into("<HH", binary, 16, 3, 62)
        (self.build / LIB).write_bytes(binary)
        self.digest = hashlib.sha256(binary).hexdigest()
        (self.build / f"{LIB}.sha256").write_bytes((self.digest + "\n").encode("ascii"))
        (self.build / "THIRD-PARTY-NOTICES.txt").write_text("test notices", encoding="utf-8")
        self.metadata = {
            "artifacts": [{"os": "linux", "arch": "amd64", "file": LIB, "sha256": self.digest}],
            "goModules": [{"version": "fixture"}],
            "goToolchain": {"version": "fixture"},
            "nativeToolchain": {"compilerVersion": "gcc 15"},
        }
        (self.build / "dependency-metadata.json").write_text(json.dumps(self.metadata), encoding="utf-8")

    def make_jars(
        self,
        *,
        core_binary=False,
        tamper_companion=False,
        core_module="com.luhuiguo.helm",
        companion_module="com.luhuiguo.helm.runtime.linux.amd64",
        unrelocated_jackson=False,
    ):
        prefix = self.target / f"helm-sdk-java-{VERSION}"
        marker = f"groupId=com.luhuiguo.helm\nartifactId=helm-sdk-java\nversion={VERSION}\n"
        with zipfile.ZipFile(f"{prefix}.jar", "w") as jar:
            jar.writestr("META-INF/MANIFEST.MF", f"Manifest-Version: 1.0\nAutomatic-Module-Name: {core_module}\n\n")
            jar.writestr("META-INF/helm-sdk/sdk.properties", marker)
            if core_binary:
                jar.writestr("META-INF/helm-sdk/native/extra.so", "unexpected")
            if unrelocated_jackson:
                jar.writestr("tools/jackson/databind/ObjectMapper.class", b"fake")
        with zipfile.ZipFile(f"{prefix}-native-{PLATFORM}.jar", "w") as jar:
            jar.writestr("META-INF/MANIFEST.MF", f"Manifest-Version: 1.0\nAutomatic-Module-Name: {companion_module}\n\n")
            for path in self.stage.rglob("*"):
                if path.is_file():
                    name = path.relative_to(self.stage).as_posix()
                    if tamper_companion and path.name == LIB:
                        jar.writestr(name, b"changed")
                    else:
                        jar.write(path, name)

    def test_exact_staging_and_jars_pass(self):
        MODULE.stage(PLATFORM, VERSION, False, release=True)
        MODULE.stage(PLATFORM, VERSION, True, release=True)
        self.make_jars()
        MODULE.verify_jars([PLATFORM], VERSION, False)

    def test_release_forbids_root_fallback_and_missing_toolchain(self):
        (self.build / "THIRD-PARTY-NOTICES.txt").unlink()
        (self.build / "dependency-metadata.json").unlink()
        (self.root / "native" / "THIRD-PARTY-NOTICES.txt").write_text("root notice", encoding="utf-8")
        (self.root / "native" / "dependency-metadata.json").write_text(json.dumps(self.metadata), encoding="utf-8")
        with self.assertRaisesRegex(ValueError, "Missing"):
            MODULE.stage(PLATFORM, VERSION, False, release=True)

    def test_release_requires_native_toolchain_metadata(self):
        del self.metadata["nativeToolchain"]
        (self.build / "dependency-metadata.json").write_text(json.dumps(self.metadata), encoding="utf-8")
        with self.assertRaisesRegex(ValueError, "nativeToolchain"):
            MODULE.stage(PLATFORM, VERSION, False, release=True)

    def test_reject_wrong_sha(self):
        (self.build / f"{LIB}.sha256").write_text("0" * 64 + "\n", encoding="ascii")
        with self.assertRaisesRegex(ValueError, "SHA-256"):
            MODULE.stage(PLATFORM, VERSION, False)

    def test_reject_wrong_architecture(self):
        with self.assertRaisesRegex(ValueError, "architecture"):
            MODULE.validate_architecture(self.build / LIB, "linux-arm64")

    def test_reject_wrong_license_metadata(self):
        self.metadata["artifacts"][0]["sha256"] = "0" * 64
        (self.build / "dependency-metadata.json").write_text(json.dumps(self.metadata), encoding="utf-8")
        with self.assertRaisesRegex(ValueError, "metadata"):
            MODULE.stage(PLATFORM, VERSION, False)

    def test_reject_stale_staging_version(self):
        MODULE.stage(PLATFORM, VERSION, False)
        with self.assertRaisesRegex(ValueError, "version marker"):
            MODULE.stage(PLATFORM, "0.1.0", True)

    def test_reject_core_binary(self):
        MODULE.stage(PLATFORM, VERSION, False)
        self.make_jars(core_binary=True)
        with self.assertRaisesRegex(ValueError, "Core JAR"):
            MODULE.verify_jars([PLATFORM], VERSION, False)

    def test_reject_unrelocated_jackson(self):
        MODULE.stage(PLATFORM, VERSION, False)
        self.make_jars(unrelocated_jackson=True)
        with self.assertRaisesRegex(ValueError, "unrelocated Jackson"):
            MODULE.verify_jars([PLATFORM], VERSION, False)

    def test_reject_module_name_collision(self):
        MODULE.stage(PLATFORM, VERSION, False)
        self.make_jars(companion_module="com.luhuiguo.helm")
        with self.assertRaisesRegex(ValueError, "Automatic-Module-Name"):
            MODULE.verify_jars([PLATFORM], VERSION, False)

    def test_reject_tampered_companion_jar(self):
        MODULE.stage(PLATFORM, VERSION, False)
        self.make_jars(tamper_companion=True)
        with self.assertRaisesRegex(ValueError, "checksum mismatch"):
            MODULE.verify_jars([PLATFORM], VERSION, False)


if __name__ == "__main__":
    unittest.main()
