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
      echo "== errors (first 10, 240 chars) =="
      grep -E '^(e: |.*error\[E[0-9]+\]|.*error: |.*FAILED$)|AssertionError|^[[:space:]]+at app\.taiyoshi' "$LOG" | head -10 | cut -c1-240
      echo "== failure block (first 12 lines) =="
      awk '/^FAILURE:/{f=1} f' "$LOG" | head -12 | cut -c1-240
      echo "== last 3 lines =="
      tail -3 "$LOG" | cut -c1-240
    } > "$DIAG"
    # GitHub annotations hard-cap around 4 KB — keep the payload well under it.
    if [ "$(wc -c < "$DIAG")" -gt 3500 ]; then
      head -c 3500 "$DIAG" > "$DIAG.trim" && mv "$DIAG.trim" "$DIAG"
    fi
    enc=$(sed -z 's/%/%25/g; s/\r/%0D/g; s/\n/%0A/g' "$DIAG")
    echo "::error::step failed (exit $rc): $* — diagnosis:%0A${enc}"
    rm -f "$DIAG"
  fi
  exit "$rc"
fi
