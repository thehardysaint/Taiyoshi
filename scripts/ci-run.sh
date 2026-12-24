#!/usr/bin/env bash
# =============================================================================
# CI step wrapper: runs a command, tees its output, and — when running under
# GitHub Actions — emits a COMPACT diagnosis as an error annotation so
# failures are visible through the API (annotations are capped at ~4 KB, so
# we extract compiler errors + the Gradle failure block instead of a raw
# tail).
#
# Usage: scripts/ci-run.sh <command> [args...]
# =============================================================================
set -uo pipefail

LOG="$(mktemp)"
trap 'rm -f "$LOG"' EXIT

"$@" 2>&1 | tee "$LOG"
rc=${PIPESTATUS[0]}

if [ "$rc" -ne 0 ]; then
  echo "==> step failed (exit $rc): $*"
  if [ -n "${GITHUB_ACTIONS:-}" ]; then
    DIAG="$(mktemp)"
    {
      echo "== error lines (first 15, 300 chars each) =="
      grep -E '^(e: |.*error\[E[0-9]+\]|.*error: )' "$LOG" | head -15 | cut -c1-300
      echo "== FAILURE block =="
      awk '/^FAILURE:/{f=1} f' "$LOG" | head -40
      echo "== last 5 lines =="
      tail -5 "$LOG"
    } > "$DIAG"
    enc=$(sed -z 's/%/%25/g; s/\r/%0D/g; s/\n/%0A/g' "$DIAG")
    echo "::error::step failed (exit $rc): $* — diagnosis:%0A${enc}"
    rm -f "$DIAG"
  fi
  exit "$rc"
fi
