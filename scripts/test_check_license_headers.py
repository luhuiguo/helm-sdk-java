# SPDX-License-Identifier: Apache-2.0

"""Focused tests for the portable owned-source header policy."""

import importlib.util
from pathlib import Path
import tempfile
import unittest


SPEC = importlib.util.spec_from_file_location(
    "header_policy", Path(__file__).with_name("check-license-headers.py")
)
POLICY = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(POLICY)


class HeaderPolicyTest(unittest.TestCase):
    def test_go_build_constraint_and_cgo_are_unchanged(self):
        source = (
            b"//go:build windows\n\npackage main\n\n"
            b"/*\n#include <stddef.h>\n*/\nimport \"C\"\n\n//export f\n"
        )
        problem, fixed = POLICY.review(source, ".go", "//")
        self.assertEqual("missing SPDX header", problem)
        self.assertEqual(
            b"// SPDX-License-Identifier: Apache-2.0\n\n" + source, fixed
        )
        self.assertEqual((None, None), POLICY.review(fixed, ".go", "//"))

    def test_shebang_and_encoding_stay_first(self):
        prefix = b"#!/usr/bin/env python3\n# coding: utf-8\n"
        source = prefix + b"print('test')\n"
        _, fixed = POLICY.review(source, ".py", "#")
        self.assertEqual(
            prefix + b"# SPDX-License-Identifier: Apache-2.0\n\nprint('test')\n",
            fixed,
        )
        self.assertEqual((None, None), POLICY.review(fixed, ".py", "#"))

    def test_other_licenses_and_duplicate_headers_are_not_rewritten(self):
        for source in (
            b"// SPDX-License-Identifier: MIT\npackage sdk\n",
            b"// Copyright someone\npackage sdk\n",
            b"// SPDX-License-Identifier: Apache-2.0\n// SPDX-License-Identifier: Apache-2.0\n",
            b"// SPDX-License-Identifier: Apache-2.0\n// SPDX-License-Identifier: MIT\n",
        ):
            problem, fixed = POLICY.review(source, ".go", "//")
            self.assertIsNotNone(problem)
            self.assertIsNone(fixed)

    def test_scope_excludes_generated_and_third_party_content(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory).resolve()
            for relative in (
                "native/sdk",
                "native/build",
                "native/license-sources",
                "native/vendor",
                "scripts",
                ".github/workflows",
                "other",
            ):
                (root / relative).mkdir(parents=True)
            expected = {
                "native/sdk/local.go",
                "scripts/local.py",
                ".github/workflows/ci.yml",
            }
            for name in expected | {
                "native/build/generated.go",
                "native/license-sources/upstream.h",
                "native/vendor/upstream.go",
                "other/private.py",
            }:
                (root / name).write_bytes(b"")
            actual = {
                path.relative_to(root).as_posix()
                for path, _ in POLICY.owned_sources(root)
            }
            self.assertEqual(expected, actual)


if __name__ == "__main__":
    unittest.main()
