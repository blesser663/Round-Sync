# Testing Round Sync

Run these commands from the repository root. GitHub Actions is disabled. Keep
the existing workflow files intact. [Project state](../PROJECT_STATE.md) records
the latest evidence. This page explains how to reproduce it.

## Choose a local check

| Command | Purpose | What it establishes |
| --- | --- | --- |
| `tools/validate.sh quick` | Development feedback | Bash syntax, Git diff checks, Python tests, validation-scope and Maestro host checks, detekt, ktlintChanged and six incremental JVM tasks |
| `tools/validate.sh full` | Check an integrated application tree before handoff | Fresh JVM and static checks, Kover, Android lint, APK and test builds, native packaging, instrumentation on both flavors and five Maestro flows |
| `tools/validate.sh --help` | Available options | Required tools, environment overrides and log location |

Both modes stop on the first failed step. The [script](../tools/validate.sh)
prints a summary and saves per-step logs under `build/local-validation/<UTC timestamp>/`.
Set `ROUNDSYNC_VALIDATE_LOG_DIR` to a new directory to keep reruns distinct.
Quick mode allows cached and up-to-date Gradle tasks. Full mode requests fresh
execution for the JVM, static, initial assembly and native build stages.

## Environment

- Start with the [build requirements](../README.md#requirements), Bash, Git and
  Python 3. Set `JAVA_HOME` to JDK 17 and `ANDROID_HOME` or `ANDROID_SDK_ROOT`
  to the Android SDK. The script also recognizes `sdk.dir` in `local.properties`.
- Full mode needs Android platform-tools, the pinned Go toolchain, Maestro and
  **exactly one online disposable x86_64 Android emulator**. Use a fresh API 34
  emulator in English for the existing flows. Disconnect other devices even if
  `ANDROID_SERIAL` is set. Check with `adb devices`. Optional path overrides
  include `GO_BIN_DIR` and `MAESTRO_BIN`.
- The [device guard](../.maestro/device.sh) checks the serial, emulator flag and
  ABI. It cannot tell if the data matters. Maestro grants permissions, changes
  global settings and replaces shared-storage fixtures and output files.
  **Never run these flows on a personal device or an emulator with valuable data.**
- The script uses `KTLINT_BASE=4e089f05` when available and otherwise falls back
  to `HEAD~1`. Set the variable to the intended comparison commit if necessary.
- Where `flock` is installed, the script serializes Gradle invocations with
  `ROUNDSYNC_GRADLE_LOCK` and `ROUNDSYNC_GRADLE_LOCK_TIMEOUT` (600 seconds by
  default). Avoid concurrent builds and competing emulator sessions. If a daemon
  disappears, inspect its log, available memory and active jobs before retrying.
  Preserve the original failure and distinguish a failed assertion from a lost process.

## Focused checks

Use the smallest relevant test while debugging. For example, exercise the
explorer interactions in both flavors or run storage tests separately.

```sh
./gradlew :app:testOssDebugUnitTest --tests '*ExplorerInteractionRegressionTest' \
  :app:testRsDebugUnitTest --tests '*ExplorerInteractionRegressionTest' -x :rclone:buildAll

./gradlew :core:data:testDebugUnitTest :core:process:testDebugUnitTest \
  :feature:explorer:testDebugUnitTest :safdav:testDebugUnitTest -x :rclone:buildAll

./gradlew detekt ktlintChanged :app:koverVerifyOssDebug :app:koverVerifyRsDebug \
  :app:lintOssDebug :app:lintRsDebug -x :rclone:buildAll
```

The two app tasks execute much of the same suite under different flavors.
Report per-flavor executions, failures, errors and skips. XML reports live in
each module's `build/test-results/<task>/` directory.

For the host-side checks without Gradle, run

```sh
git diff --check
git diff --cached --check
PYTHONDONTWRITEBYTECODE=1 python3 -m unittest discover -s tools -p 'test_*.py'
bash .github/scripts/tests/validation-scope-test.sh
bash .github/scripts/tests/maestro-host-checks-test.sh
```

The shell tests exercise local scripts. They do not dispatch workflows or run
the Android UI. See the [WebDAV study](sync-reliability.md) for the separate
host rclone campaign.

### Manual transfer review

For both flavors, exercise the dialog, approval data, worker and SFTP paths.

```sh
(
set -e
for flavor in Oss Rs; do
  ./gradlew ":app:test${flavor}DebugUnitTest" -x :rclone:buildAll \
    --tests '*TasksFragmentFirstTransferTest' --tests '*FirstTransferReviewTest' \
    --tests '*ManualApprovalContractTest' --tests '*SyncWorkerManualApprovalTest' \
    --tests '*RemoteOperandResolverContractTest' --tests '*SyncManagerGenerationEnqueueTest'
done
)
```

On a disposable profile, compare a normal copy with these interruptions.

| Interruption | Expected result |
| --- | --- |
| Rotate while reviewing, then cancel | No request is queued. Confirmation on an unchanged task queues once. |
| Import a different test configuration with the same IDs while reviewing | Confirmation asks for another review. The replacement account receives no transfer. |
| Change a filter rule, direction, destination or follow-up ID before launch | The stale run launches no process and schedules no follow-up. Review again reloads current values and waits for confirmation. |
| Choose SFTP home and root in turn | The review distinguishes `name:folder` from `name:/folder`. An ambiguous legacy folder requires reselection. |
| Reject enqueue or remove the saved task | An actionable failure replaces the start attempt. No automatic retry occurs. |

The [Tasks flow](../.maestro/tasks.yaml) covers a normal reviewed copy. The
failure cases above need the focused tests and separate device checks.
If full preflight fails, keep that result visible alongside any individual
builds and tests that passed.

## Packaging and device checks

Full mode assembles both debug flavors and AndroidTest APKs, the OSS benchmark
target and both benchmark harness APKs. It rebuilds bundled rclone, reassembles
each debug flavor and checks all four ABIs plus universal APKs. To inspect
**already rebuilt** APKs directly, run

```sh
python3 tools/verify_native.py app/build/outputs/apk/oss/debug --require-16k
python3 tools/verify_native.py app/build/outputs/apk/rs/debug --require-16k
```

ELF and APK alignment checks cannot establish runtime startup on 16 KB pages.
Check `NativeStartupTest.startsOn16kPages` on a suitable image. Report a skip
explicitly on a 4 KB device. Never rely on an APK built with
`-x :rclone:buildAll` for native testing unless the intended binaries were present.

The two instrumentation tasks are `:app:connectedOssDebugAndroidTest` and
`:app:connectedRsDebugAndroidTest`. Full mode then runs
[Maestro](../.maestro/run.sh) on the OSS x86_64 debug APK.

| Flow | Coverage |
| --- | --- |
| [Smoke](../.maestro/smoke.yaml) | Onboarding, navigation, local storage, restart and About |
| [Local files](../.maestro/local-files.yaml) | Folder creation, rename, move, upload and deletion |
| [Tasks](../.maestro/tasks.yaml) | Validation, Copy direction, editing, review and confirmation, source presence, destination bytes and log result |
| [Triggers](../.maestro/triggers.yaml) | Validation, create, toggle, edit, copy and delete |
| [Remotes](../.maestro/remotes.yaml) | Properties, rename and drawer pinning |

To rerun the five flows independently, first build a native-enabled OSS debug
APK and provision the disposable emulator described above.

```bash
apks=(app/build/outputs/apk/oss/debug/*-oss-x86_64-debug.apk)
[[ ${#apks[@]} == 1 && -f "${apks[0]}" ]] && SMOKE_APK="${apks[0]}" bash .maestro/run.sh
```

Inspect `build/maestro/` for local captures, host checks and crash or ANR evidence.
Keep screenshots, logs and user data out of Git. Remove private details before sharing.

## Reporting results

Name the tested source commit, command, device and any cached, skipped, failed
or blocked steps. If full mode fails preflight, run available checks separately
and report their scope. A successful quick run cannot stand in for the missing steps.

Signed release verification, connected [Macrobenchmarks](benchmark.md), manual
TalkBack and translation review, and real provider failure tests require separate
evidence. See the [acceptance checks](../TODO.md).
