# Round Sync

Round Sync packages rclone as an Android native executable. Review the app and its native build together when changing process execution, toolchains, or platform support.

## Working on changes

- Keep compatibility with the supported Android versions and both app flavors. Treat changes to the target SDK, NDK, ABI list, and rclone version as separate migrations when they introduce behavior changes.
- Review dependency changes against their release notes and compatibility tables. Keep the Gradle wrapper scripts, JAR, distribution URL, and checksum in sync.
- Before merging, ask a separate review agent to check behavioral regressions and failure paths. For build or dependency changes, ask a second agent to check compatibility and whether the claimed validation actually ran. Keep agent suggestions advisory and resolve findings against the code or test evidence.
- Run the local validation gates: `tools/validate.sh quick` during development and `tools/validate.sh full` before handoff. Full validation builds the OSS and RS debug APKs, runs six JVM test tasks, detekt, ktlintChanged, Kover, Android lint, native 16 KB packaging verification, Python/shell harnesses, emulator instrumentation, and Maestro flows. GitHub Actions is disabled for this repository by the owner; do not investigate Actions availability, dispatch workflows, or wait for hosted validation. Preserve existing `.github/workflows` files for potential future use. Report separately which checks ran fresh, which were cached, and which remain pending.
