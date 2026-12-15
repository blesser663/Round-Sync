# Testing

## JVM tests and reports

Run the unit tests without rebuilding rclone:

```bash
./gradlew --no-daemon \
  :app:testOssDebugUnitTest :app:testRsDebugUnitTest \
  :core:data:testDebugUnitTest :core:process:testDebugUnitTest \
  :feature:explorer:testDebugUnitTest :safdav:testDebugUnitTest \
  -x :rclone:buildAll
```

Kover XML/HTML reports and the app verification gate:

```bash
./gradlew --no-daemon \
  :app:koverXmlReportOssDebug :app:koverVerifyOssDebug \
  :app:koverXmlReportRsDebug :app:koverVerifyRsDebug \
  :core:data:koverXmlReportDebug \
  :core:process:koverXmlReportDebug \
  :feature:explorer:koverXmlReportDebug \
  :safdav:koverXmlReport \
  -x :rclone:buildAll
```

Reports are under each module's `build/reports/kover/` directory.

Static analysis and lint for changed Kotlin files:

```bash
KTLINT_BASE=origin/modernization/2026 ./gradlew --no-daemon detekt ktlintChanged
```

## Instrumentation tests

Hosted CI runs `:app:connectedOssDebugAndroidTest` on Android 34 via
`reactivecircus/android-emulator-runner` on `ubuntu-latest`. Self-hosted runs
require `/dev/kvm`; without it the workflow reports the skip explicitly. The
instrumented suite covers data repository CRUD, rclone local/config operations,
configuration backup/restore, configured alias transfer/sync, and sync-log
sanitization.

The framework builds both `:app:assembleOssDebugAndroidTest` and
`:app:assembleRsDebugAndroidTest` in CI.

## Maestro flows

`.maestro/run.sh` provisions `.maestro/fixtures/roundsync-fixtures` under
`/sdcard/Download/` and runs the smoke flow plus four extended flows:

- `local-files.yaml`: browse, create/rename folder, move, upload, delete.
- `tasks.yaml`: task validation, create, copy, edit, delete copy, run task.
- `triggers.yaml`: logs, trigger validation, create, toggle, edit, copy, delete.
- `remotes.yaml`: remote properties, rename round-trip, drawer pin toggle.

Set `SMOKE_APK` to the x86_64 OSS debug APK before invoking the script in the
Maestro workflow's emulator environment:

```bash
SMOKE_APK=$(ls app/build/outputs/apk/oss/debug/*x86_64*.apk) bash .maestro/run.sh
```

Navigation targets the toolbar action's accessibility label
(`Open navigation menu`) instead of screen coordinates. Local emulator
execution may be unavailable on machines without an AVD/system image; Maestro
and instrumentation runtime results must be confirmed in hosted CI.
