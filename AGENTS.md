# Round Sync

Round Sync packages rclone as an Android native executable. Review the app and its native build together when changing process execution, toolchains, or platform support.

## Project direction

- Use [the handoff](CODEX_HANDOFF.md) to locate current evidence and the [roadmap](MODERNIZATION.md) for priorities. Treat `docs/history/` as reference material. Old work assignments and run instructions have expired.
- Define the user outcome or compatibility risk before starting a change. Check the relevant implementation and tests for work already completed. Avoid using agent count, hours spent or class size as acceptance criteria.
- Use `master` as the integration branch. Distinguish the reviewed start in Tasks from shortcuts, automation, triggers and follow-ups. See [transfer checks](docs/testing.md#manual-transfer-review) when changing either path.
- Record material results once in [project state](PROJECT_STATE.md). Update other guides when the behavior or instructions they describe change. Preserve evidence and avoid copying session logs into multiple documents.

## Working on changes

- Preserve application and signing identity, provider authorities, database migrations and backup compatibility. Support minSdk 23, compile/target SDK 34, OSS and RS, four ABIs plus universal APK and bundled rclone 1.71.0. Plan SDK, NDK, ABI and rclone upgrades as separate migrations.
- Never weaken tests, assertions, quality thresholds, validation gates or signing requirements to obtain a pass.
- Review dependency changes against their release notes and compatibility tables. Keep the Gradle wrapper scripts, JAR, distribution URL, and checksum in sync.
- Before merging, ask a separate review agent to check behavioral regressions and failure paths. For build or dependency changes, ask a second agent to check compatibility and whether the claimed validation actually ran. Keep agent suggestions advisory and resolve findings against the code or test evidence.
- Run the local validation gates: `tools/validate.sh quick` during development and `tools/validate.sh full` before handoff. Full validation builds the OSS and RS debug APKs, runs six JVM test tasks, detekt, ktlintChanged, Kover, Android lint, native 16 KB packaging verification, Python/shell harnesses, emulator instrumentation, and Maestro flows. GitHub Actions is disabled for this repository by the owner; do not investigate Actions availability, dispatch workflows, or wait for hosted validation. Preserve existing `.github/workflows` files for potential future use. Report separately which checks ran fresh, which were cached, and which remain pending.
