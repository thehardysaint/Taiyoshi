#!/usr/bin/env bash
# =============================================================================
# Taiyoshi JVM verification harness (sandbox/CI-friendly, no Gradle needed).
#
# Compiles the pure-JVM modules (core:common, core:security, domain:*) with
# kotlinc and runs their JUnit tests directly. Android-only modules (app,
# features, Room, Compose) are NOT covered here — they are built by Gradle.
#
# Toolchain requirements (all obtainable offline):
#   JAVA_HOME    — a JDK/JRE (17+)
#   KOTLINC      — Kotlin compiler distribution (bin/kotlinc)
#   JUNIT_JAR    — junit-4.x jar (bundled hamcrest OK)
# The coroutines jar is picked up from the Kotlin distribution's lib dir.
# =============================================================================
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

JAVA_BIN="${JAVA_HOME:-}/bin"
if [ -x "${JAVA_BIN}/java" ]; then
  PATH="$JAVA_BIN:$PATH"
elif command -v java >/dev/null 2>&1; then
  : # java already on PATH
else
  echo "ERROR: java not found; set JAVA_HOME" >&2
  exit 1
fi

KOTLINC="${KOTLINC:-}"
if [ -z "$KOTLINC" ]; then
  for candidate in "$ROOT/.toolchain/kotlinc/bin/kotlinc" "/home/user/toolchain/kotlinc-dist/package/bin/kotlinc"; do
    [ -x "$candidate" ] && KOTLINC="$candidate" && break
  done
fi
[ -x "${KOTLINC:-}" ] || { echo "ERROR: kotlinc not found; set KOTLINC"; exit 1; }
KOTLINC_HOME="$(cd "$(dirname "$KOTLINC")/.." && pwd)"

JUNIT_JAR="${JUNIT_JAR:-}"
if [ -z "$JUNIT_JAR" ]; then
  for candidate in "$ROOT/.toolchain/junit-4.13.2.jar" "$ROOT/.toolchain/junit-4.8.2.jar" "/home/user/toolchain/junit-4.8.2.jar"; do
    [ -f "$candidate" ] && JUNIT_JAR="$candidate" && break
  done
fi
# JUNIT_JAR may be a colon-separated classpath (junit + hamcrest in CI).
IFS=':' read -r -a JUNIT_ENTRIES <<< "${JUNIT_JAR:-}"
for entry in "${JUNIT_ENTRIES[@]}"; do
  [ -f "$entry" ] || { echo "ERROR: junit classpath entry not found: '$entry'; set JUNIT_JAR"; exit 1; }
done

COROUTINES_JAR="$(ls "$KOTLINC_HOME"/lib/kotlinx-coroutines-core-jvm*.jar 2>/dev/null | head -1 || true)"
[ -f "${COROUTINES_JAR:-}" ] || { echo "ERROR: kotlinx-coroutines jar missing from $KOTLINC_HOME/lib"; exit 1; }

OUT="$ROOT/build/jvm-verify"
rm -rf "$OUT"
mkdir -p "$OUT/classes" "$OUT/test-classes"

echo "==> kotlinc: $($KOTLINC -version 2>&1 | head -1)"
echo "==> junit:   $JUNIT_JAR"
echo "==> coroutines: $COROUTINES_JAR"

# --- Module sources (order matters: dependencies first) ---------------------
MODULES=(
  "core/common"
  "core/security"
  "domain/extensions"
  "domain/repositories"
  "domain/compatibility"
  "domain/updates"
  "domain/creator"
)

MAIN_SOURCES="$OUT/main-sources.txt"
: > "$MAIN_SOURCES"
TEST_SOURCES="$OUT/test-sources.txt"
: > "$TEST_SOURCES"
for m in "${MODULES[@]}"; do
  # Prune resources dirs: they hold generator templates + compile stubs
  # that are data for tests, not sources of this build.
  [ -d "$m/src/main" ] && find "$m/src/main" -path '*/resources' -prune -o -name '*.kt' -print >> "$MAIN_SOURCES"
  [ -d "$m/src/test" ] && find "$m/src/test" -path '*/resources' -prune -o -name '*.kt' -print >> "$TEST_SOURCES"
done

echo "==> Compiling main sources ($(wc -l < "$MAIN_SOURCES") files)"
"$KOTLINC" -nowarn -jvm-target 17 \
  -cp "$COROUTINES_JAR" \
  @"$MAIN_SOURCES" \
  -d "$OUT/classes"

echo "==> Compiling test sources ($(wc -l < "$TEST_SOURCES") files)"
"$KOTLINC" -nowarn -jvm-target 17 \
  -cp "$OUT/classes:$COROUTINES_JAR:$JUNIT_JAR" \
  @"$TEST_SOURCES" \
  -d "$OUT/test-classes"

# --- Copy resources (main: generator assets; test: fixtures + compile stubs) --
for m in "${MODULES[@]}"; do
  if [ -d "$m/src/main/resources" ]; then
    cp -r "$m/src/main/resources/." "$OUT/classes/"
  fi
  if [ -d "$m/src/test/resources" ]; then
    cp -r "$m/src/test/resources/." "$OUT/test-classes/"
  fi
done

# --- Discover and run tests ---------------------------------------------------
TEST_CLASSES=$(cd "$OUT/test-classes" && find . -name '*Test.class' ! -name '*$*' \
  | sed 's|^\./||; s|/|.|g; s|\.class$||' | sort)

if [ -z "$TEST_CLASSES" ]; then
  echo "ERROR: no test classes found" >&2
  exit 1
fi

echo "==> Running tests:"
echo "$TEST_CLASSES" | sed 's/^/    /'

STDLIB_JAR="$KOTLINC_HOME/lib/kotlin-stdlib.jar"
[ -f "$STDLIB_JAR" ] || { echo "ERROR: kotlin-stdlib.jar missing from $KOTLINC_HOME/lib"; exit 1; }

java -cp "$OUT/classes:$OUT/test-classes:$STDLIB_JAR:$COROUTINES_JAR:$JUNIT_JAR" \
  org.junit.runner.JUnitCore $TEST_CLASSES

# --- Generated-project compile check -----------------------------------------
# Scaffold a sample extension with the generator, then type-check the
# emitted Kotlin against API/okhttp/jsoup compile stubs. Proves the
# generated tree is valid Kotlin without needing Gradle or network.
echo "==> Generator compile check"
SAMPLE_DIR="$OUT/sample-ext"
java -cp "$OUT/classes:$OUT/test-classes:$STDLIB_JAR:$COROUTINES_JAR" \
  app.taiyoshi.domain.creator.generate.GenerateSampleMainKt "$SAMPLE_DIR"

SAMPLE_SOURCES="$OUT/sample-sources.txt"
: > "$SAMPLE_SOURCES"
find "$SAMPLE_DIR/app/src/main/kotlin" "$SAMPLE_DIR/stub/src/main/java" \
  -name '*.kt' >> "$SAMPLE_SOURCES"
find "$OUT/test-classes/testcompile" -name '*.kt' >> "$SAMPLE_SOURCES"

"$KOTLINC" -nowarn -jvm-target 17 \
  @"$SAMPLE_SOURCES" \
  -d "$OUT/sample-classes"

echo "==> Generated project type-check OK"
