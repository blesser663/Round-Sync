#!/usr/bin/env bash
set -euo pipefail

# Quick validation is only safe when:
# - this is a trusted push on the persistent self-hosted runner,
# - the last successful full build is HEAD or one of its four first-parent
#   ancestors (the workflow checks out six first-parent commits), and
# - every file changed since that build is documentation: docs/** or a
#   root-level Markdown file. Nested Markdown (for example app/README.md) can
#   affect builds or tests and therefore still requires full validation.
# A fresh runner, rewritten history, unreadable change list or failed full
# build always defaults to full validation.
scope=full

if [[ "${GITHUB_EVENT_NAME:-}" == push && "${RUNNER_ENVIRONMENT:-}" == self-hosted ]]; then
  previous=
  if [[ -n "${HOME:-}" ]]; then
    previous=$(cat "$HOME/.cache/round-sync/last-full" 2>/dev/null || true)
  fi
  previous=${previous//$'\r'/}
  previous=${previous//$'\n'/}
  previous=${previous//[[:space:]]/}

  if [[ "$previous" =~ ^[0-9a-f]{40}$ ]]; then
    # Verify the recorded commit is an exact first-parent ancestor within the
    # fetched history window instead of relying on pattern matching alone.
    # Read all five lines. With pipefail, grep -q can make git exit on SIGPIPE
    # when the first line matches and the rest are still being written.
    if git rev-list --first-parent -5 HEAD 2>/dev/null | grep -Fx -- "$previous" >/dev/null; then
      changed_list=$(mktemp "${TMPDIR:-/tmp}/round-sync-changed.XXXXXX")
      trap 'rm -f "$changed_list"' EXIT
      if git diff --no-renames --name-only -z "$previous" HEAD > "$changed_list"; then
        docs_only=true
        while IFS= read -r -d '' changed; do
          case "$changed" in
            docs/*) ;;
            *.md)
              if [[ "$changed" == */* ]]; then
                docs_only=false
                break
              fi
              ;;
            *)
              docs_only=false
              break
              ;;
          esac
        done < "$changed_list"
        if [[ "$docs_only" == true ]]; then
          scope=quick
        fi
      fi
      rm -f "$changed_list"
      trap - EXIT
    fi
  fi
fi

if [[ -n "${GITHUB_OUTPUT:-}" ]]; then
  echo "scope=$scope" >> "$GITHUB_OUTPUT"
fi
if [[ -n "${GITHUB_STEP_SUMMARY:-}" ]]; then
  echo "Validation scope: $scope" >> "$GITHUB_STEP_SUMMARY"
fi
