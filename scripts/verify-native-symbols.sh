#!/usr/bin/env bash
# =============================================================================
# Verifies that every compiled libtaiyoshi-engine.so exports exactly the JNI
# symbols that core/security/NativeEngine.kt declares as `external fun`,
# i.e. that the Kotlin↔Rust bridge names match:
#
#   Java_app_taiyoshi_core_security_NativeEngine_<functionName>
#
# Usage: scripts/verify-native-symbols.sh [libs-dir]   (default build/native-libs)
# Requires: a symbol dumper — NDK llvm-nm, or binutils nm/readelf.
# =============================================================================
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
LIBS_DIR="${1:-$ROOT/build/native-libs}"
KOTLIN_SRC="$ROOT/core/security/src/main/kotlin/app/taiyoshi/core/security/NativeEngine.kt"

[ -f "$KOTLIN_SRC" ] || { echo "ERROR: $KOTLIN_SRC not found" >&2; exit 1; }

# Expected symbols, derived FROM the Kotlin source so the check cannot drift.
EXPECTED=$(grep -oE 'external fun [a-zA-Z0-9_]+' "$KOTLIN_SRC" \
  | awk '{print "Java_app_taiyoshi_core_security_NativeEngine_" $3}' | sort -u)
EXPECTED_COUNT=$(printf '%s\n' "$EXPECTED" | grep -c . || true)
[ "$EXPECTED_COUNT" -gt 0 ] || { echo "ERROR: no external funs found in NativeEngine.kt" >&2; exit 1; }

# Locate a symbol dumper.
NM=""
if [ -n "${ANDROID_NDK_HOME:-}" ]; then
  for cand in "$ANDROID_NDK_HOME"/toolchains/llvm/prebuilt/*/bin/llvm-nm; do
    [ -x "$cand" ] && NM="$cand" && break
  done
fi
[ -z "$NM" ] && command -v llvm-nm >/dev/null 2>&1 && NM="llvm-nm"
[ -z "$NM" ] && command -v nm >/dev/null 2>&1 && NM="nm"
[ -z "$NM" ] && command -v readelf >/dev/null 2>&1 && NM="readelf"
[ -n "$NM" ] || { echo "ERROR: no nm/llvm-nm/readelf available" >&2; exit 1; }

dump_symbols() {
  local so="$1"
  case "$(basename "$NM")" in
    readelf) readelf --dyn-syms --wide "$so" | awk '{print $8}' ;;
    nm)      nm -D --defined-only "$so" 2>/dev/null | awk '{print $3}' ;;
    *)       "$NM" -D --defined-only "$so" | awk '{print $3}' ;;
  esac
}

ABIS="armeabi-v7a arm64-v8a x86 x86_64"
if [ ! -d "$LIBS_DIR" ]; then
  echo "ERROR: $LIBS_DIR does not exist — run scripts/compile-native.sh first" >&2
  exit 1
fi

FAIL=0
for abi in $ABIS; do
  so="$LIBS_DIR/$abi/libtaiyoshi-engine.so"
  if [ ! -f "$so" ]; then
    echo "FAIL [$abi]: $so missing" >&2
    FAIL=1
    continue
  fi
  SYMS=$(dump_symbols "$so")
  MISSING=0
  while IFS= read -r sym; do
    [ -z "$sym" ] && continue
    if ! printf '%s\n' "$SYMS" | grep -qx "$sym"; then
      echo "FAIL [$abi]: missing exported symbol $sym" >&2
      MISSING=1
      FAIL=1
    fi
  done <<< "$EXPECTED"
  if [ "$MISSING" -eq 0 ]; then
    echo "OK   [$abi]: all $EXPECTED_COUNT JNI symbols exported ($(basename "$so"))"
  fi
done

if [ "$FAIL" -ne 0 ]; then
  echo "Native symbol verification FAILED" >&2
  exit 1
fi
echo "Native symbol verification passed for: $ABIS"
