# SPDX-License-Identifier: Apache-2.0

"""Check or format authored native Go files without touching build artifacts."""

import argparse
import os
from pathlib import Path
import stat
import subprocess
import sys


EXCLUDED = {"build", "dist", "license-sources", "target", "vendor", "third-party", "third_party"}


def is_link(path: Path) -> bool:
    attributes = getattr(path.lstat(), "st_file_attributes", 0)
    return path.is_symlink() or bool(attributes & getattr(stat, "FILE_ATTRIBUTE_REPARSE_POINT", 0))


def source_files(native: Path) -> list[str]:
    if not native.is_dir() or is_link(native):
        raise ValueError(f"Missing or unsafe native directory: {native}")
    native = native.resolve(strict=True)
    files = []
    for directory, subdirectories, filenames in os.walk(native, followlinks=False):
        directory = Path(directory)
        subdirectories[:] = sorted(
            name for name in subdirectories if name not in EXCLUDED and not name.startswith(".")
        )
        if any(is_link(directory / name) for name in subdirectories):
            raise ValueError(f"Linked native source directory: {directory}")
        for name in sorted(filenames):
            if not name.endswith(".go") or name.startswith("."):
                continue
            path = directory / name
            if is_link(path) or not path.is_file() or not path.resolve(strict=True).is_relative_to(native):
                raise ValueError(f"Linked or nonregular native source: {path}")
            files.append(path.relative_to(native).as_posix())
    if not files:
        raise ValueError("No native Go source files found")
    return files


def format_sources(native: Path, files: list[str], apply: bool) -> list[str]:
    differences = []
    for offset in range(0, len(files), 64):
        batch = files[offset : offset + 64]
        # Keep each argument vector bounded on Windows; paths are never passed to a shell.
        if apply:
            subprocess.run(["gofmt", "-w", *batch], cwd=native, check=True)
        result = subprocess.run(
            ["gofmt", "-l", *batch], cwd=native, check=True, capture_output=True, text=True
        )
        differences.extend(result.stdout.splitlines())
    return differences


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apply", action="store_true", help="format only authored Go source files")
    args = parser.parse_args()
    native = Path(__file__).resolve().parents[1] / "native"
    try:
        files = source_files(native)
        differences = format_sources(native, files, args.apply)
    except (ValueError, OSError, subprocess.CalledProcessError) as error:
        print(f"Native formatting check failed: {error}", file=sys.stderr)
        return 1
    if differences:
        print("Go formatting differs; run mise run native:format:", file=sys.stderr)
        print("\n".join(differences), file=sys.stderr)
        return 1
    print(f"Go formatting verified: {len(files)} authored source files.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
