# Round Sync historical reports

These records describe specific builds, experiments and past validation failures.
For current work, read the [checkpoint](PROJECT_STATE.md) and
[priorities](TODO.md). Earlier instructions about hosted runs and temporary
worktrees apply only to the sessions that produced the reports.

| Record | What to look up |
| --- | --- |
| [December 16–19 ledger](docs/history/2026-12-19-overnight.md) | Implementation history, validation runs and recovery decisions |
| [Audit remediation matrix](docs/history/2026-12-19-overnight.md#audit-remediation-matrix) | Audit findings A1–A6, B1–B4, C1–C5 and D1–D2, fixes and caveats |
| [December 20 handoff](docs/history/2026-12-20-handoff.md) | Checkpoints through `fb70b9bd`, original objectives, SAF findings and preserved branch inventory |
| [WebDAV reliability study](docs/sync-reliability.md) | Host fixtures, rclone measurements and failure cases |
| [Search measurements](docs/perf-search-s13.md) | Search indexing, JVM results and limitations |

The [pre-modernization tag](https://github.com/blesser663/Round-Sync/tree/pre-modernization-2026)
identifies the earlier baseline at `a58699ff`. The branch lists in these reports
are historical. Current development uses `master` and short-lived branches.

The [pre-review snapshot](https://github.com/blesser663/Round-Sync/tree/fb70b9bd601b9fcd57c9b9045dafdfa0cef5b991)
also preserves the previous versions of the roadmap, task list, architecture,
testing and status documents. For example, `git show fb70b9bd:TODO.md` reads the
old list with that commit available locally. No separate matrix file is required.

Keep this index historical. Record new evidence once in [PROJECT_STATE.md](PROJECT_STATE.md).
