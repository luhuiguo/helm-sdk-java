# SPDX-License-Identifier: Apache-2.0

"""Verify formatting checks and repairs never enter native build or vendor trees."""

import importlib.util
from pathlib import Path
import tempfile
import unittest


SPEC = importlib.util.spec_from_file_location(
    "go_format", Path(__file__).with_name("check-go-format.py")
)
FORMAT = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(FORMAT)


class GoFormatTest(unittest.TestCase):
    def test_excludes_ignored_and_third_party_go_sources(self):
        with tempfile.TemporaryDirectory() as directory:
            native = Path(directory)
            for name in (
                "main.go",
                "sdk/example.go",
                "testdata/mockcluster/main.go",
                "build/backup/old.go",
                "sdk/vendor/external.go",
                "dist/generated.go",
                "license-sources/source.go",
            ):
                path = native / name
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text("package sdk\n", encoding="utf-8")
            self.assertEqual(
                {"main.go", "sdk/example.go", "testdata/mockcluster/main.go"},
                set(FORMAT.source_files(native)),
            )

    def test_check_and_apply_leave_unformatted_backup_unchanged(self):
        with tempfile.TemporaryDirectory() as directory:
            native = Path(directory)
            source = native / "main.go"
            backup = native / "build" / "backup.go"
            backup.parent.mkdir()
            content = b"package sdk\nfunc F( ){ }\n"
            source.write_bytes(content)
            backup.write_bytes(content)
            files = FORMAT.source_files(native)
            self.assertEqual(["main.go"], FORMAT.format_sources(native, files, False))
            self.assertEqual(content, source.read_bytes())
            self.assertEqual([], FORMAT.format_sources(native, files, True))
            self.assertNotEqual(content, source.read_bytes())
            self.assertEqual(content, backup.read_bytes())


if __name__ == "__main__":
    unittest.main()
