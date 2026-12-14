# Round Sync

Round Sync packages rclone as an Android native executable. Review the app and its native build together when changing process execution, toolchains, or platform support.

## Working on changes

- Keep compatibility with the supported Android versions and both app flavors. Treat changes to the target SDK, NDK, ABI list, and rclone version as separate migrations when they introduce behavior changes.
- Review dependency changes against their release notes and compatibility tables. Keep the Gradle wrapper scripts, JAR, distribution URL, and checksum in sync.
- Before merging, ask a separate review agent to check behavioral regressions and failure paths. For build or dependency changes, ask a second agent to check compatibility and whether the claimed validation actually ran. Keep agent suggestions advisory and resolve findings against the code or test evidence.
- Run the Android validation workflow. It builds the OSS debug APK, runs Android lint and unit tests, and exercises packaged rclone on an emulator. Report separately which checks ran and which remain pending.
