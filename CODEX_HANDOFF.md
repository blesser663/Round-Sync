# Working on Round Sync

Use `master` as the baseline and short-lived feature branches for changes. Fetch
`master`, inspect the working tree and read
[the current checkpoint](PROJECT_STATE.md) before deciding what still needs work.
Newer commits or a run on a different source tree may supersede that evidence.

| Question | Where to look |
| --- | --- |
| What is the goal? | [Modernization direction](MODERNIZATION.md) |
| What should be evaluated next? | [Priorities and acceptance checks](TODO.md) |
| What owns this behavior? | [Architecture](docs/architecture-migration.md) and [Android boundaries](docs/android-boundaries.md) |
| How should I validate it? | [Local testing](docs/testing.md) and [project instructions](AGENTS.md) |
| What happened during earlier sessions? | [Historical reports, audits and preserved work](OVERNIGHT_REPORT.md) |

## Working agreement

- Start from the owner's requested outcome. Check for existing coverage or a
  completed fix before opening a task. Keep a reproduction or a before/after
  comparison for changes users can see.
- Keep unrelated work intact, including private `.tmp-mockups/`, local branches
  and worktrees. The old `wave3/safdav-verify` branch contains superseded work.
  Its fixes were integrated separately. Do not merge that branch as a shortcut.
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
