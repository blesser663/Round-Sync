#!/usr/bin/env bash
set -euo pipefail
source .maestro/device.sh
require_test_emulator
app=de.felixnuesse.extract.debug
out=build/maestro
fixtures=.maestro/fixtures/roundsync-fixtures
check_timeout_seconds=${CHECK_TIMEOUT_SECONDS:-20}
task_result_timeout_seconds=${TASK_RESULT_TIMEOUT_SECONDS:-120}
device_fixtures=/sdcard/Download/roundsync-fixtures
device_task_output=/sdcard/roundsync-task-file.txt
mkdir -p "$out" "$out/checks"
adb install -r "${SMOKE_APK:?Set SMOKE_APK to the x86_64 OSS debug APK}"
# Wait for boot broadcasts before driving the launcher on a cold AVD.
timeout 90s adb shell am wait-for-broadcast-idle
adb logcat -c
# Suppress Android's first-use full-screen tip, which can intercept Next.
adb shell settings put secure immersive_mode_confirmations confirmed
# Suppress system crash/ANR dialogs (such as Pixel Launcher ANRs) that can
# cover the app under test. App crashes and ANRs are still checked explicitly
# below so this setting cannot hide target-app failures.
adb shell settings put global hide_error_dialogs 1
# Only run on a fresh disposable emulator. Keep special grants across launch.
adb shell appops set --uid "$app" MANAGE_EXTERNAL_STORAGE allow
adb shell pm grant "$app" android.permission.POST_NOTIFICATIONS
adb shell dumpsys deviceidle whitelist +"$app"
# Provision deterministic host fixtures and remove outputs from earlier runs.
adb shell rm -rf "$device_fixtures"
adb shell rm -rf /sdcard/Download/roundsync-task-target /sdcard/Download/roundsync-task-target-copy
adb shell rm -f "$device_task_output"
adb shell mkdir -p "$device_fixtures"
adb push "$fixtures/." "$device_fixtures/" >/dev/null
adb shell screenrecord --bit-rate 2000000 --time-limit 180 /sdcard/smoke.mp4 &
recorder=$!
failures=0
stop_recording() {
    if [ -n "${recorder:-}" ]; then
        adb shell pkill -INT screenrecord >/dev/null 2>&1 || true
        wait "$recorder" 2>/dev/null || true
        recorder=
        adb pull /sdcard/smoke.mp4 "$out/" >/dev/null 2>&1 || true
    fi
}
collect() {
    set +e
    adb exec-out screencap -p > "$out/final.png"
    stop_recording
    adb logcat -d -b crash > "$out/crash.log"
    grep -A 5 -F "Process: $app," "$out/crash.log" || true
    adb logcat -d -t 1500 > "$out/logcat.txt"
    if adb shell run-as "$app" test -f files/sync.log >/dev/null 2>&1; then
        adb exec-out run-as "$app" cat files/sync.log > "$out/sync.log" 2>/dev/null || rm -f "$out/sync.log"
    fi
}
run_flow() {
    local name=$1 file=$2
    local report="$out/report-$name.xml"
    local output_dir="$out/$name"
    local debug_dir="$out/debug/$name"
    if [ "$name" = "smoke" ]; then
        report="$out/report.xml"
        output_dir="$out"
        debug_dir="$out/debug"
    fi
    mkdir -p "$output_dir" "$debug_dir"
    # Pin the device driver port below Android's ephemeral range. Maestro
    # picks a host port that can already be bound on the device, failing
    # driver startup with EADDRINUSE before the flow runs.
    if maestro --device "$ANDROID_SERIAL" test --format JUNIT --output "$report" \
        --driver-host-port 7001 \
        --test-output-dir "$output_dir" --debug-output "$debug_dir" "$file"; then
        echo "Flow passed: $name"
    else
        echo "Flow failed: $name" >&2
        failures=$((failures + 1))
    fi
}

trap collect EXIT
run_flow smoke .maestro/smoke.yaml
stop_recording

assert_device_file() {
    local remote_path=$1
    local deadline=$((SECONDS + check_timeout_seconds))
    while (( SECONDS < deadline )); do
        if adb shell test -f "$remote_path" >/dev/null 2>&1; then
            return 0
        fi
        sleep 1
    done
    echo "Check failed: missing device file $remote_path" >&2
    return 1
}

assert_device_absent() {
    local remote_path=$1
    local deadline=$((SECONDS + check_timeout_seconds))
    while (( SECONDS < deadline )); do
        if ! adb shell test -e "$remote_path" >/dev/null 2>&1; then
            return 0
        fi
        sleep 1
    done
    echo "Check failed: unexpected device path $remote_path" >&2
    return 1
}

assert_device_matches() {
    local remote_path=$1 fixture=$2 name=$3
    local captured="$out/checks/$name"
    local deadline=$((SECONDS + check_timeout_seconds))
    while (( SECONDS < deadline )); do
        if adb exec-out cat "$remote_path" > "$captured" 2>/dev/null &&
            cmp -s "$captured" "$fixture"; then
            return 0
        fi
        sleep 1
    done
    if ! adb shell test -f "$remote_path" >/dev/null 2>&1; then
        echo "Check failed: missing device file $remote_path" >&2
        return 1
    fi
    echo "Check failed: device file $remote_path does not match $fixture" >&2
    return 1
}

check_local_files() {
    local failed=0
    assert_device_file "$device_fixtures/roundsync-e2e-renamed/move-me.txt" || failed=1
    assert_device_absent "$device_fixtures/move-me.txt" || failed=1
    assert_device_absent "$device_fixtures/roundsync-e2e-created" || failed=1
    assert_device_matches "$device_fixtures/roundsync-e2e-renamed/move-me.txt" \
        "$fixtures/move-me.txt" local-moved.txt || failed=1
    assert_device_file "$device_fixtures/upload-me.txt" || failed=1
    assert_device_matches "$device_fixtures/upload-me.txt" \
        "$fixtures/incoming/upload-me.txt" local-uploaded.txt || failed=1
    assert_device_absent "$device_fixtures/delete-me.txt" || failed=1
    return "$failed"
}

wait_for_task_result() {
    local deadline=$((SECONDS + task_result_timeout_seconds))
    while (( SECONDS < deadline )); do
        if adb shell test -f "$device_task_output" >/dev/null 2>&1; then
            local sync_log
            sync_log=$(adb exec-out run-as "$app" cat files/sync.log 2>/dev/null || true)
            if grep -qF 'RS E2E Copy Task Edited sync successful' <<<"$sync_log"; then
                return 0
            fi
        fi
        sleep 2
    done
    echo "Check failed: timed out waiting for task transfer and success log" >&2
    return 1
}

check_task_output() {
    local failed=0
    wait_for_task_result || failed=1
    assert_device_file "$device_task_output" || failed=1
    assert_device_matches "$device_task_output" \
        "$fixtures/task-source/roundsync-task-file.txt" task-output.txt || failed=1
    assert_device_file "$device_fixtures/task-source/roundsync-task-file.txt" || failed=1
    return "$failed"
}

check_app_health() {
    local failed=0
    local crash_log anr_log
    crash_log=$(adb logcat -d -b crash)
    if grep -Fq "Process: $app," <<<"$crash_log" ||
        grep -Fq ">>> $app <<<" <<<"$crash_log"; then
        echo "Check failed: $app crashed during Maestro validation (see $out/crash.log)" >&2
        printf '%s\n' "$crash_log" > "$out/app-crash.log"
        failed=1
    fi
    # am_anr events include the package as a comma-delimited field; also scan
    # the main buffer for the ActivityManager ANR report.
    anr_log=$(adb logcat -d -b events -s am_anr | grep -F ",$app," || true)
    if [ -z "$anr_log" ]; then
        anr_log=$(adb logcat -d | grep -F "ANR in $app" || true)
    fi
    if [ -n "$anr_log" ]; then
        echo "Check failed: $app triggered an ANR during Maestro validation" >&2
        printf '%s\n' "$anr_log" > "$out/app-anr.log"
        failed=1
    fi
    return "$failed"
}

run_flow local-files .maestro/local-files.yaml
if ! check_local_files; then
    failures=$((failures + 1))
fi
run_flow tasks .maestro/tasks.yaml
if ! check_task_output; then
    failures=$((failures + 1))
fi
run_flow triggers .maestro/triggers.yaml
# Run the remote rename flow last: it mutates and restores the provisioned alias label.
run_flow remotes .maestro/remotes.yaml
if ! check_app_health; then
    failures=$((failures + 1))
fi

if [ "$failures" -ne 0 ]; then
    echo "$failures validation step(s) failed" >&2
    exit 1
fi
