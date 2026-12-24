#!/usr/bin/env bash
# =============================================================================
# CI step wrapper: runs a command, tees its output, and — when running under
# GitHub Actions — emits the tail of the output as an error annotation so
# failures are visible through the API (annotations) even when raw log
# download is unavailable.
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
    # Encode the tail as a single multi-line annotation (%0A = newline).
    enc=$(tail -n 120 "$LOG" | sed -z 's/%/%25/g; s/\r/%0D/g; s/\n/%0A/g')
    echo "::error::step failed (exit $rc): $* — output tail:%0A${enc}"
  fi
  exit "$rc"
fi
