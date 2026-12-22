# Working on Round Sync

Use `master` as the baseline and short-lived feature branches for changes. Fetch
`master`, inspect the working tree and read
[the current checkpoint](PROJECT_STATE.md) before deciding what still needs work.
The manual transfer safeguards are implemented. Check the [device checklist](TODO.md)
before starting more work on the review dialog.

| Question | Where to look |
| --- | --- |
| What is the goal? | [Modernization direction](MODERNIZATION.md) |
| What should be evaluated next? | [Priorities and acceptance checks](TODO.md) |
| How is a manual transfer approved? | [Execution path](docs/architecture-migration.md#trace-a-saved-task) and [regression checks](docs/testing.md#manual-transfer-review) |
| What owns this behavior? | [Architecture](docs/architecture-migration.md) and [Android boundaries](docs/android-boundaries.md) |
| How should I validate it? | [Local testing](docs/testing.md) and [project instructions](AGENTS.md) |
| What happened during earlier sessions? | [Historical reports, audits and preserved work](OVERNIGHT_REPORT.md) |

## Working agreement

- Start from the owner's requested outcome. Check for existing coverage or a
  completed fix before opening a task. Keep a reproduction or a before/after
  comparison for changes users can see.
- Keep unrelated work intact, including private `.tmp-mockups/`, local branches
  and worktrees. The [old branch inventory](OVERNIGHT_REPORT.md) is historical.
  Use `git ls-remote --symref origin HEAD 'refs/heads/*'` for the live branch list.
- Use the local gates and independent review in [AGENTS.md](AGENTS.md).
  GitHub Actions is disabled. Leave the workflows intact.
- When publication is requested, push reviewed changes fast-forward to the
  short-lived feature branch on `origin` and verify the remote SHA. Never force-push
  or publish work-in-progress branches. Merging to `master` or publishing a release
  requires explicit owner approval. Keep credentials, signing material and
  generated files private.

## Handing off

Record a material change in [PROJECT_STATE.md](PROJECT_STATE.md) once. Include the
tested source commit, observable result, checks actually run and any blockers.
Update [TODO.md](TODO.md) only when priorities or open work change. Use Git history
for the list of commits. The historical reports are reference material.

Finish when the requested outcome has been checked or a concrete limitation has
been recorded. A remaining time allowance is not a reason to start another workstream.
