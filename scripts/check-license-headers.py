# SPDX-License-Identifier: Apache-2.0

"""Check or add SPDX headers to authored non-Java source files only."""

import argparse
import os
from pathlib import Path
import re
import stat
import sys


ROOT = Path(__file__).resolve().parents[1]
IDENTIFIER = "SPDX-License-Identifier: Apache-2.0"
SCOPES = {
    "native": {".go": "//", ".c": "//", ".h": "//", ".py": "#"},
    "scripts": {".py": "#", ".sh": "#", ".ps1": "#"},
    ".github/workflows": {".yaml": "#", ".yml": "#"},
}
# These are never owned source targets. In particular, the original legal
# texts in native/license-sources and generated binaries must be byte-exact.
EXCLUDED_DIRS = {
    ".git",
    "__pycache__",
    "build",
    "target",
    "license-sources",
    "vendor",
    "third-party",
    "third_party",
}
CODING = re.compile(rb"^[ \t\f]*#.*?coding[:=][ \t]*[-_.a-zA-Z0-9]+")
LICENSE_COMMENT = re.compile(
    rb"^\s*(?://|#|/\*|\*)\s*(?:SPDX-License-Identifier\s*:|Copyright\b|Licensed under\b)",
    re.IGNORECASE,
)


def link(path: Path) -> bool:
    # Windows junctions and other reparse points also fail closed on Python 3.11.
    attributes = getattr(path.lstat(), "st_file_attributes", 0)
    return path.is_symlink() or bool(attributes & getattr(stat, "FILE_ATTRIBUTE_REPARSE_POINT", 0))


def owned_sources(root: Path):
    root = root.resolve(strict=True)
    for relative, suffixes in SCOPES.items():
        base = root / relative
        ancestry = (base, *(parent for parent in base.parents if parent != root and parent.is_relative_to(root)))
        if not base.is_dir() or any(link(path) for path in ancestry) or not base.resolve(strict=True).is_relative_to(root):
            raise ValueError(f"Missing or unsafe owned-source directory: {base}")
        for directory, subdirectories, filenames in os.walk(base, followlinks=False):
            directory = Path(directory)
            subdirectories[:] = sorted(
                name for name in subdirectories if name not in EXCLUDED_DIRS
            )
            if any(link(directory / name) for name in subdirectories):
                raise ValueError(f"Linked directory in owned-source scope: {directory}")
            for name in sorted(filenames):
                path = directory / name
                comment = suffixes.get(path.suffix.lower())
                if comment is None:
                    continue
                if link(path) or not path.is_file() or not path.resolve(strict=True).is_relative_to(root):
                    raise ValueError(f"Linked or nonregular owned source: {path}")
                yield path, comment


def review(data: bytes, suffix: str, comment: str):
    """Return (problem, repair); repair=None means no safe automatic fix."""
    if data.startswith(b"\xef\xbb\xbf"):
        return "UTF-8 BOM must be removed explicitly", None
    lines = data.splitlines(keepends=True)
    offset = 1 if lines and lines[0].startswith(b"#!") else 0
    # PEP 263 encoding comments must stay within the first two physical lines.
    if suffix == ".py":
        for index, line in enumerate(lines[:2]):
            if CODING.match(line):
                offset = max(offset, index + 1)
    expected = f"{comment} {IDENTIFIER}".encode("ascii")
    significant = [line.rstrip(b"\r\n") for line in lines]
    matches = [index for index, line in enumerate(significant) if line == expected]
    spdx_lines = [
        index for index, line in enumerate(lines[:40])
        if LICENSE_COMMENT.match(line) and b"SPDX-License-Identifier" in line
    ]
    if matches == [offset] and spdx_lines == [offset]:
        return None, None
    if matches or any(LICENSE_COMMENT.match(line) for line in lines[:40]):
        return "existing license text is misplaced, duplicated, or needs manual review", None

    # Preserve every original byte and executable directive. Go build tags,
    # package documentation, import-C preambles and //export stay intact.
    newline = b"\r\n" if any(line.endswith(b"\r\n") for line in lines[:2]) else b"\n"
    prefix = b"".join(lines[:offset])
    if prefix and not prefix.endswith(b"\n"):
        prefix += newline
    fixed = prefix + expected + newline + newline + b"".join(lines[offset:])
    return "missing SPDX header", fixed


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apply", action="store_true", help="Add missing headers only.")
    args = parser.parse_args()
    count = 0
    changes = []
    problems = []
    for path, comment in owned_sources(ROOT):
        count += 1
        problem, fixed = review(path.read_bytes(), path.suffix.lower(), comment)
        if problem is None:
            continue
        relative = path.relative_to(ROOT).as_posix()
        if args.apply and fixed is not None:
            changes.append((path, fixed))
        else:
            problems.append(f"{relative}: {problem}")
    if problems:
        for problem in problems:
            print(problem, file=sys.stderr)
        return 1
    for path, fixed in changes:
        path.write_bytes(fixed)
    print(f"SPDX headers verified: {count} owned non-Java files; added {len(changes)}.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
