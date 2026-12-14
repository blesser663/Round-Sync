#!/usr/bin/env bash
set -euo pipefail
app=de.felixnuesse.extract.debug
out=build/maestro
mkdir -p "$out"
adb install "${SMOKE_APK:?Set SMOKE_APK to the x86_64 OSS debug APK}"
# Wait for boot broadcasts before driving the launcher on a cold AVD.
timeout 90s adb shell am wait-for-broadcast-idle
adb logcat -c
# Suppress Android's first-use full-screen tip, which can intercept Next.
adb shell settings put secure immersive_mode_confirmations confirmed
# Only run on a fresh disposable emulator. Keep special grants across launch.
adb shell appops set --uid "$app" MANAGE_EXTERNAL_STORAGE allow
adb shell appops set "$app" SCHEDULE_EXACT_ALARM allow
adb shell pm grant "$app" android.permission.POST_NOTIFICATIONS
adb shell dumpsys deviceidle whitelist +"$app"
adb shell screenrecord --bit-rate 2000000 --time-limit 150 /sdcard/smoke.mp4 &
recorder=$!
collect() {
    set +e
    adb exec-out screencap -p > "$out/final.png"
    adb shell pkill -INT screenrecord
    wait "$recorder"
    adb pull /sdcard/smoke.mp4 "$out/"
    adb logcat -d -b crash > "$out/crash.log"
    grep -A 5 -F "Process: $app," "$out/crash.log" || true
    adb logcat -d -t 1500 > "$out/logcat.txt"
}
trap collect EXIT
maestro test --format JUNIT --output "$out/report.xml" \
    --test-output-dir "$out" --debug-output "$out/debug" .maestro/smoke.yaml
