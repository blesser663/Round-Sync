# Round Sync roadmap

## 1. Verify the integrated transfer on a device

Start with [the checkpoint](PROJECT_STATE.md). Run the
[full local gate](docs/testing.md) on the candidate with Maestro and a disposable
emulator. Resolve any failure on that build before preparing a release. Preserve
the distinction between checks that compile Android tests and those that run them.

Use a disposable profile, a test remote and synthetic files. Record the source
commit, flavor, Android version and display settings. Use one normal phone layout
and repeat the difficult steps in dark mode and a short window at large font size.

| Step | Exercise | Acceptance check |
| --- | --- | --- |
| Set up | Complete onboarding, add a remote and pin it. Reopen the drawer after rotation. | The selected remote is still the intended one. Settings and About remain reachable. |
| Find a file | Search a large folder with two similarly named files. Clear a no-results query, open a row menu, enter a folder and go back. | The menu acts on the right file. Back restores the expected directory and scroll position. |
| Choose the direction | Use two test remotes. Place a file in the source and a different file in the intended destination. Choose **Copy local to remote** and explicitly select the remote and folder. | Before starting, identify the remote, both paths, the overwrite risk and which file must remain. Stop if the selection is unclear. |
| Verify the copy | Save, reopen the task and check its direction. Use **Start Task**, read the review and choose **Start transfer**. Check the destination and Logs. | The new file matches the source, both originals remain, the other remote is unchanged and the result can be associated with this run. |
| Interrupt approval | [Change a task or filter before launch](docs/testing.md#manual-transfer-review). Repeat with an imported test configuration using the same IDs. | No stale operation or follow-up starts. Review again waits for a new confirmation. |
| Check SFTP | Compare a folder under the login home with one under the filesystem root. | The user can tell which base will be used. An ambiguous older path requires reselection. |
| Recover | Filter Logs to no matches, then clear filters. Separately try an unavailable test remote and restore access. | Logs recover without losing controls. A failed transfer is distinguishable from success and the user can retry deliberately. |
| Schedule | Only after verifying the copy, create a trigger for that task, inspect the target and time, then disable it. | An edit keeps the intended target. A disabled trigger does not launch a new scheduled run. |

The [Maestro tasks flow](.maestro/tasks.yaml) and [host assertions](.maestro/run.sh)
already cover a successful fixture copy. Focus the manual review on comprehension,
destination-only files, failure recovery and accessibility. Record a short observation
for each failure, the expected outcome and a matching screenshot or test. Redact
paths, accounts and secrets. Start with the highest-impact reproducible issue.

## 2. Resolve remaining transfer risks

- Exercise an in-place change to the account behind the same remote name using
  two test endpoints. The approval checks the task and imports. A server change
  without an import can redirect a queued job. Evaluate invalidating reviews
  on explicit remote edits without storing credentials.
- Test process exit while WorkManager accepts the request. Check whether an
  outdated queued status needs reconciliation. Do not retry a job automatically
  when its outcome is unknown.
- Review whether Copy should become the default for new tasks. Keep saved
  directions intact. Decide empty weekday selection and repeated-hour scheduling
  independently of changes to transfers.

## 3. Close release and device gaps

- **Android storage and recovery.** Test a real DocumentsProvider, including API 23
  fallback, revoked grants, partial writes and a provider that renames a copy.
  Verify that errors are visible and existing documents survive. Exercise share and
  picker rotation with work pending. Check import cancellation and restart recovery
  with an isolated backup. See [storage contracts](docs/android-boundaries.md).
- **Accessibility.** Check TalkBack focus order during errors, long names, picker
  search, dialog actions and return from a modal. Review translated strings in
  context. Start with the [known fallback strings](PROJECT_STATE.md#product-gaps-found-in-the-source)
  in the transfer review. Check the SFTP reselection prompt with a legacy task.
  Automated semantics checks cover only part of this behavior.
- **Performance.** Run the [device benchmarks](docs/benchmark.md) on comparable
  builds. Capture startup, directory load, scrolling and memory. Investigate a
  repeatable difference using traces before changing the implementation.
- **Release preparation.** Run the [full local gate](docs/testing.md) on the
  candidate and record any skips. Verify signed, minified builds with the intended
  keystore, upgrade behavior and native startup on a 16 KB device. Review the
  packaged changelog and store screenshots against the candidate before publishing.

## Scope for subsequent changes

When a related problem is confirmed, cover it with a failing test first. Examples
include configuration recovery after process death, stale provider operations,
cancelled worker output and overlapping runs. Preserve legacy backup decoding,
existing grants and saved task identity. See the [ownership map](docs/architecture-migration.md)
and [earlier audit](OVERNIGHT_REPORT.md) for failure cases and existing tests.

Defer broad class splitting, removing the options toolbar or preference mirror,
dependency churn and additional visual redesign until a specific need is clear.
Keep platform and signing changes separate from UI work.
