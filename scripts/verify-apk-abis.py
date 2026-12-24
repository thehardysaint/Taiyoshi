#!/usr/bin/env python3
"""Verify ABI coverage of Taiyoshi release APKs.

Checks, for a directory of built APKs:
  * the five expected artifacts exist with the required names;
  * each architecture APK contains exactly its own native library dir;
  * the universal APK genuinely contains ALL four ABI directories
    (it must not be a renamed single-ABI APK);
  * every present ABI contains libtaiyoshi-engine.so (the Rust engine) —
    an APK that launches but crashes on the first native call is exactly
    the failure mode this script exists to prevent.

Usage:
  scripts/verify-apk-abis.py <apk-dir> [--library libtaiyoshi-engine.so]

Exit code 0 when everything checks out, 1 otherwise.
"""

from __future__ import annotations

import argparse
import sys
import zipfile
from pathlib import Path

EXPECTED = {
    "Taiyoshi-armv7.apk": {"armeabi-v7a"},
    "Taiyoshi-arm64.apk": {"arm64-v8a"},
    "Taiyoshi-x86.apk": {"x86"},
    "Taiyoshi-x86_64.apk": {"x86_64"},
    "Taiyoshi-universal.apk": {"armeabi-v7a", "arm64-v8a", "x86", "x86_64"},
}

ALL_ABIS = {"armeabi-v7a", "arm64-v8a", "x86", "x86_64"}


def lib_abis(apk: Path, library: str) -> set[str]:
    """Returns the set of ABIs that contain the given native library."""
    found: set[str] = set()
    with zipfile.ZipFile(apk) as zf:
        for name in zf.namelist():
            if name.startswith("lib/") and name.endswith("/" + library):
                abi = name.split("/")[1]
                found.add(abi)
            elif name.startswith("lib/") and name.rsplit("/", 1)[-1] == library:
                # lib/<abi>/<library>
                parts = name.split("/")
                if len(parts) == 3:
                    found.add(parts[1])
    return found


def verify(apk_dir: Path, library: str) -> list[str]:
    errors: list[str] = []

    for apk_name, expected_abis in EXPECTED.items():
        apk = apk_dir / apk_name
        if not apk.is_file():
            errors.append(f"missing artifact: {apk_name}")
            continue

        try:
            with zipfile.ZipFile(apk) as zf:
                if zf.testzip() is not None:
                    errors.append(f"{apk_name}: corrupt zip entry detected")
                names = zf.namelist()
                if "AndroidManifest.xml" not in names:
                    errors.append(f"{apk_name}: AndroidManifest.xml missing")
        except zipfile.BadZipFile:
            errors.append(f"{apk_name}: not a valid zip/APK")
            continue

        present = lib_abis(apk, library)
        if apk_name == "Taiyoshi-universal.apk":
            missing = ALL_ABIS - present
            if missing:
                errors.append(
                    f"{apk_name}: universal APK missing ABIs {sorted(missing)} "
                    f"(found {sorted(present)}) — it must contain all four"
                )
            extra = present - ALL_ABIS
            if extra:
                errors.append(f"{apk_name}: unexpected ABIs {sorted(extra)}")
        else:
            if present != expected_abis:
                errors.append(
                    f"{apk_name}: expected exactly {sorted(expected_abis)}, "
                    f"found {sorted(present)}"
                )
            if not present:
                errors.append(
                    f"{apk_name}: contains no {library} — the app would crash "
                    "on the first native call"
                )

    return errors


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk_dir", type=Path)
    parser.add_argument("--library", default="libtaiyoshi-engine.so")
    args = parser.parse_args(argv)

    if not args.apk_dir.is_dir():
        print(f"ERROR: {args.apk_dir} is not a directory", file=sys.stderr)
        return 1

    errors = verify(args.apk_dir, args.library)
    if errors:
        print("ABI verification FAILED:", file=sys.stderr)
        for e in errors:
            print(f"  - {e}", file=sys.stderr)
        return 1

    print("ABI verification passed:")
    for apk_name in EXPECTED:
        abis = sorted(lib_abis(args.apk_dir / apk_name, args.library))
        print(f"  {apk_name}: {', '.join(abis)}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
