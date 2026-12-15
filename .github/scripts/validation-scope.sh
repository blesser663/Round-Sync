#!/usr/bin/env bash
set -euo pipefail

# The last successful full build must be within four first-parent commits.
# A fresh runner, rewritten history or a failed full build defaults to full.
# Quick scope is limited to documentation changes (docs/** and *.md): every
# source, resource, test, workflow and build change requires full validation.
scope=full
if [[ "$GITHUB_EVENT_NAME" == push && "$RUNNER_ENVIRONMENT" == self-hosted ]]; then
  previous=$(cat "$HOME/.cache/round-sync/last-full" 2>/dev/null || true)
  if git rev-list --first-parent -5 HEAD | grep -Fxq "$previous"; then
    docs_only=true
    while IFS= read -r -d '' changed; do
      case "$changed" in
        docs/*|*.md) ;;
        *) docs_only=false; break ;;
      esac
    done < <(git diff --no-renames --name-only -z "$previous" HEAD)
    if [[ "$docs_only" == true ]]; then
      scope=quick
    fi
  fi
fi
echo "scope=$scope" >> "$GITHUB_OUTPUT"
echo "Validation scope: $scope" >> "$GITHUB_STEP_SUMMARY"
