#!/usr/bin/env bash
# =============================================================================
# Cross-compiles the Taiyoshi Rust engine for the four Android ABIs and
# stages the shared objects under build/native-libs/<abi>/ where the
# Android Gradle plugin picks them up as jniLibs.
#
# Requirements:
#   ANDROID_NDK_HOME   — Android NDK r25+ (llvm toolchain)
#   cargo + rustup     — with the four Android targets installed:
#       rustup target add armv7-linux-androideabi aarch64-linux-android \
#                        i686-linux-android x86_64-linux-android
#
# Output:
#   build/native-libs/armeabi-v7a/libtaiyoshi-engine.so
#   build/native-libs/arm64-v8a/libtaiyoshi-engine.so
#   build/native-libs/x86/libtaiyoshi-engine.so
#   build/native-libs/x86_64/libtaiyoshi-engine.so
# =============================================================================
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

if [ -z "${ANDROID_NDK_HOME:-}" ]; then
  # Common fallbacks
  for candidate in "$HOME/Android/Sdk/ndk-bundle" "$HOME/Android/Sdk/ndk"/*; do
    if [ -d "${candidate:-}" ]; then ANDROID_NDK_HOME="$candidate"; break; fi
  done
fi
if [ -z "${ANDROID_NDK_HOME:-}" ] || [ ! -d "$ANDROID_NDK_HOME" ]; then
  echo "ERROR: ANDROID_NDK_HOME is not set and no NDK was found." >&2
  exit 1
fi

command -v cargo >/dev/null 2>&1 || { echo "ERROR: cargo not found on PATH" >&2; exit 1; }

case "$(uname -s)" in
  Linux)  HOST_TAG="linux-x86_64" ;;
  Darwin) HOST_TAG="darwin-x86_64" ;;
  *) echo "ERROR: unsupported host $(uname -s)" >&2; exit 1 ;;
esac
TOOLCHAIN="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/$HOST_TAG/bin"
[ -d "$TOOLCHAIN" ] || { echo "ERROR: NDK llvm toolchain missing at $TOOLCHAIN" >&2; exit 1; }

MANIFEST="native/taiyoshi-engine/Cargo.toml"
OUT_ROOT="build/native-libs"

# rust-triple : abi : clang triple-prefix (API level 21 = minSdk)
TARGETS=(
  "armv7-linux-androideabi:armeabi-v7a:armv7a-linux-androideabi"
  "aarch64-linux-android:arm64-v8a:aarch64-linux-android"
  "i686-linux-android:x86:i686-linux-android"
  "x86_64-linux-android:x86_64:x86_64-linux-android"
)

MIN_SDK=21

for entry in "${TARGETS[@]}"; do
  IFS=':' read -r triple abi clang_triple <<< "$entry"
  linker="$TOOLCHAIN/${clang_triple}${MIN_SDK}-clang"
  [ -x "$linker" ] || { echo "ERROR: linker not found: $linker" >&2; exit 1; }

  env_var="CARGO_TARGET_$(echo "$triple" | tr '[:lower:]-' '[:upper:]_')_LINKER"
  echo "==> Building $triple ($abi)"
  env "$env_var="$linker" \
    cargo build --manifest-path "$MANIFEST" --target "$triple" --release --quiet

  so="native/taiyoshi-engine/target/$triple/release/libtaiyoshi_engine.so"
  [ -f "$so" ] || { echo "ERROR: missing $so" >&2; exit 1; }

  mkdir -p "$OUT_ROOT/$abi"
  cp -f "$so" "$OUT_ROOT/$abi/libtaiyoshi-engine.so"
  echo "    -> $OUT_ROOT/$abi/libtaiyoshi-engine.so"
done

echo "==> Native engine built for ${#TARGETS[@]} ABIs into $OUT_ROOT"
