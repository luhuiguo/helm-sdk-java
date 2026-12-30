# SPDX-License-Identifier: Apache-2.0

"""Unit tests for verify-native.py FFM Surefire report validation."""
from __future__ import annotations

import contextlib
import importlib.util
import io
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

SPEC = importlib.util.spec_from_file_location("verify_native", Path(__file__).with_name("verify-native.py"))
assert SPEC and SPEC.loader
MODULE = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(MODULE)


class VerifyFfmReportTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.reports_dir = self.root / "target" / "surefire-reports"
        self.reports_dir.mkdir(parents=True)
        patcher = patch.object(MODULE, "ROOT", self.root)
        patcher.start()
        self.addCleanup(patcher.stop)

    def write_report(self, filename: str, *, tests: int, errors: int = 0, failures: int = 0, skipped: int = 0):
        xml = (
            f'<testsuite name="{filename}" tests="{tests}" '
            f'errors="{errors}" failures="{failures}" skipped="{skipped}"/>\n'
        )
        (self.reports_dir / filename).write_text(xml, encoding="utf-8")

    def test_rejects_stub_only_surefire_report(self):
        self.write_report("TEST-com.luhuiguo.helm.internal.NativeOwnershipTest.xml", tests=5)
        with self.assertRaisesRegex(RuntimeError, "NativeHelmIntegrationTest"):
            MODULE.verify_ffm_report()

    def test_rejects_missing_reports(self):
        with self.assertRaisesRegex(RuntimeError, "NativeHelmIntegrationTest"):
            MODULE.verify_ffm_report()

    def test_rejects_zero_skipped_or_failed_integration_suite(self):
        for kwargs in (
            {"tests": 0},
            {"tests": 12, "skipped": 1},
            {"tests": 12, "failures": 1},
            {"tests": 12, "errors": 1},
        ):
            self.write_report("TEST-com.luhuiguo.helm.NativeHelmIntegrationTest.xml", **kwargs)
            with self.assertRaises(RuntimeError):
                MODULE.verify_ffm_report()

    def test_counts_real_ffm_and_stub_suites_separately(self):
        self.write_report("TEST-com.luhuiguo.helm.NativeHelmIntegrationTest.xml", tests=13)
        self.write_report("TEST-com.luhuiguo.helm.internal.NativeOwnershipTest.xml", tests=5)
        buf = io.StringIO()
        with contextlib.redirect_stdout(buf):
            integration_count, stub_count = MODULE.verify_ffm_report()
        self.assertEqual((integration_count, stub_count), (13, 5))
        output = buf.getvalue()
        self.assertIn("Verified 13 real Java FFM integration test(s)", output)
        self.assertIn("5 native stub/ownership test(s) separately", output)

    def test_rejects_failed_or_skipped_stub_suite(self):
        self.write_report("TEST-com.luhuiguo.helm.NativeHelmIntegrationTest.xml", tests=13)
        self.write_report("TEST-com.luhuiguo.helm.internal.NativeOwnershipTest.xml", tests=5, skipped=1)
        with self.assertRaisesRegex(RuntimeError, "NativeOwnershipTest"):
            MODULE.verify_ffm_report()


if __name__ == "__main__":
    unittest.main()
