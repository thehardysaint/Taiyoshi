#!/usr/bin/env bash
# =============================================================================
# Builds the Rust engine for the HOST, loads it into a plain JVM through
# app.taiyoshi.core.security.NativeEngine, and runs real JNI round-trips
# (hashing + archive inspection). This proves the Kotlin↔Rust bridge is
# actually callable — not just that the names look right.
#
# Requires: cargo, kotlinc (KOTLINC env), JUnit jar (JUNIT_JAR env).
# Without cargo the script SKIPs (exit 0) unless REQUIRE_CARGO=1 (CI).
# =============================================================================
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

if ! command -v cargo >/dev/null 2>&1; then
  if [ "${REQUIRE_CARGO:-0}" = "1" ]; then
    echo "ERROR: cargo is required in this environment (REQUIRE_CARGO=1)" >&2
    exit 1
  fi
  echo "SKIP: cargo not available — host JNI bridge test runs in CI"
  exit 0
fi

KOTLINC_BIN="${KOTLINC:-kotlinc}"
JUNIT_JAR="${JUNIT_JAR:?set JUNIT_JAR to the junit jar path}"
JAVA_BIN="${JAVA_HOME:+$JAVA_HOME/bin/}java"
KS_LIB="$(dirname "$(dirname "$KOTLINC_BIN")")/lib"

echo "==> cargo build (host)"
cargo build --manifest-path native/taiyoshi-engine/Cargo.toml

OUT_SO="native/taiyoshi-engine/target/debug/libtaiyoshi_engine.so"
[ -f "$OUT_SO" ] || { echo "ERROR: $OUT_SO missing" >&2; exit 1; }

mkdir -p build/host-jni
# System.loadLibrary("taiyoshi-engine") looks for libtaiyoshi-engine.so
# (hyphen), while cargo emits libtaiyoshi_engine.so (underscore).
cp -f "$OUT_SO" build/host-jni/libtaiyoshi-engine.so

echo "==> compiling bridge test"
OUT_DIR="build/host-jni/classes"
rm -rf "$OUT_DIR"
{
  find core/common/src/main -name '*.kt'
  find core/security/src/main -name '*.kt'
  find scripts/host-jni-test -name '*.kt'
} > build/host-jni/sources.txt

"$KOTLINC_BIN" -nowarn -jvm-target 17 \
  -cp "$KS_LIB/kotlin-stdlib.jar:$KS_LIB/kotlinx-coroutines-core-jvm.jar:$JUNIT_JAR" \
  @build/host-jni/sources.txt \
  -d "$OUT_DIR"

echo "==> running JNI round-trip tests"
"$JAVA_BIN" \
  -Djava.library.path="$ROOT/build/host-jni" \
  -cp "$OUT_DIR:$KS_LIB/kotlin-stdlib.jar:$KS_LIB/kotlinx-coroutines-core-jvm.jar:$JUNIT_JAR" \
  org.junit.runner.JUnitCore \
  app.taiyoshi.core.security.NativeEngineHostTest

echo "==> host JNI bridge test passed"
