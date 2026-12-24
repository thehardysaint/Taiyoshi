#!/usr/bin/env python3
"""Unit tests for scripts/verify-apk-abis.py (stdlib unittest only)."""

from __future__ import annotations

import tempfile
import unittest
import zipfile
from pathlib import Path

# The script under test is loaded by path at the bottom of this file
# (it has a hyphen in its name, so a plain import is not possible).
verifier = None  # type: ignore[assignment]


def _make_apk(path: Path, abis: list[str], library: str = "libtaiyoshi-engine.so") -> None:
    with zipfile.ZipFile(path, "w") as zf:
        zf.writestr("AndroidManifest.xml", b"\x03\x00\x08\x00\x00\x00\x00\x00")
        for abi in abis:
            zf.writestr(f"lib/{abi}/{library}", b"\x7fELF-fake")


class VerifyApkAbisTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = Path(tempfile.mkdtemp(prefix="taiyoshi-abi-test-"))

    def _build_good_set(self) -> None:
        _make_apk(self.tmp / "Taiyoshi-armv7.apk", ["armeabi-v7a"])
        _make_apk(self.tmp / "Taiyoshi-arm64.apk", ["arm64-v8a"])
        _make_apk(self.tmp / "Taiyoshi-x86.apk", ["x86"])
        _make_apk(self.tmp / "Taiyoshi-x86_64.apk", ["x86_64"])
        _make_apk(
            self.tmp / "Taiyoshi-universal.apk",
            ["armeabi-v7a", "arm64-v8a", "x86", "x86_64"],
        )

    def test_full_set_passes(self) -> None:
        self._build_good_set()
        self.assertEqual(verifier.verify(self.tmp, "libtaiyoshi-engine.so"), [])

    def test_missing_artifact_fails(self) -> None:
        self._build_good_set()
        (self.tmp / "Taiyoshi-x86.apk").unlink()
        errors = verifier.verify(self.tmp, "libtaiyoshi-engine.so")
        self.assertTrue(any("missing artifact: Taiyoshi-x86.apk" in e for e in errors))

    def test_renamed_single_abi_universal_fails(self) -> None:
        """The universal APK must not be a renamed architecture APK."""
        self._build_good_set()
        _make_apk(self.tmp / "Taiyoshi-universal.apk", ["arm64-v8a"])  # wrong
        errors = verifier.verify(self.tmp, "libtaiyoshi-engine.so")
        self.assertTrue(any("universal" in e and "missing ABIs" in e for e in errors))

    def test_wrong_abi_in_architecture_apk_fails(self) -> None:
        self._build_good_set()
        _make_apk(self.tmp / "Taiyoshi-armv7.apk", ["x86"])  # wrong ABI
        errors = verifier.verify(self.tmp, "libtaiyoshi-engine.so")
        self.assertTrue(any("Taiyoshi-armv7.apk" in e for e in errors))

    def test_apk_without_native_library_fails(self) -> None:
        """An APK that would crash on first native call must be rejected."""
        with zipfile.ZipFile(self.tmp / "Taiyoshi-arm64.apk", "w") as zf:
            zf.writestr("AndroidManifest.xml", b"\x03\x00")
            zf.writestr("lib/arm64-v8a/libother.so", b"x")
        errors = verifier.verify(self.tmp, "libtaiyoshi-engine.so")
        self.assertTrue(any("no libtaiyoshi-engine.so" in e for e in errors))

    def test_not_a_zip_fails(self) -> None:
        self._build_good_set()
        (self.tmp / "Taiyoshi-arm64.apk").write_bytes(b"this is not a zip")
        errors = verifier.verify(self.tmp, "libtaiyoshi-engine.so")
        self.assertTrue(any("not a valid zip" in e for e in errors))


# --- loader: import the hyphenated script by path ---------------------------
import importlib.util  # noqa: E402

_spec = importlib.util.spec_from_file_location(
    "verify_apk_abis_shim",
    Path(__file__).with_name("verify-apk-abis.py"),
)
verifier = importlib.util.module_from_spec(_spec)  # type: ignore[assignment]
_spec.loader.exec_module(verifier)  # type: ignore[union-attr]


if __name__ == "__main__":
    unittest.main()
