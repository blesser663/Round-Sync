# Testing

Authoritative validation evidence with fresh/cached/up-to-date labels is maintained in
`PROJECT_STATE.md`, `OVERNIGHT_REPORT.md`, and `CODEX_HANDOFF.md` section H. Only claim checks
actually executed on the stated tree; never describe unexecuted, skipped, or blocked checks as
passed.

## Local validation script (authoritative gate; GitHub Actions disabled)

GitHub Actions has been disabled for this repository by GitHub, and the owner has permanently
decided to continue development without it. Do not investigate Actions availability, attempt
workflow dispatch/reactivation, contact GitHub Support, or wait for hosted validation. Existing
`.github/workflows` files are preserved unchanged for potential future
use. Local validation is now the authoritative quality gate; independent review remains
required before merging (see `AGENTS.md`).

```bash
tools/validate.sh quick   # incremental dev loop: syntax/diff, Python+shell harnesses,
                          # detekt, ktlintChanged, all six JVM test tasks
tools/validate.sh full    # fresh (--rerun-tasks) release gate, sequential/low-memory:
                          # shell/Python harnesses, six JVM tasks, detekt/ktlintChanged,
                          # Kover reports+verify, OSS/RS lint, OSS/RS debug APKs,
                          # AndroidTest/benchmark assemblies, native rclone build,
                          # strict 16 KB packaging verify, connected instrumentation
                          # OSS+RS, and all five Maestro flows
```

- Runs stop at the first failed step, print the tail of that step's log, and always print an
  execution summary table. Per-step logs are written to
  `build/local-validation/<UTC timestamp>/` (gitignored).
- Gradle invocations run sequentially under `flock` (`ROUNDSYNC_GRADLE_LOCK`, default
  `${TMPDIR:-/tmp}/round-sync-gradle-build.lock`); packaging/native/connected steps use
  `--max-workers=1`, and native reassembly is split per flavor to avoid the 4096m daemon heap
  pressure. `KTLINT_BASE` defaults to the branch baseline `4e089f05` when present (override via
  environment).
- Full mode preflights JDK 17, Android SDK/adb, Go, Maestro, and one online disposable
  x86_64 Android emulator. Disconnect all other devices first, even if `ANDROID_SERIAL`
  is set. Full validation pins the emulator serial and checks it again before each
  connected suite and Maestro. Optional overrides: `JAVA_HOME`, `ANDROID_HOME`/`ANDROID_SDK_ROOT`,
  `ROUNDSYNC_VALIDATE_LOG_DIR`, `ROUNDSYNC_GRADLE_LOCK_TIMEOUT`, `GO_BIN_DIR`, `MAESTRO_BIN`.
- Full mode runs fresh (`--rerun-tasks`) JVM/static/Kover/lint/build tasks; quick mode is
  incremental. Report separately which checks ran fresh, which were cached/up-to-date, and what
  remains pending (for example signed release builds require an external keystore).

## 2026-12-19 session tree `2a12f0d7` (fresh full validation passed)

- Session window `2026-12-19T18:37:30Z`–`2026-12-20T04:37:30Z` on `modernization/2026`.
  Baseline repair `4b89c09b`; integrated shell `ae99f148`, sharing `2555b823`, performance
  `ccc6962d`, adaptive `e17cb225`, test flake fix `6790a186`, task-title/row-wrap fix
  `2a12f0d7`. Final source/test tree `2a12f0d7` pushed fast-forward to
  `origin modernization/2026`; remote SHA/tree verified; docs-only handoff commit follows.
- **Fresh quick gates** (`tools/validate.sh quick`, logs `build/local-validation/quick13`–`quick17`):
  passed on `4b89c09b` (558s), `ae99f148` (627s), `2555b823` (614s), `ccc6962d` (581s),
  `e17cb225` (593s). `quick17` app OSS/RS 302 suites / 2,104 tests each; `:core:data` 8/49;
  `:core:process` 5/72; `:feature:explorer` 5/37; `:safdav` 4/295; all 0 failures/errors/skipped;
  quick static tasks (detekt, ktlintChanged) and shell/Python/Maestro-host harnesses passed.
- **Fresh full `full1` on `e17cb225`**: preflight, shell-syntax, git-diff-check,
  python-tools-tests, validation-scope-tests and maestro-host-checks passed;
  `jvm-tests-fresh` failed on one test-isolation flake
  (`DirectoryViewModelListingTest.newerLoadCancelsInFlightRequestAndItsDestroyedProcessCannotPublish`,
  `Dispatchers.Main` reset race; 2,104 OSS tests, 1 failed). Later full steps did not run.
  Fix `6790a186` waits for canceled listing jobs in both cancellation tests; 5 repeated fresh
  targeted `--rerun` runs passed, detekt/ktlintChanged passed, independent review clean.
- **Fresh full `full2` on `6790a186`**: all non-Maestro steps passed; `maestro-flows` failed
  `tasks` and `triggers` (edited task title not rendered; row title ellipsized). Root cause:
  `TaskListScreen` cached `filteredTasks` using only `state.tasks`/`remoteFilterId` while
  mutable data-class `Task.equals` compares only `id`, so same-id edited tasks did not
  invalidate `remember`; Task/Trigger/Log rows also forced `maxLines = 1`.
- **Fix `2a12f0d7` validation**: targeted `TasksTriggersWave8UiTest` same-id refresh test and
  `AdaptiveLayoutRegressionTest` (17 tests incl. task/trigger/log wrapping) passed;
  `:app:detekt ktlintChanged` passed; independent review mergeable with only Low advisories;
  direct five-flow Maestro run after APK rebuild passed all flows.
- **Fresh full `full3` on `2a12f0d7` (authoritative final gate)**: passed all 17 steps in
  2,457s (`build/local-validation/full3`):
  `preflight` 0s, `shell-syntax` 0s, `git-diff-check` 0s, `python-tools-tests` 2s (35 tests),
  `validation-scope-tests` 0s (19 tests), `maestro-host-checks` 6s (17 tests),
  `jvm-tests-fresh` 623s (app OSS/RS 302 suites/2,108 tests each; `:core:data` 8/49;
  `:core:process` 5/72; `:feature:explorer` 5/37; `:safdav` 4/295; all 0
  failures/errors/skipped), `static-kover-lint-fresh` 739s (detekt, ktlintChanged, Kover
  OSS/RS verify, lint OSS/RS), `debug-apks-fresh` 138s,
  `androidtest-benchmark-assemblies-fresh` 261s, `native-build-fresh` 42s,
  `native-reassembly` 59s, `verify-native-oss` 0s, `verify-native-rs` 0s (all four ABIs +
  universal minimum PT_LOAD alignment 16384 in both flavors), `instrumentation-oss` 31s,
  `instrumentation-rs` 32s (27 reported each; 16 KB startup test skipped on 4 KB emulator),
  `maestro-flows` 524s (`smoke` 1m23s, `local-files` 2m3s, `tasks` 1m44s, `triggers` 1m30s,
  `remotes` 1m30s; all passed).
- Slice-level fresh targeted checks recorded by agents before merge: shell 99 tests across 9
  classes + Custom/accessibility suites + `:app:detekt`/ktlint; sharing 151 tests + repeated
  `ShareFragmentLifecycleTest` + detekt/ktlint; adaptive 130 tests across 24 classes +
  `:app:detekt :core:designsystem:detekt ktlintChanged`; performance 254 targeted app tests +
  fresh `:feature:explorer:testDebugUnitTest --rerun-tasks` (37 tests) + detekt/ktlintChanged
  with `KTLINT_BASE=e97534a0`; each `git diff --check` clean. These are historical relative
  to `full3`, which is the authoritative fresh gate for `2a12f0d7`.
- Visual evidence: baseline `/tmp/opencode/s13/baseline-shots/{current,main,shell}.png`;
  post-change `/tmp/opencode/s13/post-shots/{s13-main,s13-search,s13-trigger-time}.png`.
  Measurements: `docs/perf-search-s13.md` (desktop JVM only; indexed search ~1.86x @48 /
  ~2.07x @1024 items, 67–71% fewer bytes/query; sort unchanged).
- Not run/pending: release/minified signed builds (no keystore), 16 KB runtime device test,
  device Macrobenchmarks, real SAF provider scenarios, TalkBack/localization device review.
  Hosted CI permanently disabled; workflows untouched. Non-blocking Low advisories from
  `2a12f0d7` review: `TaskRemoteFilter`/`TriggerEditorScreen` remaining task-list `remember`
  keys, dead `LogScreen` overflow path, optional `TasksViewModel` revision test.

## Final tree `d4d19888` (2026-12-18 owner-requested stop; historical; full validation pending)

- Commits above `3faf29d0`: `4256acd2` (compact dialog scrim tap-dismiss/header pinning, banner
  FlowRow, dialog bounds/callback test, lint warning removal), `04c89f6b` (keep-saved after
  failed upgrade reset test), `8eea99eb` (`tools/validate.sh` + review P2 failure-propagation
  and preflight fixes), `d4d19888` (keep-saved does not write again assertion, not yet executed
  in a completed final-tree run).
- Evidence executed fresh on this tree: `tools/validate.sh full` started 10:06 UTC; base steps
  `preflight`, `shell-syntax`, `git-diff-check`, `python-tools-tests` (35 tests), `validation-scope-tests`
  (19 passed), and `maestro-host-checks` (11 passed) passed. `jvm-tests-fresh` was running when
  the owner requested push-and-stop at ~10:10 UTC and was terminated (exit 143). **All remaining
  full-validation steps are pending on `d4d19888`; run `tools/validate.sh full` before further
  work/merge and do not report them as passed.**
- Earlier `tools/validate.sh quick` passed at 10:02 UTC (4m16s) on the initial script version;
  the script was subsequently amended in `8eea99eb` for review P2 fixes, and the follow-up
  independent review found no P1/P2.
- Fresh full validation below on `b1ab02d3` remains historical evidence for the integrated
  feature changes; final-tree full validation is still required.

## Continued-session final tree `b1ab02d3` (2026-12-18; historical; superseded by newer final tree above when present)

All checks below ran fresh after final code commit `b1ab02d3` (logs under `/tmp/opencode/`).
The `ff91b4ef` details retained in later sections are historical.

- Six JVM tasks `--rerun-tasks -x :rclone:buildAll` (`lead-jvm-fresh2.log`): **BUILD SUCCESSFUL
  in 5m09s**, 205/205 tasks executed — app OSS/RS each **227 suites / 1672 tests**, 0
  failures/errors/skipped; `:core:data` 8/49; `:core:process` 5/72; `:feature:explorer` 4/32;
  `:safdav` 4/295; all clean.
- Static/Kover/lint fresh (`lead-static-kover-lint-fresh2.log`, `KTLINT_BASE=4e089f05`):
  **BUILD SUCCESSFUL in 6m39s**, 372/372 tasks — detekt (five modules), ktlintChanged, Kover
  XML/HTML/Verify OSS+RS, lint OSS+RS all passed. Lint **0 errors / 467 warnings** each (2 info;
  new warnings are two `MissingTranslation` entries for new onboarding strings). Kover
  instruction/line/branch: `:app` OSS 69.67/72.95/59.65%, RS 69.67/72.95/59.64%;
  `:core:data` 80.21/84.41/62.18; `:core:process` 87.70/85.99/66.67; `:feature:explorer`
  92.31/90.15/83.06; `:safdav` 63.37/68.44/56.77; thresholds/config unchanged.
- Debug assemblies fresh (`lead-assemble-debug-fresh2.log`): **BUILD SUCCESSFUL in 2m41s**,
  182/182 tasks; OSS/RS each five APKs. AndroidTest/benchmark assemblies fresh
  (`lead-assemble-tests-bench-fresh2.log`): **BUILD SUCCESSFUL in 4m37s**, 495/495 tasks.
- Native fresh (`lead-native-fresh2.log`): `:rclone:buildAll --rerun-tasks` **BUILD SUCCESSFUL
  in 40s**, 8/8 tasks; split OSS/RS reassembly 27s each after clearing generated JNI/APK outputs
  with identical APK hashes before/after; strict `verify_native.py ... --require-16k` exited 0
  for OSS and RS with minimum PT_LOAD alignment **16384** for all ABIs + universal APKs.
- Python/shell fresh: tools unittest discovery 35 OK, validation-scope 19 passed, Maestro host
  checks 11 passed, `bash -n .maestro/run.sh`, `git diff --check` clean.
- Instrumentation API 34 `tests34` (`lead-connected-oss2.log`, `lead-connected-rs2.log`):
  OSS and RS each **26 tests, 0 failures, 0 errors, 1 skipped** (28s/27s; skip is
  `NativeStartupTest.startsOn16kPages` on 4 KB image).
- Maestro CLI 2.6.1 full `.maestro/run.sh` on final OSS x86_64 APK (`lead-maestro-fresh2.log`):
  all five flows passed (`smoke` 1m22s, `local-files` 2m01s, `tasks` 1m42s, `triggers` 1m31s,
  `remotes` 1m29s) with host/crash/ANR checks clean.
- Visual/IME evidence under `/tmp/opencode/rs-blue-ui-screenshots/` and
  `/tmp/opencode/ime-landscape-dialog.png` → `/tmp/opencode/time-dialog-ime-fix2.png`.
- Historical hosted note (do not investigate): Actions disabled for `a2604c2f`/`b1ab02d3`
  (0 runs/check-runs, dispatch HTTP 422); local validation is the authoritative gate.

## JVM tests and coverage

Run all six unit-test tasks without rebuilding rclone:

```bash
./gradlew --no-daemon \
  :app:testOssDebugUnitTest :app:testRsDebugUnitTest \
  :core:data:testDebugUnitTest :core:process:testDebugUnitTest \
  :feature:explorer:testDebugUnitTest :safdav:testDebugUnitTest \
  -x :rclone:buildAll
```

Fresh `--rerun-tasks` results on final tree `ff91b4ef` (2026-12-18, BUILD SUCCESSFUL in 5m20s,
205/205 tasks executed):

- `:app:testOssDebugUnitTest`: 222 suites / **1644 tests**, 0 failures, 0 errors, 0 skipped.
- `:app:testRsDebugUnitTest`: 222 suites / **1644 tests**, 0 failures, 0 errors, 0 skipped.
- `:core:data:testDebugUnitTest`: 8 suites / **49 tests**, 0 failures/errors/skipped.
- `:core:process:testDebugUnitTest`: 5 suites / **72 tests**, 0 failures/errors/skipped.
- `:feature:explorer:testDebugUnitTest`: 4 suites / **32 tests**, 0 failures/errors/skipped.
- `:safdav:testDebugUnitTest`: 4 suites / **295 tests**, 0 failures/errors/skipped.

Historical 2026-12-17 checkpoint `7f03bb04`: app OSS/RS 196 suites / 1506 tests each, same
module counts above; BUILD SUCCESSFUL in 4m31s, 205/205 tasks.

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

On `ff91b4ef`, `:app:koverVerifyOssDebug` and `:app:koverVerifyRsDebug` executed fresh and
passed with the existing threshold unchanged (`minValue 4`); module reports are evidence only
(no module verify gates beyond app). Reports are under each module's
`build/reports/kover/` directory. Measured instruction / line / branch coverage:
`:app` OSS 69.18% / 72.67% / 59.42%, RS 69.18% / 72.67% / 59.43%; `:core:data` 80.21% / 84.41% /
62.18%; `:core:process` 87.70% / 85.99% / 66.49%; `:feature:explorer` 92.31% / 90.15% / 83.06%;
`:safdav` 63.37% / 68.44% / 56.77%. (2026-12-17 `7f03bb04`: app OSS 66.40/70.29/57.16, RS
66.40/70.29/57.13; other modules same except `core:process` 87.51/85.88/66.32.)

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

On `ff91b4ef` (2026-12-18): fresh `--rerun-tasks -x :rclone:buildAll` run for
`detekt ktlintChanged :app:koverXmlReportOssDebug :app:koverHtmlReportOssDebug
:app:koverVerifyOssDebug :app:koverXmlReportRsDebug :app:koverHtmlReportRsDebug
:app:koverVerifyRsDebug :app:lintOssDebug :app:lintRsDebug` was **BUILD SUCCESSFUL in 7m24s**
(292/292 tasks executed). Detekt (all five module tasks), `ktlintChanged` (`KTLINT_BASE=4e089f05`),
Kover XML/HTML/Verify OSS+RS, and both lint debug variants executed fresh and passed; lint:
**0 errors / 465 warnings** each (warnings remain). No detekt config/threshold changes and no
new baseline entries were added (only 11 obsolete onboarding entries pruned in `72e26024`).

Fresh assemblies on `ff91b4ef` (2026-12-18):
- `:app:assembleOssDebug :app:assembleRsDebug --rerun-tasks --max-workers=1 -x :rclone:buildAll`
  **BUILD SUCCESSFUL in 2m47s**, 182/182 tasks executed; OSS/RS each five split/universal APKs.
- `:app:assembleOssDebugAndroidTest :app:assembleRsDebugAndroidTest :app:assembleOssBenchmark
  :benchmark:assembleOssBenchmark :benchmark:assembleRsBenchmark --rerun-tasks --max-workers=1`
  **BUILD SUCCESSFUL in 4m45s**, 495/495 tasks executed.
- Operational note: a single combined `--rerun-tasks` invocation including both split-APK
  package tasks OOM'd in Gradle `ApkFlinger` at the 4096m daemon heap; split fresh runs passed
  with no repo test/threshold/config changes (2026-12-17 `7f03bb04` combined run was
  **BUILD SUCCESSFUL in 3m4s**, 742 tasks: 81 executed, 661 up-to-date).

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

On `ff91b4ef` (2026-12-18): fresh `:rclone:buildAll --rerun-tasks` succeeded in 41s (8/8 tasks
executed); reassembly after native rebuild succeeded in 16s (1 executed, 185 up-to-date) with
identical APK SHA-256 hashes before/after, and both strict `verify_native.py ... --require-16k`
invocations exited 0 with minimum PT_LOAD alignment **16384** for all four ABIs
(`armeabi-v7a`, `arm64-v8a`, `x86`, `x86_64`) and both universal APKs. Historical checkpoints:
`d31e6396` (2026-12-17) fresh build 42s/8 tasks, reassembly 26s; rebuilt `7f03bb04` strict
verification also passed 16384. Generated `.so`/APK artifacts are gitignored and must never be
committed.

## Python and shell checks

Fresh on `ff91b4ef` (2026-12-18):

```bash
PYTHONDONTWRITEBYTECODE=1 python3 tools/test_verify_native.py        # 7 tests, OK
PYTHONDONTWRITEBYTECODE=1 python3 tools/sync_reliability/test_harness.py  # 28 tests, OK
PYTHONDONTWRITEBYTECODE=1 python3 -m unittest discover -s tools -p 'test_*.py'  # 35 tests, OK
bash .github/scripts/tests/validation-scope-test.sh                 # 19 tests passed
bash .github/scripts/tests/maestro-host-checks-test.sh              # 11 tests passed
bash -n .maestro/run.sh && git diff --check
```

## Instrumentation tests

Hosted CI configures `:app:connectedOssDebugAndroidTest` on Android 34 via
`reactivecircus/android-emulator-runner` on `ubuntu-latest` (or self-hosted only with
`/dev/kvm`; without KVM the workflow reports the skip). CI builds both
`:app:assembleOssDebugAndroidTest` and `:app:assembleRsDebugAndroidTest`.

Local API 34 emulator (`tests34`, x86_64, 4 KB pages, software GPU `-gpu off -memory 2048
-cores 2`) results on `ff91b4ef` (2026-12-18):

- `:app:connectedOssDebugAndroidTest`: **26 tests, 0 failures, 0 errors, 1 skipped**
  (`NativeStartupTest.startsOn16kPages` requires a 16 KB page-size image), BUILD SUCCESSFUL in
  36s.
- `:app:connectedRsDebugAndroidTest`: **26 tests, 0 failures, 0 errors, 1 skipped**, BUILD
  SUCCESSFUL in 29s.

Historical 2026-12-17 `7f03bb04`: same 26/0/0/1 counts in 26s/25s.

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

Use a fresh disposable x86_64 Android emulator as the only online device. The runner
checks its serial, emulator property and ABI before installing anything. It cannot
tell if the emulator contains important data. Set `SMOKE_APK` to the OSS debug APK.

```bash
SMOKE_APK=$(ls app/build/outputs/apk/oss/debug/*x86_64*.apk) bash .maestro/run.sh
```

Latest local Maestro CLI 2.6.1 full `.maestro/run.sh` on final `ff91b4ef` APK (2026-12-18,
`/tmp/opencode/logs/fix5-maestro.log`): **passed all five flows** (`smoke` 1m24s, `local-files`
2m03s, `tasks` 1m42s, `triggers` 1m32s, `remotes` 1m29s) with host/crash/ANR checks clean.
Visual validation used cloned/synthetic matrix flows under `build/maestro-matrix/` (wide 1600x1000
@200dpi, large font 1.5, rotation draft retention, keyboard-open validation/save, light/dark
themes, normal editor, picker indicator) with before/after baseline `4e089f05` pairs under
`build/maestro-compare/`; see `OVERNIGHT_REPORT.md` for paths and the dark-theme flow's
retained-scroll `Title` selector note.

Latest hosted Maestro evidence: `50187778934` on `1355e8d1` **passed** (2026-12-18); Android
validation `50187778824` on that SHA failed two assertions + 8-minute JVM timeout, addressed by
later local commits. No hosted runs were created for `cab352f3`/`ff91b4ef`; manual dispatch
returned HTTP 422 "Actions has been disabled for this repository", so hosted validation of the
final tree is pending/unavailable. Historical hosted evidence: baseline `4e089f05` Maestro
`49927629566` passed; `1fbcb777` Maestro `49963628308` failed on missing onboarding
`.*:id/next` (fixed in `fbea8a45`); `a96c7daf` Maestro `49971125269` passed while Android
validation `49971125076` hit a self-hosted Gradle-daemon disappearance; on CI-hardening commit
`57695868`, Android `49978899648`, Maestro `49978899616`, and dependency verification
`49978899658` all passed (see `OVERNIGHT_REPORT.md`).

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
separately on main (`6180fba5`) and its 295 `:safdav` tests pass on `7f03bb04`.

## Unavailable / blocked validation

- Release/minified builds — absent `app/.config/android/roundsync.keystore`; do not weaken
  signing identity.
- 16 KB runtime startup (`NativeStartupTest.startsOn16kPages`) — no 16 KB Android image/device;
  packaging/ELF strict verification passed.
- Hosted validation (Android validation, Maestro, dependency verification) for final
  `b1ab02d3` (and prior `ff91b4ef`): no runs/check-runs were created and workflow dispatch
  returned HTTP 422 "Actions has been disabled for this repository"; final-tree hosted results
  are pending/unavailable.
- Real-device macrobenchmarks/traces (JVM microbenchmark only on final tree);
  real-DocumentsProvider SAF scenarios; TalkBack/large-font/adaptive accessibility review and
  native-speaker localization review.
