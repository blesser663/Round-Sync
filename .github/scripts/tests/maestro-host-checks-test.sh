#!/usr/bin/env bash
set -euo pipefail

repo_root=$(cd "$(dirname "${BASH_SOURCE[0]}")/../../.." && pwd)
tmp=$(mktemp -d "${TMPDIR:-/tmp}/round-sync-maestro-test.XXXXXX")
trap 'rm -rf "$tmp"' EXIT

app=de.felixnuesse.extract.debug
device="$tmp/device"
bin="$tmp/bin"
run_dir="$tmp/run"
mkdir -p "$bin" "$run_dir"
cp -R "$repo_root/.maestro" "$run_dir/.maestro"

make_adb() {
  cat > "$bin/adb" <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
root="${FAKE_DEVICE_ROOT:?}"
if [[ "$1" == devices ]]; then
  printf 'List of devices attached\n%b\n' "${FAKE_DEVICES-emulator-5554 device}"
  exit 0
fi
if [[ "$1" == -s && "$2" == emulator-5554 && "$3 $4" == "shell getprop" ]]; then
  case "$5" in
    ro.kernel.qemu) echo "${FAKE_QEMU-1}" ;;
    ro.product.cpu.abilist) echo "${FAKE_ABIS-x86_64,x86}" ;;
    *) exit 1 ;;
  esac
  exit 0
fi
touch "$root/adb-command"
[[ "${ANDROID_SERIAL:-}" == emulator-5554 ]] || exit 1
map_path() {
  case "$1" in
    /sdcard/*|/data/data/*) printf '%s%s\n' "$root" "$1" ;;
    *) printf '%s\n' "$1" ;;
  esac
}
if [[ "$1" == "exec-out" && "$2" == "run-as" ]]; then
  app=$3
  cat "$(map_path "/data/data/$app/$5")"
  exit 0
fi
if [[ "$1" == "shell" && "$2" == "run-as" ]]; then
  app=$3
  shift 3
  if [[ "$1" == "test" ]]; then
    path=$(map_path "/data/data/$app/$3")
    [[ "$2" == "-f" && -f "$path" ]] || [[ "$2" == "-e" && -e "$path" ]]
    exit $?
  fi
  exit 0
fi
if [[ "$1" == "exec-out" && "$2" == "cat" ]]; then
  cat "$(map_path "$3")"
  exit 0
fi
if [[ "$1" == "shell" ]]; then
  shift
  case "$1" in
    test)
      path=$(map_path "$3")
      [[ "$2" == "-f" && -f "$path" ]] || [[ "$2" == "-e" && -e "$path" ]]
      exit $?
      ;;
    screenrecord|am) exit 0 ;;
    *) exit 0 ;;
  esac
fi
if [[ "$1" == "logcat" ]]; then
  shift
  if [[ "${1:-}" == "-c" ]]; then
    exit 0
  fi
  if [[ "${1:-}" == "-d" && "${2:-}" == "-b" && "${3:-}" == "crash" ]]; then
    cat "$root/logs/crash.log" 2>/dev/null || true
    exit 0
  fi
  if [[ "${1:-}" == "-d" && "${2:-}" == "-b" && "${3:-}" == "events" ]]; then
    cat "$root/logs/events.log" 2>/dev/null || true
    exit 0
  fi
  cat "$root/logs/logcat.txt" 2>/dev/null || true
  exit 0
fi
if [[ "$1" == "pull" ]]; then
  mkdir -p "$3"
  : > "$3/smoke.mp4"
  exit 0
fi
if [[ "$1" == "install" || "$1" == "push" || "$1" == "wait-for-device" ]]; then
  exit 0
fi
exit 0
EOF
  chmod +x "$bin/adb"
  cat > "$bin/maestro" <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
[[ "$1" == --device && "$2" == emulator-5554 && "$3" == test ]] || exit 1
report=
while [[ $# -gt 0 ]]; do
  case "$1" in
    --output) report=$2; shift 2 ;;
    *) shift ;;
  esac
done
if [[ -n "$report" ]]; then
  mkdir -p "$(dirname "$report")"
  printf '%s\n' '<testsuite tests="1" failures="0"/>' > "$report"
fi
echo "Flow passed"
EOF
  chmod +x "$bin/maestro"
}

seed_device() {
  rm -rf "$device"
  mkdir -p \
    "$device/sdcard/Download/roundsync-fixtures/roundsync-e2e-renamed" \
    "$device/sdcard/Download/roundsync-fixtures/task-source" \
    "$device/data/data/$app/files" \
    "$device/logs"
  cp "$run_dir/.maestro/fixtures/roundsync-fixtures/move-me.txt" \
    "$device/sdcard/Download/roundsync-fixtures/roundsync-e2e-renamed/move-me.txt"
  cp "$run_dir/.maestro/fixtures/roundsync-fixtures/incoming/upload-me.txt" \
    "$device/sdcard/Download/roundsync-fixtures/upload-me.txt"
  cp "$run_dir/.maestro/fixtures/roundsync-fixtures/task-source/roundsync-task-file.txt" \
    "$device/sdcard/roundsync-task-file.txt"
  cp "$run_dir/.maestro/fixtures/roundsync-fixtures/task-source/roundsync-task-file.txt" \
    "$device/sdcard/Download/roundsync-fixtures/task-source/roundsync-task-file.txt"
  echo 'RS E2E Copy Task Edited sync successful' \
    > "$device/data/data/$app/files/sync.log"
  : > "$device/logs/crash.log"
  : > "$device/logs/events.log"
  : > "$device/logs/logcat.txt"
}

run_checks() {
  rm -rf "$run_dir/build"
  (cd "$run_dir" && env \
    PATH="$bin:$PATH" \
    ANDROID_SERIAL="${FAKE_SERIAL:-}" \
    FAKE_DEVICE_ROOT="$device" \
    SMOKE_APK="$tmp/smoke.apk" \
    CHECK_TIMEOUT_SECONDS=1 \
    TASK_RESULT_TIMEOUT_SECONDS=1 \
    timeout 30s bash .maestro/run.sh) > "$tmp/output.log" 2>&1
}

pass=0
fail=0
check() {
  local name=$1
  shift
  if "$@"; then
    pass=$((pass + 1))
    echo "ok - $name"
  else
    fail=$((fail + 1))
    echo "FAIL - $name" >&2
    cat "$tmp/output.log" >&2 || true
  fi
}

reject_unsafe_target() {
  seed_device
  if run_checks; then return 1; fi
  [[ ! -e "$device/adb-command" ]]
}

make_adb
touch "$tmp/smoke.apk"
FAKE_DEVICES="phone device" check "rejects physical devices before install" reject_unsafe_target
FAKE_DEVICES="emulator-5554 offline" check "rejects offline emulator" reject_unsafe_target
FAKE_DEVICES=$'emulator-5554 device\nphone device' FAKE_SERIAL=emulator-5554 \
  check "rejects multiple connected targets even with a serial" reject_unsafe_target
FAKE_SERIAL=emulator-5556 check "rejects changed serial" reject_unsafe_target
FAKE_QEMU=0 check "requires emulator property" reject_unsafe_target
FAKE_ABIS=arm64-v8a check "rejects incompatible ABI" reject_unsafe_target

seed_device
echo 'Process: com.example.other,' > "$device/logs/crash.log"
if run_checks; then result=0; else result=$?; fi
check "passes with all device fixtures, task output, health and unrelated crash log" test "$result" -eq 0

seed_device
echo 'Process: de.felixnuesse.extract.debug, pid 1' > "$device/logs/crash.log"
if run_checks; then result=0; else result=$?; fi
check "fails on app crash" test "$result" -ne 0
check "writes app crash log" grep -Fq "Process: $app," "$run_dir/build/maestro/app-crash.log"

seed_device
echo 'am_anr: [0,123,de.felixnuesse.extract.debug,1000]' > "$device/logs/events.log"
if run_checks; then result=0; else result=$?; fi
check "fails on app ANR" test "$result" -ne 0
check "writes app ANR log" test -s "$run_dir/build/maestro/app-anr.log"

seed_device
echo 'other log line' > "$device/data/data/$app/files/sync.log"
if run_checks; then result=0; else result=$?; fi
check "fails when task success log is missing" test "$result" -ne 0
check "reports task timeout" grep -Fq "timed out waiting for task transfer and success log" "$tmp/output.log"

seed_device
echo 'corrupt' > "$device/sdcard/Download/roundsync-fixtures/upload-me.txt"
if run_checks; then result=0; else result=$?; fi
check "fails when uploaded fixture content differs" test "$result" -ne 0
check "reports uploaded fixture mismatch" grep -Fq "does not match" "$tmp/output.log"

seed_device
cp "$run_dir/.maestro/fixtures/roundsync-fixtures/delete-me.txt" \
  "$device/sdcard/Download/roundsync-fixtures/delete-me.txt"
if run_checks; then result=0; else result=$?; fi
check "fails when deleted fixture is still present" test "$result" -ne 0
check "reports unexpected device path" grep -Fq "unexpected device path" "$tmp/output.log"

if (( fail > 0 )); then
  echo "$fail maestro host check test(s) failed, $pass passed" >&2
  exit 1
fi
echo "All $pass maestro host check tests passed"
