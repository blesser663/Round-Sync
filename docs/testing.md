# Testing

Authoritative validation evidence with fresh/cached/up-to-date labels is maintained in
`PROJECT_STATE.md`, `OVERNIGHT_REPORT.md`, and `CODEX_HANDOFF.md` section H. Only claim checks
actually executed on the stated tree; never describe unexecuted, skipped, or blocked checks as
passed.

## JVM tests and coverage

Run all six unit-test tasks without rebuilding rclone:

```bash
./gradlew --no-daemon \
  :app:testOssDebugUnitTest :app:testRsDebugUnitTest \
  :core:data:testDebugUnitTest :core:process:testDebugUnitTest \
  :feature:explorer:testDebugUnitTest :safdav:testDebugUnitTest \
  -x :rclone:buildAll
```

Fresh `--rerun-tasks` results on final overnight tree `d31e6396` (2026-12-17, BUILD SUCCESSFUL
in 4m38s, 205/205 tasks executed):

- `:app:testOssDebugUnitTest`: 196 suites / **1505 tests**, 0 failures, 0 errors, 0 skipped.
- `:app:testRsDebugUnitTest`: 196 suites / **1505 tests**, 0 failures, 0 errors, 0 skipped.
- `:core:data:testDebugUnitTest`: 8 suites / **49 tests**, 0 failures/errors/skipped.
- `:core:process:testDebugUnitTest`: 5 suites / **71 tests**, 0 failures/errors/skipped.
- `:feature:explorer:testDebugUnitTest`: 4 suites / **32 tests**, 0 failures/errors/skipped.
- `:safdav:testDebugUnitTest`: 4 suites / **295 tests**, 0 failures/errors/skipped.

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

On `d31e6396`, `:app:koverVerifyOssDebug` and `:app:koverVerifyRsDebug` executed fresh and
passed with the existing threshold unchanged (`minValue 4`); module reports are evidence only
(no module verify gates beyond app). Reports are under each module's
`build/reports/kover/` directory. Measured instruction / line / branch coverage:
`:app` OSS 66.36% / 70.27% / 57.11%, RS 66.36% / 70.27% / 57.12%; `:core:data` 80.21% / 84.41% /
62.18%; `:core:process` 87.48% / 85.81% / 66.20%; `:feature:explorer` 92.31% / 90.15% / 83.06%;
`:safdav` 63.37% / 68.44% / 56.77%.

## Static analysis, changed-file style, lint, and assemblies

```bash
KTLINT_BASE=4e089f05 ./gradlew --no-daemon \
  detekt ktlintChanged \
  :app:lintOssDebug :app:lintRsDebug \
  :app:assembleOssDebug :app:assembleRsDebug \
  :app:assembleOssDebugAndroidTest :app:assembleRsDebugAndroidTest \
  :app:assembleOssBenchmark :benchmark:assembleOssBenchmark :benchmark:assembleRsBenchmark \
  -x :rclone:buildAll
```

On `d31e6396`: combined static/Kover/lint/assemblies run **BUILD SUCCESSFUL in 4m08s**
(742 tasks: 166 executed, 5 from cache, 571 up-to-date).

- `ktlintChanged` with `KTLINT_BASE=4e089f05`: executed fresh and passed.
- Detekt: `:app:detekt` was FROM-CACHE and other module detekt tasks were UP-TO-DATE in the
  combined run. A separate `./gradlew --no-daemon -x :rclone:buildAll detekt --rerun-tasks`
  executed all five module detekt tasks fresh on the final code tree `d31e6396` and passed in
  20s (9/9 tasks executed). Fresh `:app:detekt` also passed on content-identical worktree
  commit `336a6a35` (with 17 suites/120 targeted tests). No detekt config or threshold changes
  were made and no new baseline entries were added; the only baseline change since `4e089f05`
  is pruning 11 obsolete entries for deleted onboarding files in `72e26024`.
- Both Android lint debug variants executed fresh and passed with **0 errors / 472 warnings**
  each (warnings remain).
- `:app:assembleOssDebug`, `:app:assembleRsDebug`, `:app:assembleRsDebugAndroidTest`, and
  `:app:assembleOssBenchmark` executed successfully; `:app:assembleOssDebugAndroidTest` and
  benchmark module assemblies were UP-TO-DATE on unchanged inputs.

Environment used locally: JDK 17 at `$HOME/android-tools/jdk-17.0.20.1+1`, Android SDK at
`$HOME/android-tools/sdk`, Go 1.24.13 at `/tmp/opencode/go/bin`;
`flock -w 180 /tmp/opencode/gradle-build.lock` serializes Gradle. Logs under `/tmp/opencode`
are ephemeral.

## Native build and strict 16 KB packaging verification

Native 16 KB alignment is configured in `rclone/build.gradle` via `CGO_LDFLAGS`
`-Wl,-z,max-page-size=16384`. Verify freshly on the final tree:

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

On `d31e6396` (2026-12-17): fresh `:rclone:buildAll --rerun-tasks` succeeded in 42s (8/8 tasks
executed); after deleting stale generated intermediates/APK outputs, reassembly succeeded in
26s (9 executed, 173 up-to-date) and `:app:verifyOssNative` reported 16384. Both strict
`verify_native.py ... --require-16k` invocations exited 0 with minimum PT_LOAD alignment
**16384** for all four ABIs (`armeabi-v7a`, `arm64-v8a`, `x86`, `x86_64`) and both universal
APKs. Generated `.so`/APK artifacts are gitignored and must never be committed.

## Python and shell checks

Fresh on `d31e6396`:

```bash
PYTHONDONTWRITEBYTECODE=1 python3 tools/test_verify_native.py        # 7 tests, OK
PYTHONDONTWRITEBYTECODE=1 python3 tools/sync_reliability/test_harness.py  # 28 tests, OK
bash .github/scripts/tests/validation-scope-test.sh                 # 19 tests passed
bash .github/scripts/tests/maestro-host-checks-test.sh              # 11 tests passed
bash -n .maestro/run.sh && git diff --check
```

## Instrumentation tests

Hosted CI configures `:app:connectedOssDebugAndroidTest` on Android 34 via
`reactivecircus/android-emulator-runner` on `ubuntu-latest` (or self-hosted only with
`/dev/kvm`; without KVM the workflow reports the skip). CI builds both
`:app:assembleOssDebugAndroidTest` and `:app:assembleRsDebugAndroidTest`.

Local API 34 emulator (`tests34`, x86_64, 4 KB pages) results on `d31e6396`:

- `:app:connectedOssDebugAndroidTest`: **26 tests, 0 failures, 0 errors, 1 skipped**
  (`NativeStartupTest.startsOn16kPages` requires a 16 KB page-size image), BUILD SUCCESSFUL in
  29s.
- `:app:connectedRsDebugAndroidTest`: **26 tests, 0 failures, 0 errors, 1 skipped**, BUILD
  SUCCESSFUL in 27s.

Instrumented suite covers data repository CRUD, rclone local/config operations, configuration
backup/restore, configured alias transfer/sync, sync-log sanitization, packaged `librclone.so`
startup extraction, and process watcher behavior. A 16 KB runtime image remains unavailable
locally.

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

Latest confirmed hosted Maestro evidence on published baseline `4e089f05` (run `49927629566`,
2026-12-17): **passed** all five flows and task host checks. Hosted Maestro results for the
overnight checkpoint push are recorded in `OVERNIGHT_REPORT.md` once completed; do not assume
green until confirmed. Local Maestro CLI execution is unavailable on this machine.

Hosted Maestro run history is retrieved with:

```bash
gh run list --branch modernization/2026 --limit 5 \
  --json databaseId,name,headSha,status,conclusion,url
```

## SAF branch-local validation (`wave3/safdav-verify`, not integrated)

Preserved unintegrated branch `c77ca9b9` previously ran `:safdav:testDebugUnitTest`: **206
tests** passed (0 failures/errors/skipped: `DocumentsContractAccessTest` 74,
`SafDAVServerTest` 57, `SafFileAccessTest` 71, `XmlResponseSerializationTest` 4).
`:safdav:lintDebug` passed before the final small DCA patch and was not rerun after it;
`ktlintChanged` was not run (no changed Kotlin); no Android build, device/emulator, or hosted
CI validation was run on that branch. Residual correctness findings and required remediation/
tests are in `CODEX_HANDOFF.md` section E; do not integrate as-is. C4 audit remediation landed
separately on main (`6180fba5`) and its 295 `:safdav` tests pass on `d31e6396`.

## Unavailable / blocked validation

- Release/minified builds — absent `app/.config/android/roundsync.keystore`; do not weaken
  signing identity.
- 16 KB runtime startup (`NativeStartupTest.startsOn16kPages`) — no 16 KB Android image/device;
  packaging/ELF strict verification passed.
- Local Maestro CLI; real-device macrobenchmarks/traces; real-DocumentsProvider SAF scenarios;
  TalkBack/large-font/adaptive accessibility review and native-speaker localization review.
