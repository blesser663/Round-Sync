# Round Sync

Round Sync is an Android file manager powered by [rclone](https://rclone.org/). It lets you
browse, transfer, stream and serve files from cloud providers supported by rclone, as well as
local storage exposed through Android's Storage Access Framework.

This fork continues [Round Sync](https://github.com/newhinton/Round-Sync) on the default
[`master`](https://github.com/blesser663/Round-Sync/tree/master) branch.
To try the changes on Android 6.0 or newer, [build the OSS debug APK](#build). It installs
alongside the release app with its own settings and data.

## First transfer

**New tasks default to Sync local to remote.** Sync can delete files at the destination
that are missing from the source. For a first transfer, switch to **Copy local to remote**.
Copy keeps destination-only files but can overwrite a file with the same path.

1. Complete storage setup, add a remote and browse to a disposable destination folder.
2. Create a local test folder with one small file. Open **Tasks** and choose **Add a Task**.
3. Enter a title. Change the direction to **Copy local to remote**. Set **Local Path** to
   your test folder.
4. Under **Remote Storage Path**, select the intended remote from the dropdown. A new task
   starts with the first remote in the list, even if you just browsed another one. Use
   **Remote Path** to select the empty destination folder on that remote.
5. Save the task. Open **Task options → Start Task** to see **Review transfer**.
   Read the direction, source, destination and overwrite warning. Check any automatic
   follow-ups in the editor. For SFTP, `photos:trip` starts at the login home and
   `photos:/trip` at the filesystem root of a remote named `photos`.
6. Choose **Start transfer** to queue the job. Check **Logs**, open the copy and
   verify that the original and any destination-only files are still there.

### If a transfer does not start

- Choose **Edit task** to replace a missing filter or reselect an ambiguous SFTP folder.
- If the task, filter or imported configuration changed, use **Review again**.
  Check the updated settings and confirm explicitly. Reviewing alone queues nothing.
- If queuing fails, use **Try again** or reopen the review from Tasks. Check the
  destination before retrying a transfer that started and later failed.

The review applies to starts from **Tasks**. Shortcuts, triggers, follow-ups and
external automation can start saved tasks without this dialog. Avoid changing the
account behind a remote while work is pending. The review checks the saved remote
name and paths and cannot verify the identity of the server behind that name.

When upgrading, keep a separate copy of your original backup. Round Sync reads older
task backups. Older versions with strict importers may reject newly exported SFTP
tasks that specify how to interpret the remote root. If an older SFTP task asks you to
confirm its location, edit the task, select the intended remote folder again and save
before running it.

## Features

- Browse and manage cloud files with rclone backends.
- Encrypted remotes via rclone crypt.
- Streaming and serving over FTP, HTTP, WebDAV and DLNA.
- Storage Access Framework support for SD cards and USB devices.
- Background sync tasks, triggers and intent-based automation.
- Blue Material 3 interface with light and dark themes, adaptive navigation and searchable folder pickers.
- ARM, ARM64, x86 and x86_64 builds with a universal APK.

## Recent changes

The file explorer, drawer, task and trigger editors, sharing, logs and settings now
use Compose. You can clear a search that returns no files, recover from empty log
filters and keep the selected pinned remote when the drawer changes order. Task
and remote name edits refresh even when their IDs stay the same.

The app still runs a bundled rclone executable. Local tests cover migration and
backup recovery, process ownership and cancellation for both app flavors.
See [what has been tested](PROJECT_STATE.md) before trying a development build
with important data.

## Requirements

- JDK 17
- Android SDK platform 34 and build-tools 35.0.0
- Android NDK `25.2.9519653` (see `gradle.properties`)
- Go `1.24.13` (see `gradle.properties`) for building the native rclone executable

## Build

Clone the default branch and choose a build below.

```sh
git clone --branch master https://github.com/blesser663/Round-Sync.git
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

Validation runs locally. GitHub Actions is disabled for this repository.

```sh
# Incremental JVM, static analysis, Python and shell checks
tools/validate.sh quick

# Full gate including Android instrumentation and five Maestro flows
# Requires Maestro and exactly one disposable x86_64 emulator
tools/validate.sh full
```

**Use a disposable emulator for the full gate.** The tests change device settings
and overwrite test paths in shared storage. Read the [testing guide](docs/testing.md)
for prerequisites, focused checks and logs.

## Documentation

- [In-app changelog](app/src/main/assets/changelog.md)
- [Project status and current limitations](PROJECT_STATE.md)
- [Modernization goals](MODERNIZATION.md) and [next priorities](TODO.md)
- [Architecture](docs/architecture-migration.md) and [Android entry points](docs/android-boundaries.md)
- [Performance harness](docs/benchmark.md) and [sync reliability study](docs/sync-reliability.md)
- [Upstream Round Sync documentation](https://roundsync.com/)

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
