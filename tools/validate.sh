#!/usr/bin/env bash
set -euo pipefail

# Local authoritative validation for Round Sync.
# GitHub Actions is disabled for this repository by the owner; local runs are
# the quality gate. Existing .github workflows are preserved for future use.

usage() {
  cat <<'EOF'
Usage: tools/validate.sh <quick|full>

Modes:
  quick  Incremental developer loop: shell/Python harnesses, git diff check,
         detekt, ktlintChanged, and all six incremental JVM unit-test tasks.
  full   Fresh (--rerun-tasks) release gate, executed sequentially:
         shell/Python harnesses, six JVM test tasks, detekt/ktlintChanged,
         Kover reports/verification, OSS+RS lint, OSS+RS debug APK builds,
         AndroidTest/benchmark assemblies, native rclone build and strict
         16 KB packaging verification, connected instrumentation OSS+RS, and
         all five Maestro flows.

Requirements:
  - JDK 17, Android SDK/platform-tools, Python 3, git, bash
  - full mode also requires Go, an online adb device/emulator, and Maestro CLI

Environment overrides:
  JAVA_HOME, ANDROID_HOME/ANDROID_SDK_ROOT, ANDROID_SERIAL, KTLINT_BASE,
  ROUNDSYNC_VALIDATE_LOG_DIR, ROUNDSYNC_GRADLE_LOCK,
  ROUNDSYNC_GRADLE_LOCK_TIMEOUT, GO_BIN_DIR, MAESTRO_BIN

Logs:
  Each step writes build/local-validation/<UTC timestamp>/<step>.log (ignored
  by git). A summary table is printed at the end. Execution stops at the first
  failed step and prints the tail of its log.
EOF
}

if [[ $# -ne 1 ]]; then
  usage >&2
  exit 2
fi

MODE=$1
case "$MODE" in
  quick|full) ;;
  *)
    usage >&2
    exit 2
    ;;
esac

ROOT=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
cd "$ROOT"

if [[ -z "${JAVA_HOME:-}" ]]; then
  for candidate in "$HOME"/android-tools/jdk-17*; do
    if [[ -x "$candidate/bin/java" ]]; then
      export JAVA_HOME="$candidate"
      break
    fi
  done
fi
if [[ -n "${JAVA_HOME:-}" && -x "$JAVA_HOME/bin/java" ]]; then
  export PATH="$JAVA_HOME/bin:$PATH"
fi

if [[ -z "${ANDROID_HOME:-}" && -z "${ANDROID_SDK_ROOT:-}" ]]; then
  if [[ -d "$HOME/android-tools/sdk" ]]; then
    export ANDROID_HOME="$HOME/android-tools/sdk"
  elif [[ -f local.properties ]]; then
    sdk_dir=$(sed -n 's/^[[:space:]]*sdk\.dir=//p' local.properties | tail -n 1)
    if [[ -n "$sdk_dir" ]]; then
      export ANDROID_HOME="$sdk_dir"
    fi
  fi
fi
if [[ -z "${ANDROID_HOME:-}" && -n "${ANDROID_SDK_ROOT:-}" ]]; then
  export ANDROID_HOME="$ANDROID_SDK_ROOT"
fi
if [[ -n "${ANDROID_HOME:-}" ]]; then
  export ANDROID_SDK_ROOT="${ANDROID_SDK_ROOT:-$ANDROID_HOME}"
  if [[ -d "$ANDROID_HOME/platform-tools" ]]; then
    export PATH="$ANDROID_HOME/platform-tools:$PATH"
  fi
fi

if ! command -v go >/dev/null 2>&1; then
  for candidate in "${GO_BIN_DIR:-}" /tmp/opencode/go/bin "$HOME/android-tools/go/bin"; do
    if [[ -n "$candidate" && -x "$candidate/go" ]]; then
      export PATH="$candidate:$PATH"
      break
    fi
  done
fi

if ! command -v maestro >/dev/null 2>&1; then
  for candidate in "${MAESTRO_BIN:-}" "$HOME/.maestro/bin" /tmp/opencode/maestro/bin; do
    if [[ -z "$candidate" ]]; then
      continue
    fi
    if [[ -x "$candidate/maestro" ]]; then
      export PATH="$candidate:$PATH"
      break
    elif [[ -f "$candidate" && -x "$candidate" ]]; then
      export PATH="$(dirname "$candidate"):$PATH"
      break
    fi
  done
fi

if [[ -z "${KTLINT_BASE:-}" ]]; then
  if git rev-parse --verify --quiet '4e089f05^{commit}' >/dev/null 2>&1; then
    # Branch-wide baseline; override with KTLINT_BASE for another base commit.
    KTLINT_BASE=4e089f05
  else
    KTLINT_BASE=HEAD~1
  fi
fi
export KTLINT_BASE

LOG_DIR="${ROUNDSYNC_VALIDATE_LOG_DIR:-$ROOT/build/local-validation/$(date -u +%Y%m%dT%H%M%SZ)}"
mkdir -p "$LOG_DIR"

GRADLE_LOCK="${ROUNDSYNC_GRADLE_LOCK:-${TMPDIR:-/tmp}/round-sync-gradle-build.lock}"
GRADLE_LOCK_TIMEOUT="${ROUNDSYNC_GRADLE_LOCK_TIMEOUT:-600}"
mkdir -p "$(dirname "$GRADLE_LOCK")"

gradle() {
  if command -v flock >/dev/null 2>&1; then
    flock -w "$GRADLE_LOCK_TIMEOUT" "$GRADLE_LOCK" "$ROOT/gradlew" --no-daemon "$@"
  else
    "$ROOT/gradlew" --no-daemon "$@"
  fi
}

STEP_NAMES=()
STEP_STATUS=()
STEP_DURATION=()
STEP_LOGS=()

run_step() {
  local name=$1
  shift
  local log="$LOG_DIR/$name.log"
  local start=$SECONDS
  local rc=0
  echo "==> $name"
  # Step functions must propagate intermediate failures explicitly (|| return 1):
  # Bash suppresses errexit inside a subshell that is part of an || list.
  ( "$@" ) >"$log" 2>&1 || rc=$?
  local duration=$((SECONDS - start))
  STEP_NAMES+=("$name")
  STEP_DURATION+=("$duration")
  STEP_LOGS+=("$log")
  if [[ $rc -eq 0 ]]; then
    STEP_STATUS+=("PASS")
    echo "    PASS (${duration}s) -> $log"
    return 0
  fi
  STEP_STATUS+=("FAIL")
  echo "    FAIL (exit $rc, ${duration}s) -> $log" >&2
  tail -n 40 "$log" | sed 's/^/    | /' >&2
  return "$rc"
}

print_summary() {
  echo
  echo "=== Validation summary: mode=$MODE commit=$(git rev-parse --short HEAD 2>/dev/null || echo unknown) ==="
  printf '%-36s %-6s %8s\n' "STEP" "STATUS" "TIME"
  local i
  for ((i = 0; i < ${#STEP_NAMES[@]}; i++)); do
    printf '%-36s %-6s %7ss\n' "${STEP_NAMES[$i]}" "${STEP_STATUS[$i]}" "${STEP_DURATION[$i]}"
  done
  for ((i = 0; i < ${#STEP_NAMES[@]}; i++)); do
    if [[ "${STEP_STATUS[$i]}" == "FAIL" ]]; then
      echo "Failed step log: ${STEP_LOGS[$i]}"
    fi
  done
  echo "Logs: $LOG_DIR"
  echo "KTLINT_BASE=$KTLINT_BASE"
}

run_required() {
  if ! run_step "$@"; then
    echo "Validation stopped after a failed step." >&2
    print_summary
    exit 1
  fi
}

preflight_common() {
  local failed=0
  local cmd
  for cmd in bash git python3; do
    if ! command -v "$cmd" >/dev/null 2>&1; then
      echo "Missing required command: $cmd" >&2
      failed=1
    fi
  done
  if ! command -v java >/dev/null 2>&1; then
    echo "Missing Java (set JAVA_HOME to JDK 17 or add java to PATH)" >&2
    failed=1
  fi
  if [[ ! -x "$ROOT/gradlew" ]]; then
    echo "Gradle wrapper is missing or not executable: $ROOT/gradlew" >&2
    failed=1
  fi
  if [[ -z "${ANDROID_HOME:-}" && -z "${ANDROID_SDK_ROOT:-}" ]]; then
    echo "ANDROID_HOME/ANDROID_SDK_ROOT is not set and no SDK was found at $HOME/android-tools/sdk or local.properties" >&2
    failed=1
  elif [[ -n "${ANDROID_HOME:-}" && ! -d "$ANDROID_HOME" ]]; then
    echo "ANDROID_HOME does not exist: $ANDROID_HOME" >&2
    failed=1
  fi
  return "$failed"
}

preflight_full() {
  local failed=0
  if ! command -v adb >/dev/null 2>&1; then
    echo "Missing adb (set ANDROID_HOME or add Android platform-tools to PATH)" >&2
    failed=1
  fi
  if ! command -v maestro >/dev/null 2>&1; then
    echo "Missing Maestro CLI (set MAESTRO_BIN or add maestro to PATH)" >&2
    failed=1
  fi
  if ! command -v go >/dev/null 2>&1; then
    echo "Missing Go toolchain (set GO_BIN_DIR or add go to PATH)" >&2
    failed=1
  fi
  if command -v adb >/dev/null 2>&1; then
    local devices=()
    local serial state
    while read -r serial state _; do
      if [[ "$state" == "device" ]]; then
        devices+=("$serial")
      fi
    done < <(adb devices | tail -n +2)
    if [[ -n "${ANDROID_SERIAL:-}" ]]; then
      local found=0
      local device
      for device in "${devices[@]}"; do
        if [[ "$device" == "$ANDROID_SERIAL" ]]; then
          found=1
        fi
      done
      if [[ $found -ne 1 ]]; then
        echo "ANDROID_SERIAL=$ANDROID_SERIAL is not an online adb device (online: ${devices[*]:-none})" >&2
        failed=1
      fi
    elif [[ ${#devices[@]} -eq 0 ]]; then
      echo "No online adb device/emulator found (required for instrumentation and Maestro)" >&2
      failed=1
    elif [[ ${#devices[@]} -gt 1 ]]; then
      echo "Multiple adb devices online (${devices[*]}); set ANDROID_SERIAL to select one" >&2
      failed=1
    fi
  fi
  return "$failed"
}

preflight() {
  local failed=0
  preflight_common || failed=1
  if [[ "$MODE" == "full" ]]; then
    preflight_full || failed=1
  fi
  return "$failed"
}

shell_syntax() {
  local script
  for script in .maestro/run.sh tools/validate.sh .github/scripts/*.sh .github/scripts/tests/*.sh; do
    if [[ -f "$script" ]]; then
      bash -n "$script" || return 1
    fi
  done
}

git_diff_check() {
  git diff --check || return 1
  git diff --cached --check
}

apk_hash_manifest() {
  local suffix=$1
  local out="$LOG_DIR/apk-hashes-$suffix.txt"
  local apk
  : >"$out" || return 1
  for apk in app/build/outputs/apk/oss/debug/*.apk app/build/outputs/apk/rs/debug/*.apk; do
    if [[ -f "$apk" ]]; then
      sha256sum "$apk" >>"$out" || return 1
    fi
  done
  sort -k2 -o "$out" "$out" || return 1
}

native_reassembly() {
  apk_hash_manifest before || return 1
  rm -rf \
    app/build/intermediates/merged_jni_libs \
    app/build/intermediates/merged_native_libs \
    app/build/intermediates/stripped_native_libs \
    app/build/outputs/apk/oss/debug \
    app/build/outputs/apk/rs/debug || return 1
  # Split per flavor to stay within the 4096m Gradle daemon heap.
  gradle :app:assembleOssDebug --max-workers=1 -x :rclone:buildAll || return 1
  gradle :app:assembleRsDebug --max-workers=1 -x :rclone:buildAll || return 1
  apk_hash_manifest after || return 1
  if diff -u "$LOG_DIR/apk-hashes-before.txt" "$LOG_DIR/apk-hashes-after.txt"; then
    echo "APK SHA-256 hashes unchanged after native rebuild and reassembly."
  else
    echo "WARNING: APK SHA-256 hashes changed after native rebuild and reassembly (informational; strict 16 KB verification still gates)." >&2
  fi
}

verify_native_oss() {
  PYTHONDONTWRITEBYTECODE=1 python3 tools/verify_native.py \
    app/build/outputs/apk/oss/debug --require-16k
}

verify_native_rs() {
  PYTHONDONTWRITEBYTECODE=1 python3 tools/verify_native.py \
    app/build/outputs/apk/rs/debug --require-16k
}

maestro_flows() {
  local apks=(app/build/outputs/apk/oss/debug/*-oss-x86_64-debug.apk)
  if [[ ${#apks[@]} -ne 1 || ! -f "${apks[0]}" ]]; then
    echo "Expected exactly one OSS x86_64 debug APK under app/build/outputs/apk/oss/debug" >&2
    return 1
  fi
  MAESTRO_CLI_NO_ANALYTICS=1 SMOKE_APK="${apks[0]}" bash .maestro/run.sh
}

run_required preflight preflight
run_required shell-syntax shell_syntax
run_required git-diff-check git_diff_check
run_required python-tools-tests env PYTHONDONTWRITEBYTECODE=1 python3 -m unittest discover -s tools -p 'test_*.py'
run_required validation-scope-tests bash .github/scripts/tests/validation-scope-test.sh
run_required maestro-host-checks bash .github/scripts/tests/maestro-host-checks-test.sh

if [[ "$MODE" == "quick" ]]; then
  run_required jvm-static-incremental gradle \
    detekt ktlintChanged \
    :app:testOssDebugUnitTest :app:testRsDebugUnitTest \
    :core:data:testDebugUnitTest :core:process:testDebugUnitTest \
    :feature:explorer:testDebugUnitTest :safdav:testDebugUnitTest \
    -x :rclone:buildAll
else
  run_required jvm-tests-fresh gradle \
    :app:testOssDebugUnitTest :app:testRsDebugUnitTest \
    :core:data:testDebugUnitTest :core:process:testDebugUnitTest \
    :feature:explorer:testDebugUnitTest :safdav:testDebugUnitTest \
    --rerun-tasks -x :rclone:buildAll
  run_required static-kover-lint-fresh gradle \
    detekt ktlintChanged \
    :app:koverXmlReportOssDebug :app:koverHtmlReportOssDebug :app:koverVerifyOssDebug \
    :app:koverXmlReportRsDebug :app:koverHtmlReportRsDebug :app:koverVerifyRsDebug \
    :core:data:koverXmlReportDebug :core:data:koverHtmlReportDebug \
    :core:process:koverXmlReportDebug :core:process:koverHtmlReportDebug \
    :feature:explorer:koverXmlReportDebug :feature:explorer:koverHtmlReportDebug \
    :safdav:koverXmlReport :safdav:koverHtmlReport \
    :app:lintOssDebug :app:lintRsDebug \
    --rerun-tasks -x :rclone:buildAll
  run_required debug-apks-fresh gradle \
    :app:assembleOssDebug :app:assembleRsDebug \
    --rerun-tasks --max-workers=1 -x :rclone:buildAll
  run_required androidtest-benchmark-assemblies-fresh gradle \
    :app:assembleOssDebugAndroidTest :app:assembleRsDebugAndroidTest \
    :app:assembleOssBenchmark :benchmark:assembleOssBenchmark :benchmark:assembleRsBenchmark \
    --rerun-tasks --max-workers=1 -x :rclone:buildAll
  run_required native-build-fresh gradle \
    :rclone:buildAll --rerun-tasks --max-workers=1
  run_required native-reassembly native_reassembly
  run_required verify-native-oss verify_native_oss
  run_required verify-native-rs verify_native_rs
  run_required instrumentation-oss gradle \
    :app:connectedOssDebugAndroidTest --max-workers=1 -x :rclone:buildAll
  run_required instrumentation-rs gradle \
    :app:connectedRsDebugAndroidTest --max-workers=1 -x :rclone:buildAll
  run_required maestro-flows maestro_flows
fi

print_summary
