#!/usr/bin/env bash
set -euo pipefail

# The last successful full build must be within four first-parent commits.
# A fresh runner, rewritten history or a failed full build defaults to full.
scope=full
if [[ "$GITHUB_EVENT_NAME" == push && "$RUNNER_ENVIRONMENT" == self-hosted ]]; then
  previous=$(cat "$HOME/.cache/round-sync/last-full" 2>/dev/null || true)
  if git rev-list --first-parent -5 HEAD | grep -Fxq "$previous" &&
     git diff --quiet "$previous" HEAD -- . \
       ':(exclude)app/src/main/java/**' ':(exclude)app/src/test/**' \
       ':(exclude)docs/**' ':(exclude)*.md'; then
    scope=quick
  fi
fi
echo "scope=$scope" >> "$GITHUB_OUTPUT"
echo "Validation scope: $scope" >> "$GITHUB_STEP_SUMMARY"
