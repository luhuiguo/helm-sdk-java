# SPDX-License-Identifier: Apache-2.0

"""Regression tests for combined native module notice inventories."""
import importlib.util
from pathlib import Path
import unittest

SPEC = importlib.util.spec_from_file_location(
    "native_notices", Path(__file__).with_name("generate-native-notices.py")
)
NOTICES = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(NOTICES)


def build(os_name, deps):
    return {
        "Settings": [{"Key": "GOOS", "Value": os_name}, {"Key": "GOARCH", "Value": "amd64"}],
        "Deps": [{"Path": p, "Version": v, "Sum": s} for p, v, s in deps],
    }


class NativeNoticeMembershipTest(unittest.TestCase):
    def test_platform_specific_modules_are_not_attributed_to_other_builds(self):
        common = ("example/shared", "v1", "h1:one")
        windows = ("example/windows", "v1", "h1:two")
        result = NOTICES.dependency_membership([build("linux", [common]), build("windows", [common, windows])])
        self.assertEqual({"linux-amd64", "windows-amd64"}, result[common])
        self.assertEqual({"windows-amd64"}, result[windows])

    def test_shared_path_with_different_version_or_checksum_is_rejected(self):
        common = ("example/shared", "v1", "h1:one")
        for conflicting in [("example/shared", "v2", "h1:two"), ("example/shared", "v1", "h1:two")]:
            with self.subTest(conflicting=conflicting), self.assertRaises(RuntimeError):
                NOTICES.dependency_membership([build("linux", [common]), build("windows", [conflicting])])

    def test_duplicate_platform_or_module_is_rejected(self):
        common = ("example/shared", "v1", "h1:one")
        with self.assertRaises(RuntimeError):
            NOTICES.dependency_membership([build("linux", [common]), build("linux", [common])])
        with self.assertRaises(RuntimeError):
            NOTICES.dependency_membership([build("linux", [common, common])])


if __name__ == "__main__":
    unittest.main()

