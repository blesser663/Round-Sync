# Round Sync

Round Sync is an Android file manager powered by [rclone](https://rclone.org/). It lets you
browse, transfer, stream and serve files from cloud providers supported by rclone, as well as
local storage exposed through Android's Storage Access Framework.

This fork continues [Round Sync](https://github.com/newhinton/Round-Sync) on
[`modernization/2026`](https://github.com/blesser663/Round-Sync/tree/modernization/2026).
The default branch still contains the earlier code. To try the changes on Android 6.0 or
newer, [build the OSS debug APK](#build). It installs alongside the release app with its own
settings and data.

## First sync

1. Open Round Sync and complete the storage setup.
2. Add a remote or import a copy of your rclone configuration. Open the remote and check that
   you can browse its folders.
3. In **Tasks**, create a copy task using a small test folder and an empty destination.
   Run it manually and check the destination before adding a trigger.

Use **Copy** to keep extra files at the destination. Matching files can still be overwritten. **Sync** can delete destination files
that are absent from the source. Check the direction before scheduling it.

## What changed in `modernization/2026`

### Build and toolchain
- Gradle 8.13, Android Gradle Plugin 8.9.3, Kotlin 2.0.21 with the Compose compiler plugin.
- Compose BOM 2024.06.00 and Material 3. WorkManager 2.9.0 retained for minSdk 23 and
  compile/targetSdk 34 compatibility.
- Gradle dependency verification metadata (`gradle/verification-metadata.xml`) pins checksums for
  the dependency graph.
- App identity, signing configuration, provider authorities, SQLite database and backup formats,
  minSdk 23, compile/targetSdk 34, `rs`/`oss` flavors, four ABIs and the universal APK are preserved.

### Architecture and data safety
- Dedicated modules for process execution (`:core:process`), persistence (`:core:data`), the design
  system (`:core:designsystem`), the explorer domain (`:feature:explorer`) and benchmarks
  (`:benchmark`), plus convention plugins for shared Android configuration.
- Application composition root with constructor injection. The rclone integration is split into process,
  configuration, remote and filesystem collaborators.
- Regression coverage for database migrations, backup/restore, trigger scheduling, file-open
  handling, directory organization and process execution.

### Structured concurrency and state
- Lifecycle-owned coroutine scopes replace raw background threads and static executors in process
  execution, pipe transfers, OAuth/interactive helpers, logging, rclone RCD monitoring and update
  downloads.
- Task, trigger, filter and directory state are driven through immutable UI state, `StateFlow` and
  explicit events/effects owned by ViewModels.

### UI modernization
- Shared Material 3 design-system theme with dynamic colors, spacing, top app bar and section card
  components.
- Compose Material 3 implementations for library credits, the filter editor, About, changelog and
  contributors screens. Obsolete XML layouts, adapters and helper classes were removed.
- Remaining XML/AppCompat screens, preferences and adaptive/accessibility work are tracked in
  [`MODERNIZATION.md`](MODERNIZATION.md).

### Quality and performance gates
- Detekt, changed-file ktlint, Kover coverage verification and Android lint are wired into Gradle
  and CI.
- Android validation runs unit tests, static analysis, lint and debug packaging, and runs an
  emulator smoke test when KVM is available. Maestro UI smoke tests run in a dedicated workflow.
- Macrobenchmark startup/scrolling tests and a packaged baseline profile are included. See
  [`docs/benchmark.md`](docs/benchmark.md) for build and device-run commands.
- Instrumentation tests, 16 KB page-size validation and device benchmark measurements require a
  KVM-enabled runner or physical device and are not claimed until they actually run.

## Features

- Browse and manage cloud files with rclone backends.
- Encrypted remotes via rclone crypt.
- Streaming and serving over FTP, HTTP, WebDAV and DLNA.
- Storage Access Framework support for SD cards and USB devices.
- Background sync tasks, triggers and intent-based automation.
- Material 3 interface with dark theme and dynamic colors.
- ARM, ARM64, x86 and x86_64 builds with a universal APK.

## Requirements

- JDK 17
- Android SDK platform 34 and build-tools 35.0.0
- Android NDK `25.2.9519653` (see `gradle.properties`)
- Go `1.24.13` (see `gradle.properties`) for building the native rclone executable

## Build

From a fresh checkout, select the development branch before building.

```sh
git clone --branch modernization/2026 https://github.com/blesser663/Round-Sync.git
cd Round-Sync
```

```sh
# OSS debug APK (all ABIs plus universal APK)
./gradlew :app:assembleOssDebug

# RS release APK (requires the release keystore configured in app/build.gradle)
./gradlew :app:assembleRsRelease
```

The debug APKs are in `app/build/outputs/apk/oss/debug/`. Choose the universal APK if
you are unsure of your device architecture. Most recent Android phones use `arm64-v8a`.

Native rclone binaries are built by the `:rclone` module during full builds. To skip native
rebuilding while working on JVM-only checks, add `-x :rclone:buildAll`.

## Testing and quality checks

```sh
# JVM unit tests and coverage gate
./gradlew :core:process:testDebugUnitTest :app:testOssDebugUnitTest :app:testRsDebugUnitTest \
  :app:koverVerifyOssDebug -x :rclone:buildAll

# Static analysis, style and lint
./gradlew detekt ktlintChanged :app:lintOssDebug :app:lintRsDebug -x :rclone:buildAll
```

For changed-file style checks, set `KTLINT_BASE` to the base commit when it differs from `HEAD~1`.
See [`.github/workflows/lint.yml`](.github/workflows/lint.yml),
[`.github/workflows/maestro.yml`](.github/workflows/maestro.yml) and
[`docs/android-boundaries.md`](docs/android-boundaries.md) for CI and Android entry points.

### Device tests

Run `./gradlew :app:connectedOssDebugAndroidTest` with an Android test device connected.
The [Maestro workflow](.github/workflows/maestro.yml) uses a fresh Android 14 emulator,
pre-grants permissions and checks onboarding, local storage, the empty task list, restart and About.
Each run uploads a video, screenshots, logs and a JUnit report.

## Documentation

- [Round Sync documentation](https://roundsync.com/)
- [Modernization checklist and evidence](MODERNIZATION.md)
- [Performance harness](docs/benchmark.md)
- [Android entry points](docs/android-boundaries.md)

## Credits and libraries

- [rclone](https://github.com/rclone/rclone) — native sync engine.
- [AndroidX / Jetpack Compose / Material 3](https://developer.android.com/jetpack/androidx).
- [Glide](https://github.com/bumptech/glide) — image loading.
- [MarkdownJ](https://github.com/myabc/markdownj) — Markdown rendering.
- [Toasty](https://github.com/GrenderG/Toasty) — toast notifications.
- [Floating Action Button SpeedDial](https://github.com/leinardi/FloatingActionButtonSpeedDial).
- [RecyclerView Animators](https://github.com/wasabeef/recyclerview-animators).
- Icons from [Flaticon](https://www.flaticon.com), courtesy of
  [Smashicons](https://www.flaticon.com/authors/smashicons) and
  [Freepik](https://www.flaticon.com/authors/freepik).

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md) for bug reports, translations and pull requests.

## Security

Please report security issues according to [SECURITY.md](SECURITY.md).

## License

Round Sync is licensed under the [GNU GPLv3](LICENSE). Additional attribution for the original
rcloneExplorer project is in [LICENSE_rcloneExplorer-1.7.4](LICENSE_rcloneExplorer-1.7.4).

This is a fork of RCX by x0b, which is itself a fork of rcloneExplorer by Patryk Kaczmarkiewicz.
If you distribute a modified version, please use a different name, icon and package id and keep
proper attribution to avoid user confusion.
