# Testing

Authoritative handoff validation evidence (with fresh/cached/up-to-date labels) is in
`CODEX_HANDOFF.md` section H and `PROJECT_STATE.md` section 4. Only claim checks actually
executed on the stated tree; never describe unexecuted, skipped, or blocked checks as passed.

## JVM tests and reports

Run all six unit-test tasks without rebuilding rclone:

```bash
./gradlew --no-daemon \
  :app:testOssDebugUnitTest :app:testRsDebugUnitTest \
  :core:data:testDebugUnitTest :core:process:testDebugUnitTest \
  :feature:explorer:testDebugUnitTest :safdav:testDebugUnitTest \
  -x :rclone:buildAll
```

Current counts on integrated tree `4bdf9d26` (local gate 2026-12-16): app OSS and RS each
**108 suites / 616 tests** (executed fresh); module tests were UP-TO-DATE on unchanged module
sources with result files from earlier successful runs — `:core:data` 3 suites/23 tests,
`:core:process` 2/6, `:feature:explorer` 3/18, `:safdav` 4/126; all 0 failures, 0 errors,
0 skipped.

Kover XML/HTML reports and app verification gates:

```bash
./gradlew --no-daemon \
  :app:koverXmlReportOssDebug :app:koverHtmlReportOssDebug :app:koverVerifyOssDebug \
  :app:koverXmlReportRsDebug :app:koverHtmlReportRsDebug :app:koverVerifyRsDebug \
  :core:data:koverXmlReportDebug :core:data:koverHtmlReportDebug \
  :core:process:koverXmlReportDebug :core:process:koverHtmlReportDebug \
  :feature:explorer:koverXmlReportDebug :feature:explorer:koverHtmlReportDebug \
  :safdav:koverXmlReport :safdav:koverHtmlReport \
  -x :rclone:buildAll
```

Reports are under each module's `build/reports/kover/` directory. On `4bdf9d26`, both app
`koverVerify` tasks passed with existing `minValue 4` threshold unchanged; module reports are
evidence only (no module verify gates beyond app). Measured instruction/line/branch:
`:app` OSS and RS 23.54% / 29.03% / 25.77%; `:core:data` 72.95/79.57/45.09;
`:core:process` 97.98/98.82/65.38; `:feature:explorer` 90.95/90.80/73.75; `:safdav`
55.97/56.35/46.90.

Static analysis, changed-file ktlint, lint, and assemblies:

```bash
KTLINT_BASE=62017b12 ./gradlew --no-daemon \
  detekt ktlintChanged \
  :app:lintOssDebug :app:lintRsDebug \
  :app:assembleOssDebug :app:assembleRsDebug \
  :app:assembleOssDebugAndroidTest :app:assembleRsDebugAndroidTest \
  :app:assembleOssBenchmark :benchmark:assembleOssBenchmark :benchmark:assembleRsBenchmark \
  -x :rclone:buildAll
```

On `4bdf9d26`: `ktlintChanged` vs `62017b12` executed fresh and passed; root `detekt` tasks
were UP-TO-DATE in the combined run, while the targeted post-`4bdf9d26` run executed fresh and
passed `:app:detekt` plus affected tests/ktlint in 39s. Android lint OSS and RS debug both
executed fresh and passed with **0 errors / 463 warnings** each (identical reports; warnings
remain). All listed debug/androidTest/benchmark assemblies completed successfully.

Environment wrapper used locally: `/tmp/opencode/gradle-task.sh` sets
`JAVA_HOME=$HOME/android-tools/jdk-17.0.20.1+1`, `ANDROID_HOME=$HOME/android-tools/sdk`,
serializes Gradle with a lock, and native builds use Go from `/tmp/opencode/go/bin`
(Go 1.24.13). Logs under `/tmp/opencode` are ephemeral.

## Native build and strict 16 KB packaging verification

Native 16 KB alignment is configured in `rclone/build.gradle` via `CGO_LDFLAGS`
`-Wl,-z,max-page-size=16384`. To verify freshly:

```bash
PATH="/tmp/opencode/go/bin:$PATH" ./gradlew --no-daemon :rclone:buildAll --rerun-tasks
rm -rf app/build/intermediates/merged_jni_libs \
  app/build/intermediates/merged_native_libs \
  app/build/intermediates/stripped_native_libs \
  app/build/outputs/apk/oss/debug app/build/outputs/apk/rs/debug
PATH="/tmp/opencode/go/bin:$PATH" ./gradlew --no-daemon :app:assembleOssDebug :app:assembleRsDebug
PYTHONDONTWRITEBYTECODE=1 python3 tools/verify_native.py \
  app/build/outputs/apk/oss/debug --require-16k
PYTHONDONTWRITEBYTECODE=1 python3 tools/verify_native.py \
  app/build/outputs/apk/rs/debug --require-16k
```

After rebuilding `app/lib/*/librclone.so`, Gradle can reuse stale merged JNI/native
intermediates and package old 4096-aligned binaries; always delete the listed generated
intermediates/APK outputs before strict verification. On final tree `4bdf9d26`, fresh
`:rclone:buildAll --rerun-tasks` succeeded in 41s (8 tasks executed), reassembly succeeded in
29s, and both strict `verify_native.py ... --require-16k` invocations exited 0 with minimum
PT_LOAD alignment **16384** for all four ABIs (`armeabi-v7a`, `arm64-v8a`, `x86`, `x86_64`) and
both universal APKs. Generated `.so`/APK artifacts are gitignored and must never be committed.

## Instrumentation tests

Hosted CI runs `:app:connectedOssDebugAndroidTest` on Android 34 via
`reactivecircus/android-emulator-runner` on `ubuntu-latest`. Self-hosted runs require
`/dev/kvm`; without it the workflow reports the skip explicitly. The instrumented suite covers
data repository CRUD, rclone local/config operations, configuration backup/restore,
configured alias transfer/sync, and sync-log sanitization.

CI builds both `:app:assembleOssDebugAndroidTest` and `:app:assembleRsDebugAndroidTest`.
Local instrumentation was not run at handoff (no AVD/KVM); hosted Android validation on
`62017b12` skipped device instrumentation because the self-hosted runner lacks KVM. Device
runtime confirmation remains pending. `NativeStartupTest.startsOn16kPages` requires a 16 KB
page-size Android image and was not run.

## Maestro flows

`.maestro/run.sh` provisions `.maestro/fixtures/roundsync-fixtures` under
`/sdcard/Download/`, sets `hide_error_dialogs 1`, checks target-app crash/ANR logs, pins
`--driver-host-port 7001`, and runs the smoke flow plus four extended flows:

- `local-files.yaml`: browse, create/rename folder, move, upload, delete.
- `tasks.yaml`: task validation, create, copy, edit, delete copy, run task.
- `triggers.yaml`: logs, trigger validation, create, toggle, edit, copy, delete.
- `remotes.yaml`: remote properties, rename round-trip, drawer pin toggle.

Set `SMOKE_APK` to the x86_64 OSS debug APK before invoking the script in the Maestro
workflow's emulator environment:

```bash
SMOKE_APK=$(ls app/build/outputs/apk/oss/debug/*x86_64*.apk) bash .maestro/run.sh
```

Navigation targets the toolbar action's accessibility label (`Open navigation menu`) instead
of screen coordinates. Local emulator execution may be unavailable on machines without an
AVD/system image; hosted results must be confirmed in CI.

Latest hosted Maestro evidence on pushed checkpoint `62017b12` (run `49653745705`,
2026-12-15): **failed** with 4 validation steps failed. `smoke` and `remotes` passed;
`local-files` failed assertion `"Select destination" is visible` (legacy `app_bar_main.xml`
toolbar title layout/zero-width title); `tasks` flow passed but host sync-log/task-output check
failed (old picker `initialPath` bug returning `"//"`; fix `c2bc145a` is integrated on main
but not yet hosted-verified); `triggers` failed `Save Trigger` not found (duplicate
`R.string.trigger_name` = `"Description"` section/header labels in `TriggerBasicsSection`).
Do not weaken selectors/assertions to hide these failures. Final handoff docs push triggers
new runs; retrieve results with
`gh run list --branch modernization/2026 --limit 5 --json databaseId,name,headSha,status,conclusion,url`.
Latest fully hosted-green checkpoint remains `469a8dc8` (code identical to docs `d2a06d08`):
Android validation `49553192108`, Maestro UI smoke `49553191935`, dependency verification
`49553071473`.

## SAF branch-local validation (`wave3/safdav-verify`, not integrated)

The preserved unintegrated branch at `c77ca9b9` ran `:safdav:testDebugUnitTest`: **206 tests**
passed (0 failures/errors/skipped): `DocumentsContractAccessTest` 74, `SafDAVServerTest` 57,
`SafFileAccessTest` 71, `XmlResponseSerializationTest` 4. `:safdav:lintDebug` passed before the
final small DCA patch and was **not rerun after** it; `ktlintChanged` was not run (no changed
Kotlin); no Android build, device/emulator, or hosted CI validation was run on the branch.
Residual correctness findings and required remediation/tests are in `CODEX_HANDOFF.md`
section E; do not integrate as-is.

## Unavailable / blocked validation

- Local instrumentation, local Maestro, device macrobenchmarks/traces (no AVD/KVM); hosted
  self-hosted instrumentation skipped without `/dev/kvm`.
- 16 KB runtime startup (`NativeStartupTest.startsOn16kPages`) — no 16 KB image/device;
  packaging/ELF verification passed.
- Release/minified builds — absent `app/.config/android/roundsync.keystore`; do not weaken
  signing identity.
- Native-speaker/TalkBack/large-font/adaptive device accessibility review.
