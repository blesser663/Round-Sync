#!/usr/bin/env bash
set -euo pipefail

repo_root=$(cd "$(dirname "${BASH_SOURCE[0]}")/../../.." && pwd)
scope_script="$repo_root/.github/scripts/validation-scope.sh"
tmp=$(mktemp -d "${TMPDIR:-/tmp}/round-sync-scope-test.XXXXXX")
trap 'rm -rf "$tmp"' EXIT

test_repo="$tmp/repo"
home="$tmp/home"
mkdir -p "$home/.cache/round-sync"

pass=0
fail=0
last_sha=

init_repo() {
  rm -rf "$test_repo"
  git -C "$tmp" init -q "$test_repo"
  git -C "$test_repo" config user.email test@example.com
  git -C "$test_repo" config user.name Test
  git -C "$test_repo" config commit.gpgsign false
}

commit() {
  git -C "$test_repo" add -A
  git -C "$test_repo" commit -q --no-gpg-sign -m "$1"
  last_sha=$(git -C "$test_repo" rev-parse HEAD)
}

reset_fixture() {
  init_repo
  echo 'base' > "$test_repo/README.md"
  mkdir -p "$test_repo/docs" "$test_repo/app"
  echo 'docs' > "$test_repo/docs/guide.md"
  echo 'code' > "$test_repo/app/Main.kt"
  commit base
}

run_scope() {
  local event=$1 runner=$2 previous=$3 out="$tmp/out" summary="$tmp/summary"
  : > "$out"
  : > "$summary"
  if [[ -n "$previous" ]]; then
    printf '%s\n' "$previous" > "$home/.cache/round-sync/last-full"
  else
    rm -f "$home/.cache/round-sync/last-full"
  fi
  (cd "$test_repo" && env \
    HOME="$home" \
    GITHUB_EVENT_NAME="$event" \
    RUNNER_ENVIRONMENT="$runner" \
    GITHUB_OUTPUT="$out" \
    GITHUB_STEP_SUMMARY="$summary" \
    bash "$scope_script")
  cat "$out"
}

expect_scope() {
  local name=$1 expected=$2 actual=$3
  if [[ "$actual" == "scope=$expected" ]] && grep -Fxq "Validation scope: $expected" "$tmp/summary"; then
    pass=$((pass + 1))
    echo "ok - $name ($expected)"
  else
    fail=$((fail + 1))
    echo "FAIL - $name: expected $expected, got '$actual'" >&2
  fi
}

reset_fixture
base_sha=$last_sha
echo 'more docs' >> "$test_repo/docs/guide.md"
echo 'notes' > "$test_repo/NOTES.md"
commit docs
expect_scope "docs-only push on self-hosted" quick "$(run_scope push self-hosted "$base_sha")"

expect_scope "docs-only pull request" full "$(run_scope pull_request self-hosted "$base_sha")"
expect_scope "docs-only hosted runner" full "$(run_scope push github-hosted "$base_sha")"
expect_scope "missing previous marker" full "$(run_scope push self-hosted "")"
expect_scope "invalid previous marker" full "$(run_scope push self-hosted "not-a-sha")"
expect_scope "unrelated previous marker" full "$(run_scope push self-hosted "0000000000000000000000000000000000000000")"

reset_fixture
base_sha=$last_sha
mkdir -p "$test_repo/app/nested"
echo 'nested docs' > "$test_repo/app/nested/README.md"
commit nested-md
expect_scope "nested Markdown change" full "$(run_scope push self-hosted "$base_sha")"

reset_fixture
base_sha=$last_sha
echo 'more docs' >> "$test_repo/docs/guide.md"
echo 'name: test' > "$test_repo/workflow.yml"
commit workflow
expect_scope "workflow change" full "$(run_scope push self-hosted "$base_sha")"

reset_fixture
base_sha=$last_sha
mkdir -p "$test_repo/.github/ISSUE_TEMPLATE"
echo 'template' > "$test_repo/.github/ISSUE_TEMPLATE/bug.md"
commit nested-github-md
expect_scope "nested Markdown under .github" full "$(run_scope push self-hosted "$base_sha")"

reset_fixture
base_sha=$last_sha
echo 'changed' >> "$test_repo/app/Main.kt"
commit source
expect_scope "source change" full "$(run_scope push self-hosted "$base_sha")"

reset_fixture
base_sha=$last_sha
git -C "$test_repo" rm -q app/Main.kt
commit delete-source
expect_scope "source deletion" full "$(run_scope push self-hosted "$base_sha")"

reset_fixture
base_sha=$last_sha
git -C "$test_repo" mv app/Main.kt app/Renamed.kt
commit rename-source
expect_scope "source rename" full "$(run_scope push self-hosted "$base_sha")"

reset_fixture
base_sha=$last_sha
git -C "$test_repo" mv docs/guide.md app/guide.md
commit rename-doc-to-source
expect_scope "documentation moved into source tree" full "$(run_scope push self-hosted "$base_sha")"

reset_fixture
base_sha=$last_sha
for i in 1 2 3 4 5; do
  echo "$i" >> "$test_repo/app/Main.kt"
  commit "change $i"
done
expect_scope "previous older than history window" full "$(run_scope push self-hosted "$base_sha")"

reset_fixture
base_sha=$last_sha
for i in 1 2 3 4; do
  echo "more docs $i" >> "$test_repo/docs/guide.md"
  commit "docs $i"
done
expect_scope "previous exactly four commits back" quick "$(run_scope push self-hosted "$base_sha")"

reset_fixture
base_sha=$last_sha
echo 'more docs' >> "$test_repo/docs/guide.md"
commit docs-same-head
expect_scope "previous matches HEAD" quick "$(run_scope push self-hosted "$last_sha")"

reset_fixture
base_sha=$last_sha
git -C "$test_repo" rm -q docs/guide.md
commit deleted-docs
expect_scope "documentation deletion" quick "$(run_scope push self-hosted "$base_sha")"

reset_fixture
base_sha=$last_sha
git -C "$test_repo" checkout -q -b side
echo '# side note' > "$test_repo/SIDE.md"
commit side-doc
side_sha=$last_sha
git -C "$test_repo" checkout -q -
echo '# root note' > "$test_repo/CHANGELOG.md"
commit root-doc
expect_scope "marker on unmerged side branch" full "$(run_scope push self-hosted "$side_sha")"

reset_fixture
base_sha=$last_sha
echo 'more docs' >> "$test_repo/docs/guide.md"
commit docs-no-home
printf '%s\n' "$base_sha" > "$home/.cache/round-sync/last-full"
: > "$tmp/out"
: > "$tmp/summary"
(cd "$test_repo" && env -u HOME \
  GITHUB_EVENT_NAME=push \
  RUNNER_ENVIRONMENT=self-hosted \
  GITHUB_OUTPUT="$tmp/out" \
  GITHUB_STEP_SUMMARY="$tmp/summary" \
  bash "$scope_script")
expect_scope "missing HOME" full "$(cat "$tmp/out")"

if (( fail > 0 )); then
  echo "$fail scope test(s) failed, $pass passed" >&2
  exit 1
fi
echo "All $pass validation-scope tests passed"
