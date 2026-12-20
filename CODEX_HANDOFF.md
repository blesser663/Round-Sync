# Round Sync Handoff — `modernization/2026`

Date: 2026-12-20 (continued modernization session update; historical 2026-12-18/17/16 handoff
details retained below where still applicable)
Repository: `https://github.com/blesser663/Round-Sync.git`
Branch: `modernization/2026` (single remote development branch; never merge to `master` without
explicit approval; never force-push; do not create remote WIP branches)
Baseline `master`: `a58699ff`

This document is the authoritative handoff for an external engineer. It is self-contained:
all durable decisions and exact incomplete findings are recorded here and in the tracked
documents `PROJECT_STATE.md`, `TODO.md`, `MODERNIZATION.md`,
`docs/architecture-migration.md`, and `docs/testing.md`. Reports and logs under
`/tmp/opencode` are ephemeral; the git refs described below are durable in this repository.

## 2026-12-20 Wave14 checkpoint (current)

The integrated wave14 source is `f4f28338` (amended for ktlint; unpushed at the time of
writing) on top of the published `origin modernization/2026` checkpoint `2d09373a`. Wave14
commits: `13a7dd7c` log filtered-empty focus/layout fix; `eb689ad8` shell pinned-remote and
shortcut refresh coordinator; `365614e6` explorer overlay state extraction plus shared
directory content snapshots and search-index identity guard; `78146cbd` `SyncWorker` output
stream coordination extraction (`SyncOutputCoordinator`); `101406ad` Material 3 dialog
accessibility/adaptive refinement; `9f92b779` remote folder picker search wired to the host
top app bar; `f4f28338` thread-safe explorer test command snapshots.

- **User-visible:** Filtering logs to empty no longer crashes when the keyboard hides/focus
  idles; the empty state offers Clear filters, remains reachable in compact large-font
  layouts, and has normal-height vertical spacing. Remote folder picker search now uses the
  host top app bar with clear, filtered-empty Clear search, back-collapse, IME Search and
  restoration behavior. Delete/rename/hidden-remotes, thumbnail-size, and filter-delete
  dialogs use shared Material 3 dialog chrome with destructive error color, wrapped/scrolled
  content, 48dp actions, and invalid-input error semantics. Light/dark/compact screenshots
  were recaptured for shell, logs, explorer, settings and about.
- **Architecture:** `ShellPinnedRemoteCoordinator` owns pinned-remote/shortcut refresh in
  `MainActivity`; `ExplorerOverlayState` owns menu/FAB overlay tokens; `ExplorerDirectoryStore`
  shares one invalidated content snapshot per revision and `ExplorerSearchController` reuses
  search indexes only for matching revision, locale and list identity; `SyncOutputCoordinator`
  owns SyncWorker output parsing, stale-generation destruction, notification/progress and
  cancellation/read-failure mapping; `RoundSyncDialogButton` gains additive `enabled`/
  `contentColor` support.
- **Review:** all five wave14 implementation slices received independent read-only review:
  **mergeable**, no P1/P2/P3 findings. Advisories only (for example direct disabled-button
  color assertions, picker empty-folder copy, broader coordinator cancellation paths, and
  token-monotonicity/snapshot-invalidation test breadth). The integrated tree also syncs a
  pre-existing test command-list race in `FileExplorerFragmentLifecycleTest` without weakening
  assertions.
- **Validation evidence:** fresh targeted OSS+RS log suites (`LogScreenSemanticsTest`,
  `AdaptiveLayoutRegressionTest`, `Wave8LogUiTest`, `LogScreenTest`) passed 42 tests (0
  failures); a fresh full OSS app unit run (2,167 tests) passed the log suites and exposed only
  the fixed command-list race. Slice validation in isolated worktrees: shell pinned/restoration
  tests (5+23 tests) plus full OSS 309 suites/2,175 tests; explorer directory/overlay/search/
  fragment lifecycle tests; RCD coordinator/worker tests (24 targeted tests); visual dialog
  regression + remote dialogs (OSS+RS); picker full OSS 2,176 tests plus targeted RS tests; all
  slices ran detekt and ktlintChanged. Fresh `tools/validate.sh quick` on the integrated tree passed
  all steps (`build/local-validation/20261220T185657Z/`, jvm-static-incremental 695s / 11m34s;
  all six incremental JVM test tasks plus detekt/ktlintChanged and shell/Python/scope/Maestro
  host checks). Device validation on OSS x86_64 debug APK: Maestro `log-filter-check` and
  `log-clear-check` passed with no crash; after screenshots captured 37 PNGs under
  `/tmp/opencode/w13/shots-after/{light,dark,compact}/screenshots/` (copied to
  `build/w13-shots-after/`; baseline `/tmp/opencode/w13/shots-baseline/`). Cold start after 10
  quiet runs: min 1137ms, median 1372.0ms, max 1421ms, versus baseline 8 runs min 1107ms,
  median 1328.5ms, max 1368ms (+43.5ms/+3.3% median; an earlier 8-run after sample had median
  1404.5ms with one 1922ms outlier). Final full validation: pending final handoff run recorded below.

## 2026-12-20 Wave13 checkpoint (prior published)

The published checkpoint on `origin modernization/2026` is `2d09373a` (verified local/remote
SHA), following the starting-tree `61d8f860` (fresh full `full4` passed all 17 steps including
five Maestro flows; logs `build/local-validation/20261220T152934Z/`). Wave13 commits:
`e617498a` explorer search feedback/empty actions; `0c09e2ed` explorer interaction regression
tests + stale scroll-restore blocking; `0137bb33` log clear-filters action; `c9402fea` sharing
modal focus/accessibility + stale UI caches; `62c6dda7` + `564e9de3` provider query/catalog
coordination extraction from `VirtualContentProvider` + disabled-query coverage; `2d09373a`
integration fixes and deterministic Robolectric assertions.

- **User-visible:** Explorer search now reports query-aware title/count and offers clear-search
  actions in filtered-empty states; back-navigation/refresh restores anchored scroll position
  without stale-token jumps; per-row menus/breadcrumbs/long-filename scroll behavior covered by
  interaction regression tests. Empty log results offer Clear filters (resets query and
  severity filter) with a wrapped/scrollable compact large-font layout. Sharing failure overlays
  block underlying interactions and clear existing descendant/accessibility focus while keeping
  overlay actions reachable; stale task filter options/trigger editor labels no longer stick.
- **Architecture:** `VirtualContentProvider` delegates query projections/catalog refresh to
  `ProviderQueryCoordinator`/`ProviderCatalogRefresher`/`ProviderProjections`; mutation still
  remains in `ProviderDocumentOperations` for a later slice.
- **Review:** independent reviewer verdict **mergeable**, no P1/P2 findings; one P3 note that
  filtered log empty state sits below the controls instead of vertically centered in normal
  height (compact reachability is intentional; follow-up can center without dynamic ancestor
  scroll modifiers). No Gradle/emulator in that read-only review.
- **Validation evidence:** fresh `tools/validate.sh quick` on `2d09373a` passed all steps
  (`build/local-validation/w13-quick`, jvm-static-incremental 466s; shell/Python/scope/Maestro
  host checks passed). A real-device Maestro screenshot run on the integrated APK exposed a
  focus-target crash after filtering logs to empty; fixed by avoiding dynamic scroll modifiers
  on the log ancestor (static controls + centered/scrollable empty-state `LazyColumn`), pending
  retest/integration. Final full validation, after screenshots and cold-start numbers are
  recorded in the final handoff section below.

**Prior 2026-12-20 checkpoint:** published source `e5271092` (tree `b0804aa4bc672c3f01198ddcc541b2dbcb13f125`).
`ed6df23e` removes the duplicate hidden drawer and keeps the AppCompat options toolbar.
Compose now exposes the automation IDs. Pinned destinations survive reordering and recreation
by remote name, stale taps are ignored, and the footer scrolls when space is constrained.
`e5271092` addresses the task filter, remote alias, trigger picker and log title advisories
below. The trigger editor takes an immutable snapshot at load. It does not subscribe to external edits.

Local `tools/validate.sh quick` passed on this source tree. All six JVM tasks executed
(2,116 tests per flavor plus 49 data, 72 process, 37 explorer and 295 SAF/DAV, zero failures,
errors or skips). Detekt, ktlintChanged, shell and Python checks passed. The incremental
Gradle run had 69 executed, 21 cached and 121 up-to-date tasks. Independent review found
no outstanding blockers. The full gate stopped at preflight without Maestro or an emulator.
Run `tools/validate.sh full` on an equipped host before merging. The December 19 full result
covers the previous tree only. GitHub Actions remains disabled.

**Prior handoff status (2026-12-19 continued modernization session, 18:37:30Z–2026-12-20T04:37:30Z
deadline; supersedes all below):** final source/test tree `2a12f0d7`
(`Refresh task titles and wrap list text in modernized rows`) follows the reviewed slice
merges on `modernization/2026`: shell chrome `ae99f148`, sharing `2555b823`, performance
`ccc6962d`, adaptive `e17cb225`, plus baseline repair `4b89c09b` and test-flake fix
`6790a186`. Fresh `tools/validate.sh quick` passed after each integration (`quick13`–`quick17`;
`quick13` on `4b89c09b`, `quick14` on `ae99f148`, `quick15` on `2555b823`, `quick16` on
`ccc6962d`, `quick17` on `e17cb225`; app OSS/RS 302 suites / 2,104 tests each at `quick17`).
The first full run `full1` on `e17cb225` passed base checks and failed only `jvm-tests-fresh`
on a `DirectoryViewModelListingTest` `Dispatchers.Main` reset race (1 of 2,104 OSS tests;
later steps not run); test-only `6790a186` fixes the cleanup and passed 5 repeated targeted
fresh runs plus detekt/ktlintChanged and independent review. Fresh `full2` on `6790a186`
passed every non-Maestro gate but failed Maestro `tasks`/`triggers` due to two real UI
regressions: `TaskListScreen` cached `filteredTasks` keyed on `state.tasks`/`remoteFilterId`
even though `Task` data-class equality only compares `id`, so same-id edited tasks kept stale
titles, and modernized Task/Trigger/Log row titles were truncated with `maxLines = 1`.
Commit `2a12f0d7` keys the cache on `state.revision`, wraps long titles/targets instead of
truncating, and adds same-id refresh + large-font wrapping regression tests; targeted tests
and detekt/ktlintChanged passed, and independent review found it mergeable with only
non-blocking Low advisories. Fresh full `full3` on `2a12f0d7` passed all 17 steps in 2,457s
(`build/local-validation/full3`): six fresh JVM tasks (app OSS/RS 302 suites / 2,108 tests
each; `:core:data` 8/49, `:core:process` 5/72, `:feature:explorer` 5/37, `:safdav` 4/295; 0
failures/errors/skipped), detekt/ktlintChanged, Kover OSS/RS verify, lint OSS/RS, both debug
APKs, AndroidTest/benchmark assemblies, native build/reassembly, strict 16 KB verification
for all four ABIs + universal in both flavors, OSS/RS instrumentation (27 reported each,
16 KB startup test skipped on the 4 KB emulator image), all five Maestro flows (`smoke`,
`local-files`, `tasks`, `triggers`, `remotes`), Python (35), validation-scope (19) and
Maestro host-check (17) tests. Source/test tree `2a12f0d7` was pushed fast-forward to
`origin modernization/2026` and local/remote SHA/tree verified (`2a12f0d7…`, tree
`34f67ce7…`); docs-only handoff commit follows. Post-change screenshots are
`/tmp/opencode/s13/post-shots/{s13-main,s13-search,s13-trigger-time}.png`. All four slices
were independently reviewed with P1/P2 findings fixed and re-reviewed before merge; no open
P1/P2 findings remain (remaining Low/P3 advisories are recorded in section D). GitHub Actions
remains permanently disabled; local validation is authoritative and `.github/workflows` is
untouched. No force-push, `master` merge, branch/worktree deletion, credentials, private
assets, dependency/wrapper/SDK/ABI/flavor/rclone/signing/identity/schema changes occurred;
preserved worktrees and `.tmp-mockups/` remain untouched.

**Prior handoff status (2026-12-18 owner-requested push-and-stop ~10:10 UTC):**
final code/script tree `d4d19888` (`Assert keep-saved onboarding action does not write again`)
is committed on `modernization/2026` and pushed fast-forward to `origin modernization/2026`;
this docs-only handoff commit follows. Commits added above `3faf29d0`: `4256acd2` compact time
dialog tap-outside dismissal/header pinning + banner FlowRow + dialog bounds/callback test +
lint warning removal; `04c89f6b` keep-saved after failed upgrade reset test; `8eea99eb`
`tools/validate.sh` with reviewed failure-propagation/preflight fixes; `d4d19888` updateAttempts
assertion. GitHub Actions is permanently disabled by owner decision (section I): do not
investigate, dispatch, or wait for hosted runs; existing workflows are preserved and local
validation via `tools/validate.sh` is authoritative. Fresh full local validation passed on the
earlier `b1ab02d3` tree (section H); `tools/validate.sh quick` passed on the initial script
version, and a final `tools/validate.sh full` on `d4d19888` started at 10:06 UTC passed its base
steps (preflight, shell-syntax, git-diff-check, python-tools-tests, validation-scope-tests,
maestro-host-checks) before being terminated at the owner's push-now request during
`jvm-tests-fresh`. **Full validation of `d4d19888` remains pending** and must be run before
further development/merge; the final `d4d19888` write-count test assertion is also not yet
confirmed by a completed run. Independent review confirmed no P1/P2 after `8eea99eb`; P3
advisories only. No background jobs remain; full-validation process group was terminated
(exit 143). `.tmp-mockups/`, preserved branches/worktrees, compatibility, signing, and data
untouched. Never merge to `master`, force-push, rewrite published history, publish WIP
branches, commit credentials/private assets, or weaken tests/thresholds/signing.

**Prior handoff status (2026-12-18 continued session on `b1ab02d3`, historical):**
 final code tree `b1ab02d3` (`Test trigger scheduling
failure retry without duplication`) is pushed fast-forward to `origin modernization/2026`
(remote SHA `b1ab02d3385eca043e4d3005042054d1fdb3ce35`, verified at `2026-12-18T09:31:33Z`;
docs-only handoff commit follows). Over `ac0d6f63` this session added explorer move destination
failure recovery (`978f62c5`, `b4b5ee91`), trigger save staying active through scheduling
(`bdb62f33`, `b1ab02d3`), onboarding update persistence with Retry/Keep saved failure recovery
(`564eff30`, `59e2124d`), compact trigger time picker / IME-safe full-screen dialog
(`c30fe233`, `a2604c2f`), and pull-to-refresh idle/active semantics (`930cf223`, `c8eda0ff`).
All local gates were rerun fresh on `b1ab02d3` after the final test-only commit (six JVM tasks,
detekt, ktlintChanged, Kover OSS/RS, lint OSS/RS, both debug builds, AndroidTest/benchmark
assemblies, native build + strict 16 KB verification, Python/shell checks, instrumentation
OSS/RS, five Maestro flows) and passed; see section H and `OVERNIGHT_REPORT.md`. Independent
review of the final follow-up fixes reported no P1/P2 (P3 advisories only). Hosted CI for
`a2604c2f`/`b1ab02d3` produced 0 runs/check-runs and manual dispatch returned HTTP 422
"Actions has been disabled for this repository", so **hosted validation of the final tree is
pending/unavailable**; latest hosted runs remain on `1355e8d1` (Android validation `50187778824`
failure, Maestro `50187778934` success). All agents completed; no background repository-modifying
jobs. Worktree clean at `b1ab02d3` before the docs commit (only docs local until pushed);
`.tmp-mockups/`, preserved branches/worktrees, compatibility, signing, and data untouched.
Never merge to `master`, force-push, rewrite published history, publish WIP branches, commit
credentials/private assets, or weaken tests/thresholds/signing.

**Prior handoff status (2026-12-18 06:50Z session, historical):** final code tree
`ff91b4ef` (`Restore editor card insets and hide resting refresh indicator`) is pushed
fast-forward to `origin modernization/2026` (remote SHA
`ff91b4ef1b8759146734ce7cdb208965f09b4f9c`, verified at `2026-12-18T03:15:09Z`; docs-only
handoff commit follows). Scope was frozen after `cab352f3`; Wave 7 modernization/decomposition,
Blue Material 3 shell/explorer/editor work, Robolectric isolation and animation-policy fixes,
malformed startup-marker recovery, and the two final visual fixes landed since `9ffa47a7`/
`7f03bb04`. All final local gates were run fresh on `ff91b4ef` (six JVM tasks, detekt,
ktlintChanged, Kover OSS/RS, lint OSS/RS, both debug builds, AndroidTest/benchmark assemblies,
native build + strict 16 KB verification, Python/shell harness tests, instrumentation OSS/RS,
five Maestro flows, visual matrix) and passed; see section H and `OVERNIGHT_REPORT.md`.
Hosted CI for `cab352f3`/`ff91b4ef` did not run (GitHub Actions dispatch returned HTTP 422
"Actions has been disabled for this repository", no runs created for the SHAs), so **hosted
validation of the final tree is pending/unavailable**; latest observed runs on `1355e8d1` were
Android validation `50187778824` failure and Maestro `50187778934` success, with the JVM
assertions/timeout addressed by later local commits. All implementation/review agents
completed; no background repository-modifying jobs. Main worktree clean at `ff91b4ef`; only
the docs commit is local until pushed. `.tmp-mockups/` untouched/uncommitted. Never merge to
`master`, force-push, rewrite published history, publish WIP branches, commit
credentials/private assets, or weaken tests/thresholds/signing.

**Previous handoff status (2026-12-17, historical):** overnight session integrated audit
remediations A1–A6, B1–B4, C1–C5, D1–D2 and substantial modernization on
`modernization/2026` above published baseline `4e089f05`; code tree at that documentation
update was `7f03bb04` (fixing both hosted failures from published checkpoint
`1fbcb777`/`d31e6396`: the JVM reader-thread race in `733d910b` and the Maestro onboarding
resource-ID regression in `fbea8a45`, plus detekt helper-placement fixup `7f03bb04`;
docs-only checkpoint `a96c7daf` published; CI-hardening commit `57695868` lowers the
self-hosted 7000–11999 MiB Gradle heap to 2560m after a hosted Gradle-daemon failure, and
hosted Android validation `49978899648`, Maestro `49978899616`, and dependency verification
`49978899658` all passed on `57695868`; a docs-only commit records those results).

---

## A. Repository state

### 2026-12-19 continued modernization session (`2a12f0d7`; supersedes below)

- Main worktree `/var/home/localhost/Documents/Round-Sync`, branch `modernization/2026`,
  final source/test tree `2a12f0d7` (task-title refresh + row-wrapping fix on top of
  `6790a186` and `e17cb225`), pushed fast-forward to `origin modernization/2026` (local and
  remote SHA `2a12f0d70019254bcd83808580b8e6e15728c880`, tree
  `34f67ce71a49e003569a06b0d8c948d2be3214e3` verified); docs-only handoff commit follows.
  Session start `2026-12-19T18:37:30Z`, deadline `2026-12-20T04:37:30Z`. Prior baseline
  repair `4b89c09b` was pushed fast-forward from `5288bf17`.
- Integrated commits: shell/explorer `2324b9c0`, `d593729c`, `ae99f148`; sharing
  `e70b5652`, `35f984e2`, `602d788c` merged as `2555b823`; performance `7fdd232d`,
  `ce63f75c`, `e9ef5497` merged as `ccc6962d`; adaptive `1c605230`, `f039f95b` merged as
  `e17cb225`; test flake fix `6790a186`; task-title/row-wrap fix `2a12f0d7`.
- Local worktrees `s13/shell-compose-chrome` (`ae99f148`), `s13/sharing-ux` (`602d788c`),
  `s13/perf-search` (`e9ef5497`), `s13/adaptive-ux` (`f039f95b`) remain preserved under
  `/var/home/localhost/Documents/Round-Sync-worktrees/s13/`; no branches deleted.
- Contracts preserved: no dependency/Gradle-wrapper/SDK/ABI/flavor/rclone/signing/app
  identity/schema/workflow-file changes; `.github/workflows` untouched; `master` untouched;
  fast-forward/slice-merge integration only; no remote WIP branches.

### 2026-12-18 owner-requested stop final state (`d4d19888`; historical)

- Main worktree `/var/home/localhost/Documents/Round-Sync`, branch `modernization/2026`,
  final code/script tree `d4d19888`; `4256acd2`, `04c89f6b`, `8eea99eb`, `d4d19888` are local
  commits pushed fast-forward to `origin modernization/2026`; docs-only handoff commit follows.
- `tools/validate.sh` added (quick/full modes, fail-fast logs + summary table, sequential/flock
  Gradle, memory-conscious per-flavor native reassembly); `AGENTS.md` and handoff/testing docs
  record the permanent Actions-disabled/local-validation policy. Validation status: full
  local gates passed on earlier `b1ab02d3`; quick passed on initial script; final full run on
  `d4d19888` interrupted at owner request during `jvm-tests-fresh` after base steps passed;
  full validation of `d4d19888` pending. Contracts/branches/worktrees/`.tmp-mockups/` preserved;
  no dependency/Gradle-wrapper/SDK/ABI/signing/flavor/schema/workflow-file changes.

### 2026-12-18 continued session final state (`b1ab02d3`; historical)

- Main worktree `/var/home/localhost/Documents/Round-Sync`, branch `modernization/2026`,
  final code tree `b1ab02d3`; `origin modernization/2026` =
  `b1ab02d3385eca043e4d3005042054d1fdb3ce35` after fast-forward push at
  `2026-12-18T09:31:33Z` (docs-only handoff commit follows).
- Session commits since `ac0d6f63`: `930cf223`, `c8eda0ff`, `978f62c5`, `b4b5ee91`, `bdb62f33`,
  `c30fe233`, `564eff30`, `59e2124d`, `a2604c2f`, `b1ab02d3` (see `OVERNIGHT_REPORT.md` for
  assignment/review details). Changes cover explorer move destination failure recovery, trigger
  save lifecycle/scheduling-failure retry, onboarding update-preference persistence and
  Retry/Keep-saved recovery, compact trigger time picker + IME-safe full-screen dialog, and
  pull-to-refresh idle/active semantics.
- Fresh local validation on `b1ab02d3` is in section H; hosted validation remains
  pending/unavailable (section I). Contracts/branches/worktrees/`.tmp-mockups/` preserved; no
  dependency/Gradle-wrapper/SDK/ABI/signing/flavor/schema changes.

### 2026-12-18 prior session final state (`ff91b4ef`; historical)

- Main worktree: `/var/home/localhost/Documents/Round-Sync`, branch `modernization/2026`,
  final code tree `ff91b4ef`; `origin modernization/2026` matches `ff91b4ef1b8759146734ce7cdb208965f09b4f9c`
  after fast-forward push at `2026-12-18T03:15:09Z` (docs-only handoff commit follows).
- New work since `9ffa47a7`/`7f03bb04`: integrated Wave 7 reliability/architecture/visual/shell/
  explorer/perf merges (`12d98dd8`..`42a23772` via `ea98cfb9`..`91539de3`), Blue Material 3
  design system + Compose shell/navigation + explorer chrome/fragment coordinators, worker/SAF/
  RCD/services coordinator decomposition, notification-settings compatibility/hardening,
  startup-recovery optimization + direct local alias listing, explorer file-menu scrolling and
  responsive Share Remotes (`ffa83afd`), editor validation/failure/error accessibility and
  picker/explorer recovery (`01656987`, `abe04b09`, `2baf501f`, `5f05605c`), sync output policy
  and thumbnail coordinator extraction (`1c103b35`, `304da675`), Robolectric lifecycle/DataStore/
  lock/startup-recovery isolation + animation policy fixes (`66bd288a`, `26722a46`, `4738c048`,
  `c7399b49`), malformed marker recovery (`cab352f3`), and final editor card-inset + resting
  pull-to-refresh indicator fixes (`ff91b4ef`).
- Final local validation on `ff91b4ef`: see section H. Hosted CI for final tree pending (no
  runs created for `cab352f3`/`ff91b4ef`; GitHub dispatch HTTP 422 "Actions has been disabled
  for this repository"); latest observed runs on `1355e8d1` are recorded in section I.
- Preserved contracts/branches/`.tmp-mockups/` unchanged; no dependency/Gradle-wrapper/SDK/ABI/
  signing/flavor changes.

### Overnight 2026-12-17 state (supersedes the historical handoff facts below)

- Main worktree: `/var/home/localhost/Documents/Round-Sync`, branch `modernization/2026`.
- Published baseline at session recovery: `origin modernization/2026` = `4e089f05`.
- Integrated overnight code tree: `7f03bb04` (`Move onboarding resource-id helper to satisfy
  detekt`), ahead of `4e089f05` with all overnight audit remediation and modernization
  commits, published checkpoint `1fbcb777` (`d31e6396` picker merge), and docs-only
  reconciliation commit. `733d910b` fixes the hosted `StreamingProcessTest` reader-thread
  shutdown race with a regression test; `fbea8a45` restores legacy package-qualified onboarding
  resource IDs (`next`/`done`/`back`/`title`/`description`/`image`) via Compose test tags and
  `testTagsAsResourceId` with explicit `ids.xml` IDs and tests, fixing the hosted Maestro smoke
  failure; `7f03bb04` moves the helper to `OnboardingResourceIds.kt` and shortens a test to
  satisfy detekt with no behavior change. `a96c7daf` is the published docs-only reconciliation
  commit; a CI-only follow-up commit adjusts `.github/scripts/runner-limits.sh` (2560m Gradle
  heap on 7000–11999 MiB self-hosted runners, leaving room for the 2g unit-test JVM) after
  hosted Android validation `49971125076` lost its Gradle daemon on the 7.8 GiB runner (two
  independent reviews approved). Commit `57695868` was pushed fast-forward at `04:50:56Z`
  and its hosted Android validation `49978899648`, Maestro `49978899616`, and dependency
  verification `49978899658` all passed. All fixes independently approved. No dependency,
  Gradle wrapper, `rclone/` build, SDK/ABI,
  flavor, app identity, or signing changes were made since `4e089f05`; the only CI change is
  the runner-memory script follow-up. A1 raises Room schema
  7→8 via `MIGRATION_7_8` (`task_remote_root_mode`; schema `8.json`) and extends backup
  export/import and snapshot handling for explicit root modes/configuration generations while
  preserving legacy compatibility; older strict backup decoders cannot read new explicit
  root-mode fields (advisory). `RoomDatabaseMigrationTest` (10 tests, `:core:data`) passes.
- Overnight integration highlights (oldest first):
  - runtime guards `94ed3dd6`, `63f2d6b4`, `fe51aeab`, `e79f83f9`, `2b0cdb29`;
  - D1/D2 harness `fb33856f`, `c234610a`; A6 `6369a496`, `1f503aa0`;
  - C3 `51580d1f`, `d904034b`, `e3b2293b`, `b7f89956`;
  - M-polish `533b2bc5`, `04c05e6f`, `885f39f5`; C5 `716d4295`, `08e83f24`, `126709f4`;
  - M-onboarding `72e26024`, `e9126a40`, `beb794f1`; M-hosts `23fb18ec`, `4cae189b`,
    `ac25927c`, `f1700277`;
  - A1 `de93f12d` + hash residual `e0404126`; A5 `c6861f9f`; C2 `10793d24`; C4 `6180fba5`;
    A5-P2 `6e12e726`;
  - M-explorer `ec7c4a3b`/`94f00f7d`; M-theme `3267185e`/`89196124`/`5fd56275`;
  - detekt cleanup `73d66b38`, `d58562ef`/`6593d091` (spawn-outside-config-gate concurrency
    fix), `b42c5afe`/`ea94b01c` (root `:core:data`);
  - picker/share Compose host cleanup `336a6a35`/`d31e6396`;
  - hosted-failure fix `733d910b` (join diagnostic reader thread before reporting completion);
  - hosted Maestro fix `fbea8a45` (restore legacy onboarding resource IDs for UI automation)
    plus `7f03bb04` detekt helper-placement fixup;
  - docs-only checkpoint `a96c7daf` and CI-only self-hosted runner heap hardening follow-up.
- Local-only branches/worktrees added overnight (preserved, not pushed):
  `/var/home/localhost/Documents/Round-Sync-worktrees/ov-picker-host`
  (`overnight/picker-compose-host`, content-identical to integrated `336a6a35`),
  `ov-picker-final` (`overnight/picker-compose-host-final`), `ov-detekt-core`
  (`overnight/detekt-core`, `b42c5afe`), plus earlier overnight worktrees. Do not delete
  branches/worktrees; never commit `.tmp-mockups/`.

### Historical 2026-12-16 handoff facts (kept for provenance)

- Main worktree: `/var/home/localhost/Documents/Round-Sync`, branch `modernization/2026`.
- Final code checkpoint before this documentation handoff: `4bdf9d26`
  (`Resolve integrated handoff review findings and detekt limits`).
- Previously pushed remote checkpoint: `62017b12`
  (`Stabilize Maestro harness against emulator ANRs and driver port collisions`).
- The handoff documentation commit is the commit that adds this file (the final pushed HEAD);
  `git rev-parse HEAD` and `git log --oneline -1` give its exact SHA. All code in that commit is
  identical to validated tree `4bdf9d26`; only Markdown documentation changed.
- `modernization/2026` is 20 code commits ahead of `62017b12` before the docs commit. No commit
  has been merged to `master`, no remote WIP branch was created, and no branch/worktree was
  deleted.
- All listed worktrees and local branches are clean and preserved at final handoff
  (`CODEX_HANDOFF.md` and the reconciled tracked docs are committed in the docs-only handoff
  commit). Local-only branches remain in this repository's object database even if a `/tmp`
  worktree path disappears.

Preserved contracts (do not break without a separately reviewed migration):
application/application ID and signing identity, provider authorities, SQLite data and backup
compatibility, minSdk 23, compile/targetSdk 34, both `oss` and `rs` flavors, four native ABIs
plus universal APK, and native bundled rclone execution. Never weaken tests, assertions,
thresholds, or signing.

### Integrated source workstreams (content is on `modernization/2026`)

All of the following are in main; source branches/worktrees are preserved locally:

| Workstream | Branch / worktree | Main integration evidence |
| --- | --- | --- |
| Sync durability / direction recovery | `wave3/sync-durability`; main commits `c6622381`, `0b205af8`, `de4c915b`, `fca5e232`, `f0b8cb76` | already in main before `62017b12` |
| Config suppression/decrypt hardening | `wave3/suppressions` | `ccbdc9b6`, `bf8809f5` |
| Benchmark instrumentation/fixture fixes | `wave3/perf-instrumentation-v2` | `7b50e698`, `ea5432c0` |
| Settings consumers v2 | `wave3/settings-consumers-v2` | `3a410113`, `2bdff16c` |
| Shell/startup/config coordinators | `wave3/shell-explorer-v2`, `wave3/shell-explorer-p2` | `37379bd4`, `6318014d`, `ed4761fc`, `c22b3075` |
| Maestro harness stabilization | `wave3/maestro-stability` (content equals `62017b12`) | `62017b12` |
| Share destination UI/rotation fixes | `wave3/share-ui-v2` | `9d9635ae`, `c30fd71b` |
| Explorer/shell contract tests | `phase3/shell-tests` | `82429874`, `d586baf4` |
| Remote folder picker state/path fixes | `wave3/picker-ui` (ancestor of main) | `f7fd5554`, `c2bc145a` |
| Sync identity CAS + editor conflict state | `wave3/sync-identity-cas` | `9845c9d1`, `ba71fb74` |
| Accessibility/adaptive P2 | `wave3/a11y-adaptive-v2` | `91e6eb92`, `6dd1be13` |
| Remote config secret re-entry/async edit load | `wave3/remote-secrets-v2` | `40122a5c`, `2d62fc52`, `3270865e`, plus main `1c0991d4` |
| Reconnect/cancellable config transactions | `wave3/reconnect-config-v2` | `3049aad7`, `05eabee9`, `767aa0d7`, `21f0d68b` |
| Native 16 KB ELF alignment | `wave3/native-16k` (content integrated earlier) | `6f627c29` |
| Integrated handoff review/detekt fixes | main | `4bdf9d26` |

Earlier Wave 2 work (`62ad43c0..9b566220`, `bc90b148..f7f5b3e2`) and Wave 3 stability work
(`b27b0e14`, `f0b8cb76`, `6f627c29`, `bf8809f5`, `2bdff16c`, `62017b12`) remain in history.

### Preserved local branches and worktrees

Do not delete or reset these. `git branch -vv` and `git worktree list` are authoritative.
Branch refs are intact; some historical `/tmp/opencode/phase3/*` and `phase4/*` worktree
checkouts are now prunable/missing, while existing worktrees are preserved. Main
worktrees/paths recorded at handoff:

- `/var/home/localhost/Documents/Round-Sync-worktrees/safdav-verify` — `wave3/safdav-verify`
- `/var/home/localhost/Documents/Round-Sync-worktrees/remote-secrets` — `wave3/remote-secrets-v2`
- `/var/home/localhost/Documents/Round-Sync-worktrees/reconnect-config` — `wave3/reconnect-config-v2`
- `/var/home/localhost/Documents/Round-Sync-worktrees/suppressions` — `wave3/suppressions`
- `/var/home/localhost/Documents/Round-Sync-worktrees/sync-durability` — `wave3/sync-durability`
- `/tmp/opencode/phase3/*` — `wave3/a11y-adaptive-v2`, `wave3/perf-instrumentation-v2`,
  `phase3/picker-ui`, `phase3/review`, `wave3/settings-consumers-v2`, `wave3/share-ui-v2`,
  `wave3/shell-explorer-p2`, `wave3/shell-explorer-v2`, `phase3/shell-tests`
- `/tmp/opencode/phase4/*` — `wave3/maestro-stability`, `wave3/maestro-fixes`,
  `wave3/native-16k`, `wave3/picker-ui`, `wave3/sync-identity-cas`
- `/var/home/localhost/Documents/Round-Sync-maestro` — `ci/maestro-e2e` (already an ancestor of main)
- opencode worktrees under `/var/home/localhost/.var/app/ai.opencode.opencode/data/opencode/worktree/7dfa73/`
  — detached preserved heads and `agent6-recovered`

Key local-only refs not ancestors of main:

- **Unintegrated work requiring remediation:** `wave3/safdav-verify` at `c77ca9b9` — see section E.
- **Local-only/older/preserved refs:**
  `agent4b-candidate` `dc473c14`, `agent4b-rebased` `03283a8f`,
  `agent6-recovered` `6f72d24f`, `agent8-candidate` `17ef8abf`,
  `agent8-rebased` `0dc7cea7`, `agentA-remote-config` `5a99414a`,
  `agentB-safdav` `8643dd7e`, `agentE-ci-testing` `61c2a356`,
  `agentF-perf-arch` `241693cc`;
  `phase3/a11y-adaptive` `1e04eb28`, `phase3/perf-instrumentation` `a032019d`,
  `phase3/picker-ui` `211ef16d`, `phase3/settings-consumers` `b487ee86`,
  `phase3/share-ui` `62608469`, `phase3/shell-explorer` `08015d5b`,
  `phase3/shell-tests` `97cb92ab`;
  `preserved/agent1-explorer` `8f98cc92`, `preserved/agent1-filepicker-a11y` `a9119e20`,
  `preserved/agent2-remote-a11y` `5eb8c913`, `preserved/agent2-remote-sharing` `08b07d4b`,
  `preserved/agent3-settings-data` `bea27589`, `preserved/agent3-settings-ui` `74bdbd19`,
  `preserved/agent4-core-bg` `0111b09d`, `preserved/agent4-saf-rcd` `14124e35`,
  `preserved/agent5-build-ci` `3a904069`, `preserved/agent5-ci-fixes` `0bb6318b`,
  `preserved/agent5-native-build-fix` `d7491ff5`, `preserved/agent7-logs-dialogs` `71c3922d`,
  `preserved/agent8-remote-dest` `77a4278b`, `preserved/agent10-rclone-tests` `e188e0cb`;
  `wave2/1-config` `14cc77b6`, `wave2/2-safdav` `331b98ad`, `wave2/3-sync` `711e409e`,
  `wave2/4-remoteconfig` `f5da46d7`, `wave2/5-ci` `58eeae87`, `wave2/6-perf` `44fc824a`
  (older Wave 2 source branches superseded by main commits);
  `wave3/a11y-adaptive-v2`, `wave3/ci-maestro` `d148d0c1`, `wave3/maestro-stability` `8ecea6ca`,
  `wave3/native-16k` `3cab9d08`, `wave3/perf-instrumentation-v2` `682c372d`,
  `wave3/reconnect-config` `eddd26f7`, `wave3/reconnect-config-v2` `a90afd79`,
  `wave3/remote-secrets` `2d05d9bb`, `wave3/remote-secrets-v2` `0ec4446a`,
  `wave3/settings-consumers-v2` `427b9284`, `wave3/share-ui-v2` `f0bdf5df`,
  `wave3/shell-explorer-p2` `91c87dc5`, `wave3/shell-explorer-v2` `923c5d2d`,
  `wave3/suppressions` `508ffd79`, `wave3/sync-durability` `b433a0c6`,
  `wave3/sync-identity-cas` `8037a267`.
  Several of these are superseded source commits whose content was cherry-picked with conflicts
  resolved on main; the branch names are preserved for provenance.

`wave3/maestro-fixes` remains at `d586baf4` (already an ancestor of main); no additional
Maestro UI/task fixes were implemented on that branch. The unresolved Maestro work is described
in section I and must be implemented on main/new reviewed commits.

---

## B. Original objectives

The modernization program preserved the existing app identity, provider authorities, database
and backup compatibility, minSdk 23, both app flavors, four native ABIs plus universal APK, and
bundled rclone execution while improving correctness, data integrity, UI architecture, and
validation. The controlled handoff objective was to:

1. Stop dispatching implementation work and collect all agents/worktrees.
2. Preserve all valuable local commits/work without force-pushing, deleting branches, merging to
   `master`, publishing releases, or committing secrets/generated artifacts.
3. Integrate only safe, reviewed, validated work fast-forward onto `modernization/2026`.
4. Validate the final integrated tree across JVM tests, static analysis, formatting, Android
   lint, Kover, both debug APKs, and strict 16 KB native packaging.
5. Publish this handoff and reconcile tracked status/testing/architecture docs.
6. Stop and wait for explicit instruction before starting new modernization work.

---

## C. Completed implementation (integrated on `modernization/2026`)

### 2026-12-19 completed implementation (supersedes prior "still legacy" statements)

- **Shell/Explorer** (`2324b9c0`, `d593729c`, `ae99f148`): Compose `MainShellTopBar` and
  `ShellChromeController` are the sole visible toolbar/search/breadcrumb implementation;
  `XmlExplorerChrome`, hidden XML search/breadcrumb views in `shell_legacy_app_bar.xml`
  (phone + `sw720dp`), legacy `ToolbarSearchBar`/`BreadcrumbView`/`CrumbView` classes and
  layouts, and orphaned resources/detekt baseline entries were removed. The hidden AppBarLayout/
  Toolbar remains only for AppCompat menu state/title contracts; drawer/`nav_view`, locked-config
  views and stable resource IDs (`search_bar`, `search_field`, `search_clear`, `searchButton`,
  `breadcrumb_view` in `ids.xml`) remain for automation. Search field supports IME
  `ImeAction.Search` (clears focus/hides keyboard, keeps search active); focus/IME/back/
  rotation/shortcuts/menu/pinned-remote/locked-config behavior and breadcrumb parity are
  covered by Compose-hosted tests; `AccessibilityLayoutTest` measures production Compose bounds
  and `FileExplorerFragmentLifecycleTest` measures real viewport heights with a short phone
  menu-reachability case.
- **Sharing** (`e70b5652`, `35f984e2`, `602d788c`; merge `2555b823` on top of prior wave12
  decomposition merge `6fa4fd86`): `ShareFileStager` owns staging/cleanup, `ShareCopyCoordinator`
  copy handoff, `SharePreflightController` remote/catalog loading, `ShareUploadProgressPresenter`
  status/progress presentation, `SharingUploadCoordinator` queue/delivery, `SharingSession`/
  `StagedFileRegistry`/`SharingStatusStateStore` state persistence, and `SharingHostChrome`/
  `SharingStatusTags` the visible Blue status overlay. UX shows destination, prepared/current
  file progress, upload wait/start, cancellation and actionable duplicate-name/permission-loss/
  copy/enqueue/preflight errors with stable `sharing_status_*` tags. Terminal failures survive
  rotation/recreation (including during in-flight copy), block navigation/destination/menu/touch
  via a full-size modal scrim and disabled fragment container until Retry, and empty upload
  queues fail visibly rather than finishing silently. Progress handles are created only after
  liveness gates; pre-enqueue cancellation discards the claimed staged file without re-tracking;
  queued files are never deleted or enqueued twice. Sharing tests cover duplicates, simultaneous
  shares, recreation, permission loss, cancellation, error retry and blocked behind-overlay
  interactions; `ShareFragmentLifecycleTest` command snapshots are synchronized.
- **Adaptive UX** (`1c605230`, `f039f95b`; merge `e17cb225`): trigger time dialog state is
  saveable across rotation (`rememberSaveable` dialog + `TriggerTimePickerStateSaver` for
  hour/minute/24-hour); unconfirmed selection restores, Cancel never applies, Select commits,
  drafts are preserved. Shared `core:designsystem` `RoundSyncAlertDialog` now has full-window
  safe-drawing/IME-aware layout, weighted scrollable icon/title/body (actions fixed below in
  wrapping `FlowRow`), centered width cap and M3 `bodyMedium` styling. File picker/Explorer
  metadata wraps, empty/error states scroll, and truncating ellipsis/maxLines are removed from
  validation/picker/button labels. New `TriggerTimeDialogStateTest` (5) and
  `AdaptiveLayoutRegressionTest` (14) cover recreation/Cancel/reopen/24-hour/wide-minute
  restoration and compact/wide/large-font/dark/IME dialog bounds/clickability.
- **Performance** (`7fdd232d`, `ce63f75c`, `e9ef5497`; merge `ccc6962d` on prior wave11 merge
  `e97534a0`): decomposed `RemoteFolderPickerViewModel` into `ContentPreparer`, `Initializer`,
  `ListingSupport` and fixed cached-navigation/preparation races (immediate cached content,
  cancellation/epoch guards, immediate restored-search filtered content/selection, pending
  query reapply after silent failure, equal-listing `contentRevision`). `DirectoryObject` and
  `ExplorerDirectoryStore` support timestamp-preserving sort-only content writes
  (`refreshTimestamp = false`) used by picker, Explorer and share/remote destination cached
  sorts; fresh listings still stamp new timestamps. Explorer search index ownership is verified.
  `docs/perf-search-s13.md` records desktop-JVM-only before/after measurements (indexed search
  ~1.86x @48 and ~2.07x @1024 items vs legacy control, 67–71% fewer bytes/query; sorting path
  unchanged and existing microbenchmark remains 1.4x–4.3x vs legacy comparators) with explicit
  limits: no device/Macrobenchmark claims and run-to-run JVM variance noted.

### 2026-12-18 completed implementation (historical; superseded by 2026-12-19 section above)

- **Blue Material 3 + shell/explorer**: design system applied across screens/dialogs
  (`80cbd146`), Compose shell chrome/navigation/insets (`6ebbef0b`), Compose explorer chrome,
  menu/overlays, thumbnail coordinator and fragment coordinator extraction (`5c4d5669`,
  `4020512b`, `ffa83afd`, `304da675`, `91539de3`). Explorer menu scrolling and responsive
  Share Remotes landed and were verified in this session (not repeated).
- **Editors/pickers/accessibility**: explicit validation states, field errors, save with
  keyboard open, draft retention across rotation, failure feedback and error accessibility,
  picker/explorer compact-state scrolling and Back cancellation, failed listings no longer
  cached as empty (`01656987`, `66bd288a`, `abe04b09`, `2baf501f`, `5f05605c`, `1355e8d1`).
  Final fixes: editor card horizontal insets restored (`TaskEditorScreen`,
  `TaskEditorFilterControls`, `TriggerEditorTaskSection`); resting pull-to-refresh ghost hidden
  via `PullToRefreshIndicator.kt` in Explorer/RemoteDestination/RemoteFolderPicker/Share
  (`ff91b4ef`).
- **Architecture/reliability**: worker/SAF/RCD/services coordinator decomposition
  (`fa594d90`, `76a28bef`), sync output line policy (`1c103b35`), notification-settings launch
  hardening/compatibility (`f295bb89`, `e514d7ec`), startup-recovery optimization + direct
  local path alias listing (`42a23772`), malformed recovery marker continuation (`cab352f3`),
  Robolectric isolation/animation policy fixes (`26722a46`, `4738c048`, `c7399b49`,
  `66bd288a`), regression tests for remote config restore/config reliability (`12d98dd8`).
- **Visual validation**: before/after pairs under `build/maestro-compare/`; fixed-build matrix
  (wide, large font, rotation, keyboard open, light/dark, normal editor, picker indicator)
  under `build/maestro-matrix/`; all inspected. Dark-theme matrix flow stopped after capturing
  its four themed screens at a back-to-editor `Title` selector because scroll position was
  retained; separate `trigger-dark` passed. Details in `OVERNIGHT_REPORT.md`.
- **Fresh local validation on `ff91b4ef`** (section H): six JVM tasks 205/205 (app OSS/RS
  222 suites / 1644 tests each, all 0 failures/errors/skipped), static/Kover/lint 292/292
  (lint 0 errors / 465 warnings each), debug builds 182/182, AndroidTest/benchmark assemblies
  495/495, native build 8/8 + strict 16 KB alignment 16384 for both flavors/ABIs, Python/shell
  harness checks, instrumentation OSS/RS 26 each (1 skipped 16 KB test), five Maestro flows,
  JVM microbenchmark. No repo test/threshold/config weakening.

### Overnight 2026-12-17 audit remediation + modernization (historical checkpoint; superseded by 2026-12-18 section above)

- **A1** SFTP root/home ambiguity: `de93f12d` + hash residual `e0404126`; explicit
  `rootMode`/`startAtRoot` through FS/Rclone/Explorer/Picker/Share, legacy queued targets and
  backup compatibility, structured sync catch, `calculateHash` root-mode/directory fix.
- **A2/A3/A4/B1–B4/C1** independently verified on main with tests (P3 notes in report):
  per-remote task editor paths, filter delete/import/edit safety, shared upload equal-name
  isolation, follow-up cycle edit/import/runtime guards, DST-safe daily triggers, trigger
  kind/disable/copy/stale-delivery scheduling, orphan trigger cleanup, remote deletion failure
  visibility.
- **A5/A5-P2** `c6861f9f`, `6e12e726`: generation gate/snapshot, crash-consistent durable
  reconciliation marker/retry, fail-closed rollback, process quiesce gate/SPAWNING, startup
  trigger reconciliation, ephemeral generation binding, import cancellation. Worker spawn
  concurrency fix (`d58562ef`/`6593d091`): generation validation and `lease.beginSpawn()`
  stay inside `ConfigurationGenerationGate`, rclone launch moved outside.
- **A6** `6369a496`, `1f503aa0` + A1 structured catch: managed storage unavailable fails
  closed with recoverable error and aliases preserved.
- **C2** `10793d24`: bounded/lossless streaming stderr drain, spool retention, graceful
  destroy/force-kill escalation, PID liveness guards, compaction safety.
- **C3** `51580d1f`, `d904034b`, `e3b2293b`, `b7f89956`: residual live child ownership,
  conflicting second run blocking, safe bounded recovery.
- **C4** `6180fba5`: SAF orphan reconciliation, rcd generation-bound reservations, stop retry,
  TTL read reconciliation, token pruning.
- **C5** `716d4295`, `08e83f24`, `126709f4`, `4ccb243a`: picker/sharing catalog/preflight/
  listing off main with failure-aware generations and retry UI.
- **D1/D2** `fb33856f`, `c234610a`: package markers, unittest discovery, negative control,
  pinned-rclone 1.71.0 host WebDAV campaign with 12+4 scenarios/10k/long-lock/16-combo matrix.
- **Modernization**: M-polish (`533b2bc5`, `04c05e6f`, `885f39f5`), M-onboarding
  (`72e26024`, `e9126a40`, `beb794f1`), M-hosts (`23fb18ec`, `4cae189b`, `ac25927c`,
  `f1700277`), M-explorer (`ec7c4a3b`/`94f00f7d`), M-theme
  (`3267185e`/`89196124`/`5fd56275`), detekt cleanup (`73d66b38`, `d58562ef`/`6593d091`,
  `b42c5afe`/`ea94b01c`), picker/share Compose host cleanup (`336a6a35`/`d31e6396`).
- No dependency, Gradle wrapper, `rclone/` build, SDK/ABI, flavor, app identity, or signing
  changes since `4e089f05`; the only CI change is the `.github/scripts/runner-limits.sh`
  heap-threshold follow-up after the hosted daemon failure. A1 adds Room schema version 8 (`MIGRATION_7_8` adding
  `task_remote_root_mode`; schema `8.json`) and extends backup export/import/snapshot handling
  with legacy compatibility preserved; migration tests pass and older strict backup decoders
  cannot read new explicit root-mode fields (advisory). No detekt config/threshold changes and
  no new baseline entries; only 11 obsolete onboarding baseline entries were pruned in
  `72e26024`.

### Historical 2026-12-16 configuration, backup, reconnect, and settings

- Config backup import validates ZIP/config content in staging, replaces live state atomically,
  reports rollback failure, preserves legacy backup compatibility, propagates export/null
  errors, and rethrows cancellation after `NonCancellable` rollback. Decrypt/import failure
  boundaries and unnecessary suppressions were hardened (`ccbdc9b6`, `bf8809f5`).
- `ConfigFileCoordinator` now separates the coroutine `transactionMutex` from leaf
  `preferencesLock` and `fileLock`; `withTransaction(onWait, block)` is cancellable while waiting
  and reuses nested transactions; the old duplicate-checkout/lock-order findings were addressed
  in `c22b3075`. Settings, remote-list, local-alias, cleanup, and backup writers serialize on
  the documented lock order. UI preference writers that wait for long transactions are moved
  off main.
- `ConfigImportViewModel` owns import lifecycle/rotation recovery; unexpected non-cancellation
  `Exception` maps to `Completed(Failure(copying_rclone_config_fail))` rather than leaving a
  stuck `Running` state (`4bdf9d26`). Pre-commit import is cancellable with rollback; post-commit
  legacy-preference cleanup runs under `NonCancellable` and reports cleanup failure without
  rolling back a committed import.
- Reconnect v2 makes `RcloneConfiguration.deleteRemote`, `decryptConfig`, `copyConfigFile`, and
  `copyConfigFileFromZip` suspend/IO/cancellation-aware; `ProcessExecutor.captureCancellable`
  destroys active child processes on cancellation. Local alias config reads use the
  cancellation-aware `AliasProcessSupport` 120s path instead of blocking capture under the
  transaction lock. The shell preference-lock CAS and reconnect suspend/rollback logic were
  merged and all 23 alias tests were preserved by splitting test files (`LocalAliasManagerTest`,
  `LocalAliasManagerTransactionTest`, `LocalAliasTestSupport`, `4bdf9d26`).
- Settings consumers v2 added a v2 migration marker for newly owned `NO_PROXY_HOSTS` and
  `SERVE_ALLOW_REMOTE_ACCESS`, preserved older backup compatibility while exporting/importing
  those fields, and detached `ServeDialog` persistence from dialog cancellation.

### Remote configuration and secrets

- Remote config create/update/OAuth command semantics and transaction coordination remain
  intact. Edit-target config loading is asynchronous/off-main/cancellable and retries after
  Activity recreation if the restored fragment is not `DynamicRemoteConfigFragment` (`1c0991d4`,
  `4bdf9d26`).
- Edit/create credential re-entry model: fragment arguments and saved state contain only
  non-secret metadata/field names; restored edit forms require non-blank re-entry for non-blank
  sensitive values; managed/non-editable fields including OAuth `token` are exempt; missing
  required field errors survive restore; blank/whitespace edits do not clear validation errors;
  sensitive-key detection covers password/passwd/passphrase/credential/api_key/private_key
  patterns in addition to provider `isPassword` metadata.

### Sync, database, and editor consistency

- Sync direction recovery and initialization marker durability are already on main:
  unreadable recovery markers fail closed as `PersistenceFailed`; failed marker replacement
  preserves the old durable marker; direction transitions remain conditional and atomic.
- Task editor synchronization identity CAS uses atomic SQLite `UPDATE ... WHERE` over all seven
  identity fields (`remoteId`, `remoteType`, `remotePath`, `localPath`, `md5sum`, `filterId`
  with null-safe `IS`, `deleteExcluded`). `LocalDataRepository` uses the atomic DAO queries;
  production code does not use the documented read-then-write default fallback.
- Changing any identity field on an incremental bidirectional task resets direction 6 → 5
  (`SYNC_BIDIRECTIONAL_INITIAL`) so the next run re-syncs. Stale editor saves are rejected,
  emit a validation error and no `Finished`; `reloadRequired` conflict state survives every
  editor action and the reload action is rendered independently of `errorMessageRes`.
- The 2026-12-16 handoff introduced no Room schema/version change (`AppDatabase.VERSION` was
  7 then). Overnight A1 raises it to 8 via `MIGRATION_7_8` adding `task_remote_root_mode` (see
  the overnight section above); `RoomDatabaseMigrationTest` (10 tests in `:core:data`) passes.

### Shell, UI, picker, sharing, accessibility

- Shell navigation/startup/config coordinators are extracted and covered by contract tests
  (`37379bd4`, `ed4761fc`, `82429874`, `d586baf4`, `c22b3075`). `MainActivity` and
  `FileExplorerFragment` remain legacy XML/AppCompat hosts pending full shell/explorer
  migration.
- Share destination UI is Compose state/events with rotation recovery for in-flight load and
  folder creation, corrected relative path/breadcrumb handling, explicit saved loading/
  initialized/content state, pre-estimated saved-state sizing, per-path scroll reset, and
  pending upload restoration.
- Remote folder picker uses immutable state/restoration, parcels `initial_path`, fixes result
  paths (root `/remoteName`, nested `/folder`), and maps nested picker results through
  `syncRemoteSection()` to `remote:folder` (`f7fd5554`, `c2bc145a`).
- Accessibility/adaptive P2 fixes cover log title/timestamp actions without nested clickable
  duplicates, task direction width cap/semantics, genuinely disabled save FAB semantics,
  localized `a11y_*` strings for `ca`/`de`/`zh-rCN`, decorative icon hiding, contextual unit
  selector description, and strengthened layout/locale tests.
- Remote-list UI uses immutable `RemoteListItem`; `RemoteConfig` secret-state/rotation tests
  cover restored forms. Existing Wave 2/3 Compose Material 3 screens and DataStore settings
  migration remain intact.

### Build, CI, native, benchmarks

- Native 16 KB alignment flag is integrated in `rclone/build.gradle`:
  `-Wl,-z,max-page-size=16384`.
- Benchmark fixture ownership marker/order/symlink/cleanup hardening and shell cleanup tests
  are integrated; benchmark assemblies compile/package, but device benchmarks are unexecuted.
- Maestro harness stability commit `62017b12` sets `hide_error_dialogs 1`, checks target-app
  crash/ANR logs, and pins `--driver-host-port 7001` for each flow without weakening selectors
  or host checks.

---

## D. Outstanding defects, advisories, and limitations

### 2026-12-19 session status (`2a12f0d7`; supersedes below)

- No open P0/P1/P2 findings: all four slices were independently reviewed; every P1/P2 finding
  was fixed by the owning agent and re-reviewed before integration (shell orphaned resources
  cleaned up; sharing persistent terminal failures/`PreflightFailed` rotation/modal overlay/
  racy test helper fixed; performance cache-timestamp preservation extended through picker,
  Explorer and destinations plus query/selection fixes; adaptive compact-height dialog clipping
  and tests fixed). The `full2` Maestro regressions were fixed in `2a12f0d7` (revision-keyed
  task filter cache; wrapped task/trigger/log titles and targets plus regression tests) and
  independently reviewed as mergeable with only non-blocking Low advisories.
- Remaining Low/advisory notes (non-blocking): `TaskRemoteFilter.kt` still caches
  `remoteFilterOptions` with `remember(state.remotes, state.tasks)` (same id-only `Task`
  equality hazard for fallback options derived from tasks); `TriggerEditorScreen.kt` caches
  task-title labels with `remember(state.tasks)` (latent because the editor loads tasks once);
  `LogScreen.kt` retains now-mostly-dead title-overflow/reveal plumbing after title wrapping;
  optional ViewModel test asserting `revision` increments on refresh/copy/delete; optional
  stronger long-title overflow assertions; modal overlay could also clear existing descendant
  focus/accessibility focus on failure;
  `ConfigImportViewModelTest.productionImportDispatcherCompletesHandoffAndPublishesResult` has
  a narrower structural Main-reset race (not observed; harden separately if it flakes);
  `DirectoryViewModelListingTest` flake fixed in `6790a186`.
- Full validation status: fresh full `full3` on `2a12f0d7` passed all gates (section H).
  Pending/platform-blocked remain: release/minified signed builds (absent keystore), 16 KB
  runtime image/device startup test, device Macrobenchmarks/traces, real DocumentsProvider SAF
  scenarios, TalkBack/localization device review. JVM microbenchmark numbers are desktop-only.

### 2026-12-18 continued session status (`b1ab02d3`; historical)

- No open P0/P1/P2 review findings on the continued-session work. Resolved this session:
  explorer failed-destination move recovery; trigger double-save/saving lifecycle and
  scheduling-failure retry without duplication; onboarding write-failure UI/storage mismatch
  (now with Retry and Keep saved setting); compact trigger time picker clipping and IME overlap;
  pull-to-refresh phantom idle progress semantics.
- Remaining P3 advisories (non-blocking): compact full-screen dialog loses tap-outside dismissal
  (Cancel/Back work); compact header can scroll under extreme IME/large-font constraints;
  onboarding banner action row can ellipsize on narrow/large-font layouts; compact dialog tests
  do not assert bounds/click/IME insets directly; onboarding keep-saved after upgrade-reset or
  late Done-time failure uses shared ViewModel path coverage. Platform/device/blocked gaps
  remain in section H/I.

### 2026-12-18 prior session status (`ff91b4ef`; historical)

- No open P0/P1/P2 regression identified. Independent review of `ff91b4ef` fixes found no
  P0/P1/P2 regressions; follow-up review of folded editor-inset test assertions found no issues.
- New/remaining advisories: pull-to-refresh indicator is visually hidden at rest but keeps
  pre-existing progress semantics at rest; partial-pull alpha is overridden to full alpha
  (perceptual); editor-inset regression coverage is narrow but meaningful; settings lock reset
  does not cancel/join old writers; failed onboarding opt-in write can leave UI ahead of
  storage; Compose reset policy is global/order-dependent; dark-theme matrix flow assumed
  `Title` visible after back from picker while editor retained scroll position.
- Operational constraint: container cgroup `pids.max=2048`; full Robolectric suite peak was
  ~1743 after refactoring tests (avoid adding extra 2-activity launches). Combined
  `--rerun-tasks` packaging of both split-APK flavors OOM'd Gradle `ApkFlinger` under 4 GB
  daemon heap; split fresh runs passed and no repo config was weakened.
- Pending/blocked: hosted validation of final tree (Actions unavailable after `1355e8d1`),
  release/minified signed builds (absent keystore), 16 KB runtime image/device, device
  Macrobenchmarks/traces, real DocumentsProvider SAF scenarios, TalkBack/large-font/
  localization device review.

### Overnight 2026-12-17 status (historical)

- Historical hosted Maestro failures on `62017b12` were resolved before the overnight
  baseline: hosted Maestro `49927629566` passed all five flows and host checks on `4e089f05`;
  the `RemoteListDialogsTest` dispatcher isolation failure from Android validation
  `49927629725` was fixed in `94ed3dd6`. Published checkpoint `1fbcb777` had two hosted
  failures (the `StreamingProcessTest` reader-thread race fixed in `733d910b`, and the Maestro
  onboarding resource-ID regression fixed in `fbea8a45`). Published checkpoint `a96c7daf`
  (code `7f03bb04`) passed hosted Maestro `49971125269`; Android validation `49971125076`
  failed on a self-hosted Gradle-daemon disappearance (no assertion failure). CI-hardening
  commit `57695868` passed hosted Android validation `49978899648`, Maestro `49978899616`,
  and dependency verification `49978899658` (see sections H/I).
- Audit remediations A1–A6, B1–B4, C1–C5, D1–D2 are integrated and independently
  reviewed/verified (evidence in `OVERNIGHT_REPORT.md` and private operational matrix). All
  weighted `:app:detekt` and `:core:data:detekt` findings are resolved without config/threshold
  changes or new baseline entries (only 11 obsolete onboarding entries pruned in `72e26024`).
- Local API 34 emulator instrumentation ran on the final `7f03bb04` tree: OSS and RS
  `connectedDebugAndroidTest` each 26 tests, 0 failures/errors, 1 skipped
  (`NativeStartupTest.startsOn16kPages` on the 4 KB image; hosted self-hosted instrumentation
  still skips without KVM). Local Maestro CLI 2.6.1 full `.maestro/run.sh` passed all five
  flows (`smoke`, `local-files`, `tasks`, `triggers`, `remotes`) and host/crash/ANR checks on
  the final `7f03bb04` OSS debug APK.
- **Release/minified build validation remains blocked** by the absent
  `app/.config/android/roundsync.keystore`; do not weaken signing or replace identity.
- **16 KB runtime startup** (`NativeStartupTest.startsOn16kPages`) remains blocked by absence
  of a 16 KB Android image/device; packaging/ELF verification passed.
- **Preserved SAF branch `wave3/safdav-verify` (`c77ca9b9`) remains unintegrated** per
  section E; audit remediation C4 was implemented separately on main (`6180fba5`).
- Remaining P3/advisory items from overnight reviews: M-explorer has no Compose UI-level test
  for per-row DropdownMenu anchoring/scroll retention/long filenames and a duplicated legacy
  `showFileMenu` hook; M-theme contrast helper ignores alpha and API 31 color edits are mostly
  overridden by v31 resources; A5-P2 startup reconciliation idempotency/retry legacy-alarm
  cleanup and no injected startup IOException/process-death test; detekt-b has no worker-level
  slow-spawn test and wider quiesce-kill outcome window; C2/C3/C4 P2/P3 notes as previously
  documented; A1 old strict backup decoders cannot read new explicit root-mode fields; B/A
  verification P3 edge notes in `OVERNIGHT_REPORT.md`.

### Historical 2026-12-16 critical / blocking issues (status above supersedes)

1. **Unresolved hosted Maestro failures on pushed checkpoint `62017b12`** — historical.
2. **SAF hardening branch `wave3/safdav-verify` is not safe to integrate as-is** — still true
   (see section E).
3. **Device/emulator runtime validation is absent** — superseded: local API 34 emulator
   instrumentation ran overnight; hosted KVM/Maestro/benchmark limits remain.
4. **Release/minified build validation is blocked** by the absent
   `app/.config/android/roundsync.keystore`. Do not weaken signing or replace identity.

### Advisories and known non-blocking gaps

- **Lower-confidence config-import cancellation edge:**
  `ConfigTransferCoordinator.runImportTransaction` commits the import, then cleans preferences
  under `NonCancellable`, but if caller/lifecycle cancellation lands around the return from the
  transaction the activity may not observe the committed success decision or may need to
  refresh on recreation; preference cleanup cancellation is mapped to
  `preferencesCleanupFailed` rather than rollback. This advisory was not fixed in the handoff
  (no P0/P1 data-overwrite finding).
- **Reconnect transaction scope:** interactive reconnect/OAuth intentionally holds
  `ConfigFileCoordinator` for its lifetime. Config-copy validation still runs blocking process
  validation on IO under that lock (cancellation waits until process exit/timeout), and
  reconnect `block` must remain cancellation-cooperative or lock release can be delayed.
- **Remote-secret detection is heuristic:** key-name patterns plus provider `isPassword`
  metadata; unusual provider credential names without that metadata could slip through. A
  restored edit form can require re-entry for a hidden secret key that has no visible option
  field, potentially blocking submission until provider behavior is reviewed on device.
- **Task conflict classification:** a post-failed-update re-read can report generic
  `operation_failed` if the row was deleted or identity changed back between the update and
  re-read. It cannot overwrite newer data. Conflict strings are default-English only.
- **SharedPreferences compatibility mirror remains** for unmigrated readers; full removal
  awaits UI/settings migration and verification.
- **Accessibility translations** were authored to match existing locale terminology and tests
  prevent English fallback, but native-speaker review and TalkBack/large-font device checks
  remain pending. No Compose `ui-test-junit4` dependency was added; tests inspect semantics/
  modifiers and pure state.
- **Share UI restoration** is verified at ViewModel/saved-state level; no instrumented
  Fragment/Activity rotation test drives real `DirectoryViewModel` cancellation, and
  `SharingActivity` pending-upload restoration lacks a dedicated Robolectric saved-state test.
- **Picker/sharing/remote-config rotation** lack on-device instrumentation coverage.
- **Android lint** currently reports 0 errors and 472 warnings per flavor (same reports); do
  not treat warnings as resolved.
- **Detekt boundary suppressions** added in earlier Waves remain on large legacy classes/
  migration boundaries (`MainActivity`, `SyncWorker` boundaries, `RoomDatabaseMigrationTest`,
  etc.); thresholds were not changed. Revisit as architecture work lands.
- **Agent-preserved unintegrated experiments:** `agent6-recovered` Maestro/instrumentation/
  `DirectoryBenchmark` work and `agentF-perf-arch` benchmark work are compile-only and remain
  unintegrated; see `TODO.md` and branch names in section A. Do not integrate without device
  validation and review.

---

## E. Detailed SAF handoff (`wave3/safdav-verify`)

Branch/worktree:

- Branch: `wave3/safdav-verify`
- Worktree: `/var/home/localhost/Documents/Round-Sync-worktrees/safdav-verify` (clean)
- HEAD: `c77ca9b9` (`Harden SAF rollback verification and recovery reporting`), parent
  `8b4207dd` (`Verify persisted SAF content before replacing originals`), both above pushed base
  `f7f5b3e2`.
- **Not pushed, not integrated into main.** Main currently contains Wave 2 SAF work
  (`30c88a6c`, `1821fd5c` / `a1e4eaf0`) plus its tests; `wave3/safdav-verify` is a much larger
  hardening pass (4495 insertions across 9 files in `c77ca9b9`, plus earlier 8b4207dd) and was
  deliberately left local because correctness remains incomplete.

Reported completed work in the branch:

- Persisted-content verification/fingerprinting before replacing originals, staged backup/
  rollback/recovery reporting, content backup for source restoration, richer location/error
  diagnostics, presence probing states, and deterministic fixture tests. All prior P0/P1/P2
  findings from the earlier SAF review received targeted implementation and tests.
- Validation actually run on this branch: full `:safdav:testDebugUnitTest` — 206 tests,
  0 failures, 0 errors, 0 skipped (`DocumentsContractAccessTest` 74, `SafDAVServerTest` 57,
  `SafFileAccessTest` 71, `XmlResponseSerializationTest` 4). `:safdav:lintDebug` passed before
  the final small production DCA patch and was **not rerun after** that patch. `ktlintChanged`
  was skipped (no changed Kotlin). No Android build/emulator/device validation and no hosted CI
  on this branch.

Residual correctness findings to remediate before any integration:

1. **Source content backup can be deleted when source restoration failed.**
   `DocumentsContractAccess` `finally` blocks delete `sourceContentBackup` whenever
   `preserveSourceContentBackup[0]` is false (`DocumentsContractAccess.java:478-481` and
   `660-663`); the preservation flag is only set in the narrow path where `sourceRestored` is
   true and content restore fails. If rollback cannot confirm/restore source content
   (`sourceRestored == false`), the backup file may be the only surviving copy but is still
   cleaned up. `rollbackRenameWithBackup`/`rollbackMoveWithBackup` must retain the backup when
   source restoration is not verified and report its location.
2. **`SafDAVServer.rollbackNewMove` reports unknown backup state as unavailable/missing.**
   The final backup location check treats `sourceBackupCreated` as present without a fresh probe
   and only appends "Source backup remains..." when `presence(sourceBackupUri) == PRESENT`
   (`SafDAVServer.java:780-782`, `798-805`, `838-840`). A final probe of `UNKNOWN` is conflated
   with absence, and diagnostics can omit/misstate a retained backup. Use explicit
   PRESENT/ABSENT/UNKNOWN reporting and retain-location text for all possible states.
3. **`SafFileAccess` replacement backup deletion is not post-probed.**
   Successful `delete()` return values are assumed to mean the backup is gone at
   `SafFileAccess.java:333-342`, `643-652`, `1209-1219`, and `1587-1596`; no follow-up
   `treeWalk`/exists probe confirms the backup path is actually absent before clearing the
   retained-backup flag. Providers can report success without removal; post-probe and report
   retained backup state if still present.
4. **Staging cleanup may delete the only staged copy after failed/inconclusive rollback.**
   `rollbackDestinationReplacement` and replacement rollback paths call
   `cleanupStagingChecked(stagingUri, stagingName)` even when `recoveryFailure != null`
   (`SafFileAccess.java:775`, `1364`, `950-986`). When rollback is failed or probes are
   inconclusive, cleanup should retain/report the staged copy rather than deleting recoverable
   data.
5. **`stageBackupRename` partial-copy backup reporting is inaccurate.**
   If a provider partially copies/renames while staging the destination backup and the recovery
   rename leaves copies in multiple locations or probes are `UNKNOWN`, the error location
   selection at `DocumentsContractAccess.java:735-825` can misreport where the previous
   destination remains. It needs unambiguous location/probe reporting and tests for
   partial-copy/rename provider behavior.
6. **Dead duplicate rollback branch in `SafFileAccess.rollbackRenameReplacement`.**
   `DocumentsContractAccess.java`/`SafFileAccess.java` rollback logic contains a final
   `else if (!sourceSafe)` branch (`SafFileAccess.java:1702-1704`) that is unreachable because
   the preceding `!sourceSafe && !sourceRenamed` and `!sourceSafe && sourceRenamed` branches
   cover all cases. Remove/reconcile it and add a test for the intended fallback rather than
   leaving a misleading dead branch.
7. **Type/directory detection cannot distinguish unknown from false.**
   `DocumentsContractOperations.isDirectoryDocument` and `DocumentsContractAccess.isDirectory`
   return `false` on query/meta exceptions (`DocumentsContractAccess.java:183-191`,
   `839-848`) instead of an explicit UNKNOWN tri-state; callers may treat a directory as a file
   after a probe failure. Make type detection explicit and fail safely.
8. **Android provider-specific behavior is unvalidated.** All validation uses fixture document
   providers; real DocumentsProvider behavior (auto-rename/copy/rename return semantics,
   lingering backups, missing/unknown metadata, API 23 fallback) needs emulator/device testing
   and independent review before integrating. The branch's report also noted that previous
   `:safdav:lintDebug` was not rerun after the final DCA patch.

Recommended SAF next step: create a fresh reviewed branch from current main (or cherry-pick
the two branch commits after resolving against main), fix findings 1–7 with focused
failure-injection tests, rerun `:safdav:testDebugUnitTest`, `:safdav:lintDebug`,
`:safdav:detekt` if configured, `ktlintChanged`, both flavors/APK relevant gates, and
device/emulator provider scenarios, then request an independent review. Do not integrate
`c77ca9b9` as-is and do not delete the preserved branch/worktree.

---

## F. Sync/persistence handoff

- **Sync durability/recovery:** `InitialSyncCompletionStore` commit failures are handled
  explicitly, failed marker replacement preserves the previous durable marker, and the recovery
  guard returns `MATCH`/`NO_MATCH`/`READ_ERROR`; unreadable markers fail closed as
  `PersistenceFailed` rather than proceeding as if not initialized. Direction promotion/update
  paths remain conditional and covered by `BidirectionalSyncStateManagerTest`,
  `InitializationRecoveryGuardTest`, `SyncDirectionTransitionTest`, and
  `SyncWorkerPostSyncTest`.
- **Task editor CAS:** `TaskDao.updatePreservingDirection` remains direction-omitting but now
  predicates on all seven identity fields; `updateTaskIfIdentityCurrent` includes direction
  and uses the same identity predicate. `DatabaseHandler`/`LocalDataRepository` route to the
  atomic SQL. `FakeDataRepository` mirrors CAS. The `DataRepository` interface defaults remain
  read-then-write for test/custom adapters and are documented as non-atomic; production uses
  `LocalDataRepository`.
- **Editor save semantics:** `TaskEditorViewModel.persistTask` returns `Boolean`; failed
  preserve/conditional updates report an error and emit no `Finished`. Identity changes on
  incremental bisync reset direction 6 → 5. Conflict classification on a zero-row update
  re-reads the row; newer identity/direction is never overwritten; retry stays blocked until
  explicit `reload()` succeeds. `TaskEditorErrorPresentation.kt` renders the conflict message
  and reload action independent of `errorMessageRes`; conflict state is preserved across
  filter refresh/delete, setters, and failed saves. Tests:
  `TaskEditorSyncIdentityConflictTest`, `TaskEditorSqliteConflictTest`,
  `TaskDirectionUpdateTest`, `TaskEditorScreenTest`.
- **Config/prefs persistence:** `ConfigBackupManager` stages/validates ZIP/config, rolls back
  under `NonCancellable`, reports rollback failure, clears DataStore keys absent from a restored
  legacy backup, and preserves old backup compatibility. `SettingsStore` uses the one-way v1/v2
  legacy migration marker and write-through SharedPreferences compatibility mirror; v2
  consumers (`noProxyHosts`, `serveAllowRemoteAccess`) are backed up and validated.
  `RemoteListState`/`RemoteListViewModel` preference writes are serialized and dispatched off
  main where they wait on transactions; `LocalAliasManager` resolves desired aliases inside
  the config transaction and persists captured snapshots with pin/rename preservation and
  rollback on failure/cancellation. Lower-confidence cancellation edge and reconnect-lock
  caveats are listed in section D; `ConfigTransferCoordinator`/`ConfigFileCoordinator` comments
  document the allowed lock order (`transactionMutex -> settingsLock -> preferencesLock` or
  `transactionMutex -> fileLock`; leaf locks never wait on other coordinator locks).
- **Historical 2026-12-16:** no database schema change was made in that handoff (Room version
  7). Overnight A1 adds Room schema version 8 via `MIGRATION_7_8` (`task_remote_root_mode`);
  `RoomDatabaseMigrationTest` (10 tests) now lives in `:core:data:testDebugUnitTest` and
  passes, covering migration paths through version 7.
- **Do not regress:** preserve `SYNC_BIDIRECTIONAL_INITIAL` direction 5 / incremental 6
  persisted values, failed-save non-closing behavior, reload conflict presentation, and backup
  compatibility. Add tests whenever touching these paths; run sync/core/app suites and keystore-
  blocked release validation note remains in section D.

---

## G. UI/architecture handoff

### Overnight 2026-12-17 status (supersedes the historical "still legacy" list below)

- Compose Material 3 shell/drawer/scaffold and `ExplorerChrome` bridge are integrated and
  hosted Maestro-verified on `4e089f05`; Compose explorer (`ec7c4a3b`/`94f00f7d`) owns the
  list/rows/anchored menus/full-filename semantics/scroll retention with off-main sorting and
  safe thumbnail cleanup. Hidden legacy compatibility chrome and `FileExplorerFragment`
  host glue persist for existing test/Maestro selectors.
- Shared `RoundSyncHostTheme` unifies 28 hosts (`3267185e`/`89196124`, follow-up `5fd56275`):
  dynamic color disabled, in-app dark setting, contrast/heading/disabled semantics tests.
- M-polish (`533b2bc5`, `04c05e6f`, `885f39f5`), M-onboarding (`72e26024`, `e9126a40`,
  `beb794f1`), M-hosts (`23fb18ec`, `4cae189b`, `ac25927c`, `f1700277`), and C5
  (`716d4295`, `08e83f24`, `126709f4`) migrate logs/settings/task/trigger/onboarding/remotes
  and move picker/sharing preflight and listing off main with failure-aware generations.
- Share/picker host cleanup (`336a6a35`/`d31e6396`) removes legacy picker XML layout,
  `SwipeRefreshLayout` and `BreadcrumbView` host wiring; shared Compose
  `RoundSyncBreadcrumbRow` provides heading/selected/state-description/click semantics and
  Material 3 pull-to-refresh with host tests.
- Still legacy/follow-up: `MainActivity` compatibility chrome and `FileExplorerFragment` host
  glue; SharedPreferences compatibility mirror readers; VCP/RCD larger decomposition; no
  Navigation Compose or `ui-test-junit4` added (do not add without dependency-verification
  review); TalkBack/large-font/adaptive and on-device Compose rotation review pending.

### Historical 2026-12-16 detailed handoff notes

- **Completed/extracted:**
  - `app/.../shell/`: `ShellNavigation.kt`, `StartupCoordinator.kt`,
    `ConfigTransferCoordinator.kt`, `ConfigImportViewModel.kt`, `HostContracts.kt`, with pure
    tests and host interfaces replacing concrete Activity casts. Back with drawer open now
    consumes and closes the drawer (instead of also dispatching default back); drawer
    import/export starts the flows. These are intentional behavior changes codified in
    `ShellNavigatorTest`/contract tests; confirm with product if needed.
  - Config lifecycle: `ConfigImportViewModel` rotation recovery and `ConfigTransferCoordinator`
    transaction/cleanup semantics as described above.
  - Compose Material 3 screens from earlier phases remain: design system, library credits,
    filter editor, About/changelog/contributors, settings hub/categories, task list, trigger
    list, local/remote pickers, remote list/provider picker/remote config form, shared
    dialogs/share destination bar, task/trigger editors, Share destination UI, remote folder
    picker state, accessibility fixes.
  - Share destination state/events and saved-state handling; picker state/restoration and path
    contract; remote-config edit loading/secrets state; task list direction accessibility;
    localized `a11y_*` strings.
- **Still legacy / not migrated:**
  - `MainActivity` still hosts the legacy XML/AppCompat shell (`app_bar_main.xml` toolbar,
    drawer/content layout) and `FileExplorerFragment` remains the legacy RecyclerView/state
    host; no Navigation Compose dependency was added. `MainActivity` retains detekt
    `LargeClass`/suppression debt pending shell split.
  - `LoadScreen`/onboarding and some settings/remote dialog hosts still use legacy XML or
    `ComposeView` containers; SharedPreferences compatibility mirror readers remain.
  - Explorer state reducer/ViewModel + Compose explorer (Step 3 of
    `docs/architecture-migration.md`) and Compose shell/`ExplorerChrome` bridge (Step 2) are
    not implemented; explorer tests added are contract/listing/sorting/restoration coverage,
    not full migration.
- **Structural goal and contracts:** follow `docs/architecture-migration.md`. Keep
  `MainActivity`/`FileExplorerFragment`/shared shell layouts under one coordinated owner; keep
  `RemoteConfig/**`, SAF/VCP/RCD, CI/build, and benchmark ownership boundaries; preserve
  startup precedence, config import/export dialogs/actions, `MAIN_ACTIVITY_START_*` actions,
  drawer/pinned-remote back-stack behavior, explorer sort/search/selection/move/result/
  restoration contracts, picker `REQUEST_KEY`/`RESULT_PATH` result paths (`/remoteName` root,
  `/folder` nested), Share destination result/upload/breadcrumb/rotation behavior, and
  provider/SPEC contracts.
- **UI validation gaps:** device/Compose runtime semantics, TalkBack, large font/adaptive
  layouts, actual Activity/Fragment rotation, and Maestro flows remain pending or failing
  (section I). Do not add `ui-test-junit4` or Navigation Compose without a separate
  dependency-verification review.

---

## H. Validation evidence

### 2026-12-19 final-tree evidence (`2a12f0d7`; fresh full validation passed)

- **Fresh quick gates**: `tools/validate.sh quick` passed on `4b89c09b` (`quick13`, 558s),
  `ae99f148` (`quick14`, 627s), `2555b823` (`quick15`, 614s), `ccc6962d` (`quick16`, 581s)
  and `e17cb225` (`quick17`, 593s). `quick17` ran app OSS/RS (302 suites / 2,104 tests each),
  `:core:data` 8/49, `:core:process` 5/72, `:feature:explorer` 5/37, `:safdav` 4/295, all
  0 failures/errors/skipped, plus detekt/ktlintChanged and shell/Python/Maestro-host harnesses.
  Logs under `build/local-validation/quick13`–`quick17` and `/tmp/opencode/main-quick*.log`.
- **Fresh full run `full1` on `e17cb225`**: base steps passed (preflight, shell-syntax,
  git-diff-check, python-tools-tests, validation-scope-tests, maestro-host-checks); failed in
  `jvm-tests-fresh` `:app:testOssDebugUnitTest` on
  `DirectoryViewModelListingTest.newerLoadCancelsInFlightRequestAndItsDestroyedProcessCannotPublish`
  (`IllegalStateException: Dispatchers.Main is used concurrently with setting it`,
  `TestMainDispatcher.resetMain` while canceled listing coroutine resumed on Main; 2,104 tests,
  1 failed). Later full steps did not run. Test-only fix `6790a186` captures the active job in
  both cancellation tests and awaits `Job.invokeOnCompletion` before `resetMain`; 5 repeated
  fresh targeted `--rerun` runs passed (`/tmp/opencode/s13-repro-listing-fixed-1..5.log`),
  `:app:detekt ktlintChanged` passed, `git diff --check` clean, independent review found no
  blocking findings.
- **Fresh full run `full2` on `6790a186`**: passed `preflight`, `shell-syntax`,
  `git-diff-check`, `python-tools-tests`, `validation-scope-tests`, `maestro-host-checks`,
  `jvm-tests-fresh` (10m22s, 2,104 app tests per flavor), `static-kover-lint-fresh` (12m18s),
  `debug-apks-fresh` (2m17s), `androidtest-benchmark-assemblies-fresh` (4m20s),
  `native-build-fresh`, `native-reassembly`, `verify-native-oss`, `verify-native-rs`,
  `instrumentation-oss`, and `instrumentation-rs`. It failed only `maestro-flows`
  (`smoke`, `local-files`, `remotes` passed; `tasks` failed asserting edited task title
  `"RS E2E Copy Task Edited"` visible and `triggers` cascaded). Root cause: stale
  `remember(state.tasks, state.remoteFilterId)` cache in `TaskListScreen` due to id-only
  `Task` equality, plus one-line ellipsis on Task/Trigger/Log rows.
- **Fix `2a12f0d7` validation**: targeted Robolectric tests
  (`TasksTriggersWave8UiTest` same-id edit propagation and `AdaptiveLayoutRegressionTest`
  17 tests incl. task/trigger/log wrapping) passed; `:app:detekt ktlintChanged` passed;
  independent review mergeable with only Low advisories. Direct five-flow Maestro run after
  rebuilding the x86_64 debug APK passed `smoke`, `local-files`, `tasks`, `triggers`,
  `remotes`; then fresh `full3` passed all 17 steps on `2a12f0d7` (2,457s total):
  `preflight` (0s), `shell-syntax` (0s), `git-diff-check` (0s), `python-tools-tests` (2s,
  35 tests), `validation-scope-tests` (0s, 19 tests), `maestro-host-checks` (6s, 17 tests),
  `jvm-tests-fresh` (623s; app OSS/RS 302 suites/2,108 tests each, `:core:data` 8/49,
  `:core:process` 5/72, `:feature:explorer` 5/37, `:safdav` 4/295; all 0
  failures/errors/skipped), `static-kover-lint-fresh` (739s; detekt, ktlintChanged, Kover
  OSS/RS verify, lint OSS/RS), `debug-apks-fresh` (138s), `androidtest-benchmark-assemblies-fresh`
  (261s), `native-build-fresh` (42s), `native-reassembly` (59s), `verify-native-oss` (0s; all
  four ABIs + universal minimum PT_LOAD alignment 16384), `verify-native-rs` (0s; same),
  `instrumentation-oss` (31s; 27 reported, 16 KB startup test skipped on 4 KB image),
  `instrumentation-rs` (32s; same), and `maestro-flows` (524s; all five flows passed:
  `smoke` 1m23s, `local-files` 2m3s, `tasks` 1m44s, `triggers` 1m30s, `remotes` 1m30s).
  Logs: `build/local-validation/full3`.
- **Visual evidence**: baseline screenshots `/tmp/opencode/s13/baseline-shots/{current,main,shell}.png`;
  post-change screenshots `/tmp/opencode/s13/post-shots/{s13-main,s13-search,s13-trigger-time}.png`
  captured on the `2a12f0d7` APK (shell/remotes, active search results, trigger time picker).
  Performance measurements remain desktop-JVM-only (`docs/perf-search-s13.md`; no device
  claims).
- **Performance measurements** (`docs/perf-search-s13.md`, desktop JVM workers only, not
  device): indexed search filtering 48 items 0.0024→0.0013 ms/query (1.86x) and 1024 items
  0.0235→0.0114 ms/query (2.07x) vs legacy control in the same branch run, bytes/query
  1,156→387 and 24,549→7,216; sort path unchanged with existing comparator speedups 1.4x–4.3x.
  Caveats: short independent JVM runs show warm-up variance; baseline legacy control was slower
  on 1024 items (0.0343–0.0352 vs 0.0235 ms/query); no timing thresholds asserted.
- **Not run/pending**: release/minified signed builds (no keystore), 16 KB runtime device test,
  device Macrobenchmark, real SAF provider scenarios, TalkBack/localization device review.
  Hosted CI permanently unavailable/disabled; `.github/workflows` untouched.

### 2026-12-18 owner-requested stop final-tree evidence (`d4d19888`; historical; full run pending)

- `tools/validate.sh` was added in `8eea99eb` (amended after review) and documented in
  `docs/testing.md`. `tools/validate.sh quick` passed at 10:02 UTC in 4m16s on the initial
  script version (preflight, shell syntax, git diff check, Python tools 35 tests,
  validation-scope 19 tests, Maestro host checks 11 tests, incremental detekt/ktlintChanged/six
  JVM test tasks).
- Final `tools/validate.sh full` on `d4d19888` started at 10:06 UTC. Base steps passed fresh:
  preflight, shell-syntax, git-diff-check, python-tools-tests, validation-scope-tests,
  maestro-host-checks. `jvm-tests-fresh` was still running when the owner requested push-and-stop
  at ~10:10 UTC; the process group was terminated (exit 143). All remaining full steps
  (fresh six JVM tasks, detekt/ktlintChanged/Kover/lint, debug APKs, AndroidTest/benchmark
  assemblies, native 16 KB strict verification, instrumentation OSS/RS, five Maestro flows)
  and the new `d4d19888` test assertion are **pending** on this tree. Run
  `tools/validate.sh full` before further development/merge; do not claim it passed.
- Independent review of the polish/script changes found two P2 script failure-path bugs
  (subshell errexit masking multi-command failures; preflight_common return ignored), fixed
  in `8eea99eb`; follow-up review confirmed both resolved and no new P1/P2. P3 advisories
  remaining: no direct pointer/IME/banner-wrap layout regression assertions; APK hash mismatch
  after native rebuild is informational while strict 16 KB verification gates.
- Historical full validation on earlier `b1ab02d3` (all gates fresh and passing) remains
  below; `4256acd2` changed only compact-dialog interaction/header layout, banner wrapping,
  test assertions, and removed a lint warning; `04c89f6b`/`d4d19888` add onboarding tests;
  `8eea99eb` is the local validation script.

### 2026-12-18 continued session final-tree evidence (`b1ab02d3`, fresh; historical)

All gates were executed fresh after the final commit `b1ab02d3` (logs under `/tmp/opencode/`):
- Six JVM tasks `--rerun-tasks -x :rclone:buildAll` (`lead-jvm-fresh2.log`): **BUILD SUCCESSFUL
  in 5m09s**, 205/205 tasks executed. `:app:testOssDebugUnitTest` and `:app:testRsDebugUnitTest`:
  **227 suites / 1672 tests** each, 0 failures/errors/skipped; `:core:data` 8/49;
  `:core:process` 5/72; `:feature:explorer` 4/32; `:safdav` 4/295; all 0 failures/errors/skipped.
- Static/Kover/lint `--rerun-tasks -x :rclone:buildAll` (`lead-static-kover-lint-fresh2.log`,
  `KTLINT_BASE=4e089f05`): **BUILD SUCCESSFUL in 6m39s**, 372/372 tasks executed. `detekt` (all
  five module tasks), `ktlintChanged`, Kover XML/HTML/Verify OSS+RS, lint OSS+RS all fresh and
  passed. Lint: **0 errors / 467 warnings** each (2 info; +2 warnings vs prior tree are
  `MissingTranslation` for two new onboarding strings). Kover instruction/line/branch: `:app`
  OSS 69.67/72.95/59.65%, RS 69.67/72.95/59.64%; `:core:data` 80.21/84.41/62.18;
  `:core:process` 87.70/85.99/66.67; `:feature:explorer` 92.31/90.15/83.06; `:safdav`
  63.37/68.44/56.77. Threshold/config unchanged; no new baseline entries.
- Debug builds fresh (`lead-assemble-debug-fresh2.log`, `--rerun-tasks --max-workers=1 -x
  :rclone:buildAll`): **BUILD SUCCESSFUL in 2m41s**, 182/182 tasks executed; OSS/RS each five
  APKs (four ABIs + universal).
- AndroidTest/benchmark assemblies fresh (`lead-assemble-tests-bench-fresh2.log`): **BUILD
  SUCCESSFUL in 4m37s**, 495/495 tasks executed.
- Native fresh (`lead-native-fresh2.log`): `:rclone:buildAll --rerun-tasks` **BUILD SUCCESSFUL
  in 40s**, 8/8 tasks; split OSS/RS reassembly after clearing generated JNI/APK outputs succeeded
  in 27s each (5/4 executed, 141 up-to-date; APK SHA-256 hashes identical before/after). Strict
  `tools/verify_native.py ... --require-16k` exited 0 for OSS and RS, minimum PT_LOAD alignment
  **16384** for all four ABIs + universal APKs. (Earlier combined OSS+RS reassembly hit known
  4096m daemon memory pressure; per-flavor split passed.)
- Python/shell fresh: tools unittest discovery **35 tests OK** (`lead-python-tools2.log`),
  validation-scope **19 passed** (`lead-validation-scope2.log`), Maestro host checks **11
  passed** (`lead-maestro-host2.log`), `bash -n .maestro/run.sh` and `git diff --check` clean.
- Instrumentation API 34 `tests34` (`lead-connected-oss2.log`, `lead-connected-rs2.log`):
  `connectedOssDebugAndroidTest` **26 tests, 0 failures, 0 errors, 1 skipped** (28s);
  `connectedRsDebugAndroidTest` **26 tests, 0 failures, 0 errors, 1 skipped** (27s). Skip is
  `NativeStartupTest.startsOn16kPages` on 4 KB image.
- Maestro CLI 2.6.1 full `.maestro/run.sh` on final OSS x86_64 APK (`lead-maestro-fresh2.log`):
  all five flows passed (`smoke` 1m22s, `local-files` 2m01s, `tasks` 1m42s, `triggers` 1m31s,
  `remotes` 1m29s) with host/crash/ANR checks clean.
- Visual/IME evidence: `/tmp/opencode/rs-blue-ui-screenshots/` before/after dark/light/large-font/
  landscape time dialogs and retained-scroll dark editor return; IME pre/post
  `/tmp/opencode/ime-landscape-dialog.png` and `/tmp/opencode/time-dialog-ime-fix2.png`.
- Emulator restored to portrait 1080x2340 @ 440 dpi, `font_scale=1.0`, auto-rotation on,
  `user_rotation=0`, system night mode 1; probe DB rows cleared by app data clear before
  instrumentation/Maestro.
- Not run / blocked: release/minified builds (absent keystore), hosted Actions (disabled),
  16 KB runtime image, device Macrobenchmarks, real DocumentsProvider SAF scenarios,
  TalkBack/localization device review.

### 2026-12-18 prior session final-tree evidence (`ff91b4ef`; historical)

All final gates were executed fresh on code tree `ff91b4ef` (logs under `/tmp/opencode/logs/`):
- Six JVM tasks `--rerun-tasks -x :rclone:buildAll` (`fix5-jvm-fresh.log`): **BUILD SUCCESSFUL
  in 5m 20s**, 205/205 tasks executed. `:app:testOssDebugUnitTest` and `:app:testRsDebugUnitTest`:
  **222 suites / 1644 tests** each, 0 failures/errors/skipped; `:core:data` 8/49;
  `:core:process` 5/72; `:feature:explorer` 4/32; `:safdav` 4/295; all 0 failures/errors/skipped.
- Static/Kover/lint `--rerun-tasks -x :rclone:buildAll` (`fix5-static-only-fresh.log`):
  **BUILD SUCCESSFUL in 7m 24s**, 292/292 tasks executed. `detekt` (all five module tasks),
  `ktlintChanged` (`KTLINT_BASE=4e089f05`), Kover XML/HTML/Verify OSS+RS, and lint OSS+RS all
  executed fresh and passed. Lint: **0 errors / 465 warnings** each. Kover instruction/line/branch:
  `:app` OSS 69.18/72.67/59.42%, RS 69.18/72.67/59.43%; `:core:data` 80.21/84.41/62.18;
  `:core:process` 87.70/85.99/66.49; `:feature:explorer` 92.31/90.15/83.06; `:safdav`
  63.37/68.44/56.77 (app values fresh on `ff91b4ef`; module values from generated evidence-only
  reports on module sources unchanged since `cab352f3`). Threshold/config unchanged.
- Debug builds fresh (`fix5-debug-assemble-fresh.log`, `--rerun-tasks --max-workers=1 -x
  :rclone:buildAll`): **BUILD SUCCESSFUL in 2m 47s**, 182/182 tasks executed; OSS/RS each five
  APKs (four ABIs + universal).
- AndroidTest/benchmark assemblies fresh (`fix5-testbench-assemble.log`): **BUILD SUCCESSFUL in
  4m 45s**, 495/495 tasks executed (`assembleOssDebugAndroidTest`, `assembleRsDebugAndroidTest`,
  `assembleOssBenchmark`, benchmark OSS/RS).
- Native fresh (`fix5-native-fresh.log`): `:rclone:buildAll --rerun-tasks` **BUILD SUCCESSFUL in
  41s**, 8/8 tasks; reassembly (`fix5-reassemble-after-native.log`) **16s** (1 executed, 185
  up-to-date; APK hashes unchanged). Strict `tools/verify_native.py ... --require-16k` exited 0
  for OSS and RS, minimum PT_LOAD alignment **16384** for all four ABIs + universal APKs.
- Python/shell fresh: tools unittest discovery 35 OK (`fix5-py-harness.log`), sync harness
  standalone 28 OK (`fix5-sync-harness.log`), validation-scope 19 passed (`fix5-scope-test.log`),
  Maestro host checks 11 passed (`fix5-maestro-host-test.log`), `bash -n .maestro/run.sh` and
  `git diff --check` clean.
- Instrumentation API 34 `tests34` (software GPU): `connectedOssDebugAndroidTest` **26 tests, 0
  failures, 0 errors, 1 skipped** (`fix5-connected-oss.log`, 36s); `connectedRsDebugAndroidTest`
  **26 tests, 0 failures, 0 errors, 1 skipped** (`fix5-connected-rs.log`, 29s). Skip is
  `NativeStartupTest.startsOn16kPages` on a 4 KB image.
- Maestro CLI 2.6.1 full `.maestro/run.sh` on final OSS x86_64 APK (`fix5-maestro.log`): all
  five flows passed (`smoke` 1m24s, `local-files` 2m03s, `tasks` 1m42s, `triggers` 1m32s,
  `remotes` 1m29s) with host/crash/ANR checks clean.
- JVM microbenchmark fresh (`fix5-microbenchmark.log`): `DirectoryOrganizerMicrobenchmark`
  passed; non-device desktop JVM: 48-item sorts 1.43x–2.23x faster, 1024-item sorts 1.41x–2.67x
  faster, allocations reduced. Device Macrobenchmark pending.
- Visual matrix: before/after pairs `build/maestro-compare/{pair-*.png}`; fixed-build matrix
  screenshots under `build/maestro-matrix/` (wide, large font, rotation, keyboard-open, light/dark,
  normal editor, picker/indicator) inspected. Dark-theme flow captured four themed screens then
  stopped at back-to-editor `Title` assertion due to retained scroll position; separate
  `trigger-dark` passed. Emulator restored to portrait 1080x2340 @ 440 dpi, font_scale 1.0,
  rotation 0, Follow System Theme.
- Operational note: a combined `--rerun-tasks` build including both split-APK package tasks
  OOM'd Gradle `ApkFlinger` at 4096m daemon heap; the split fresh runs above passed with no
  repo test/threshold/config changes.

### Overnight 2026-12-17 final-tree evidence (`7f03bb04`; historical checkpoint)

- Fresh `--rerun-tasks` six JVM test tasks (`-x :rclone:buildAll`): **BUILD SUCCESSFUL in
  4m31s**, 205/205 tasks executed. App OSS and RS each **196 suites / 1506 tests**, 0 failures,
  0 errors, 0 skipped; `:core:data` 8 suites / 49 tests; `:core:process` 5 suites / 72 tests
  (includes new `awaitDiagnosticReaderReportsTimeoutUntilBlockedReaderExits`);
  `:feature:explorer` 4 / 32; `:safdav` 4 / 295; all 0 failures/errors/skipped.
- Static/Kover/lint/assemblies combined: **BUILD SUCCESSFUL in 3m4s**, 742 tasks (81
  executed, 661 up-to-date). `ktlintChanged` (`KTLINT_BASE=4e089f05`) executed fresh in the
  combined run and in a separate `detekt ktlintChanged --rerun-tasks -x :rclone:buildAll` run
  (24s, 10/10 actionable tasks executed on `7f03bb04`). Combined-run module detekt tasks were
  UP-TO-DATE; the separate rerun executed all five module detekt tasks fresh on `7f03bb04` and
  passed (no weighted findings). No detekt config/threshold changes and no new baseline
  entries; only 11 stale onboarding baseline entries were pruned in `72e26024`. Both
  `koverVerify` tasks fresh pass (threshold unchanged); measured coverage `:app` OSS
  66.40/70.29/57.16%, RS 66.40/70.29/57.13%, `:core:data` 80.21/84.41/62.18, `:core:process`
  87.51/85.88/66.32, `:feature:explorer` 92.31/90.15/83.06, `:safdav` 63.37/68.44/56.77
  (instruction/line/branch). Both lint debug variants fresh pass: **0 errors / 472 warnings**
  each. OSS/RS debug and app OSS benchmark executed; OSS/RS androidTest and benchmark module
  assemblies UP-TO-DATE.
- Earlier fresh `:rclone:buildAll --rerun-tasks` (Go 1.24.13) on `d31e6396` **BUILD SUCCESSFUL
  in 42s**, 8/8 tasks; after removing stale generated JNI intermediates/APK outputs, reassembly
  succeeded in 26s (9 executed, 173 up-to-date) and remains valid because no native/rclone
  source changed. Strict `tools/verify_native.py ... --require-16k` re-ran on the freshly
  rebuilt `7f03bb04` OSS and RS debug APKs and exited 0 with minimum PT_LOAD alignment **16384**
  for all four ABIs and universal APKs.
- Local API 34 emulator (`tests34`, x86_64, 4 KB pages): `connectedOssDebugAndroidTest` and
  `connectedRsDebugAndroidTest` each **26 tests, 0 failures, 0 errors, 1 skipped**
  (`NativeStartupTest.startsOn16kPages` requires a 16 KB image); BUILD SUCCESSFUL in 26s/25s.
- Fresh Python/shell checks on `7f03bb04`: 35 Python tests OK (`verify_native` 7 +
  `sync_reliability` 28), validation-scope 19 passed, Maestro host checks 11 passed,
  `.maestro/run.sh` `bash -n` and `git diff --check` clean.
- Local Maestro CLI 2.6.1 full `.maestro/run.sh` on the API 34 emulator passed all five flows
  (`smoke`, `local-files`, `tasks`, `triggers`, `remotes`) and host/crash/ANR checks on the
  final `7f03bb04` APK.
- Hosted checkpoint `1fbcb777` (code `d31e6396`): Android validation `49963628257` failed only
  the reader-thread shutdown race in `StreamingProcessTest` fixed in `733d910b`; Maestro
  `49963628308` **failed** at `2026-12-17T03:12:49Z` in `smoke` with missing `.*:id/next`
  because the Compose onboarding migration removed legacy AppIntro resource IDs, cascading into
  later flows; fixed in `fbea8a45` with package-qualified legacy resource IDs on the Compose
  onboarding screen, `testTagsAsResourceId`, explicit `ids.xml` IDs, and tests (`7f03bb04`
  moves the helper to satisfy detekt without behavior change). Published `a96c7daf` hosted
  Maestro `49971125269` passed; Android validation `49971125076` attempt 1 failed with a
  Gradle daemon disappearance during `:app:testOssDebugUnitTest` (no assertion failure), and
  attempts 2/3 were canceled/superseded. The CI-only runner-memory follow-up lowers the
  7000–11999 MiB Gradle heap to 2560m (two reviews approved; local cold OSS unit tests under
  `-Xmx2560m` passed in 3m41s, 122/122 tasks). Hosted runs on `57695868` all passed:
  Android validation `49978899648`, Maestro `49978899616`, dependency verification
  `49978899658`; a docs-only commit after `57695868` records those results.
- Pending/blocked: release/minified builds (absent keystore), 16 KB runtime image, device
  benchmarks/traces, real SAF provider scenarios, TalkBack/large-font review.

### Historical 2026-12-16 validation evidence

Environment: local container wrapper `/tmp/opencode/gradle-task.sh` sets JDK
`$HOME/android-tools/jdk-17.0.20.1+1`, Android SDK, and `flock` serialization. Go for native
builds was `/tmp/opencode/go/bin` (Go 1.24.13). Logs below are ephemeral `/tmp` unless a
command/result is recorded here. Only claims actually run are listed; cached/up-to-date results
are labeled.

### Full integrated validation on code tree `4bdf9d26` (2026-12-16)

Command:

```bash
KTLINT_BASE=62017b12 timeout 1800 /tmp/opencode/gradle-task.sh \
  :app:testOssDebugUnitTest :app:testRsDebugUnitTest \
  :core:data:testDebugUnitTest :core:process:testDebugUnitTest \
  :feature:explorer:testDebugUnitTest :safdav:testDebugUnitTest \
  detekt ktlintChanged \
  :app:koverXmlReportOssDebug :app:koverHtmlReportOssDebug :app:koverVerifyOssDebug \
  :app:koverXmlReportRsDebug :app:koverHtmlReportRsDebug :app:koverVerifyRsDebug \
  :core:data:koverXmlReportDebug :core:data:koverHtmlReportDebug \
  :core:process:koverXmlReportDebug :core:process:koverHtmlReportDebug \
  :feature:explorer:koverXmlReportDebug :feature:explorer:koverHtmlReportDebug \
  :safdav:koverXmlReport :safdav:koverHtmlReport \
  :app:assembleOssDebug :app:assembleRsDebug \
  :app:lintOssDebug :app:lintRsDebug \
  :app:assembleOssDebugAndroidTest :app:assembleRsDebugAndroidTest \
  :app:assembleOssBenchmark :benchmark:assembleOssBenchmark :benchmark:assembleRsBenchmark \
  -x :rclone:buildAll
```

Result: **BUILD SUCCESSFUL in 6m 7s**, 742 actionable tasks: 319 executed, 136 from cache,
287 up-to-date (`EXIT:0`).

- `:app:testOssDebugUnitTest`: executed fresh — 108 suites, **616 tests**, 0 failures,
  0 errors, 0 skipped.
- `:app:testRsDebugUnitTest`: executed fresh — 108 suites, **616 tests**, 0 failures,
  0 errors, 0 skipped.
- `:core:data:testDebugUnitTest`: UP-TO-DATE on unchanged module sources — **23 tests**,
  0 failures/errors/skipped (result files from earlier successful run on unchanged sources).
- `:core:process:testDebugUnitTest`: UP-TO-DATE — **6 tests**, 0 failures/errors/skipped.
- `:feature:explorer:testDebugUnitTest`: UP-TO-DATE — **18 tests**, 0 failures/errors/skipped.
- `:safdav:testDebugUnitTest`: UP-TO-DATE — **126 tests**, 0 failures/errors/skipped.
- `detekt`: root tasks `:app:detekt`, `:core:data:detekt`, `:core:designsystem:detekt`,
  `:core:process:detekt`, `:feature:explorer:detekt` were UP-TO-DATE in this combined run;
  the targeted validation immediately after `4bdf9d26` executed and passed `detekt` and
  `ktlintChanged` (plus the four affected app test classes) with `BUILD SUCCESSFUL in 39s`.
- `ktlintChanged` with `KTLINT_BASE=62017b12`: executed fresh, passed.
- Kover XML/HTML reports generated for `:app` OSS/RS, `:core:data`, `:core:process`,
  `:feature:explorer`, `:safdav`; `:app:koverVerifyOssDebug` and `:app:koverVerifyRsDebug`
  executed and passed (existing minValue 4 threshold, not lowered). Measured coverage from
  generated XML: `:app` OSS and RS identical instruction **23.54%**, line **29.03%**,
  branch **25.77%**; `:core:data` 72.95% / 79.57% / 45.09%; `:core:process` 97.98% / 98.82% /
  65.38%; `:feature:explorer` 90.95% / 90.80% / 73.75%; `:safdav` 55.97% / 56.35% / 46.90%.
  Module-level verify gates are not configured beyond app; reports are evidence only.
- `:app:lintOssDebug` and `:app:lintRsDebug`: executed fresh, passed — **0 errors, 463
  warnings** each (identical report content).
- `:app:assembleOssDebug`, `:app:assembleRsDebug`,
  `:app:assembleOssDebugAndroidTest`, `:app:assembleRsDebugAndroidTest`,
  `:app:assembleOssBenchmark`, `:benchmark:assembleOssBenchmark`,
  `:benchmark:assembleRsBenchmark`: all completed successfully. Note: the combined run ran
  before the fresh native rebuild below and its packaged debug APKs initially contained stale
  `app/lib` binaries (alignment 4096), reported as warnings by `:app:verifyOssNative`. After
  rebuilding `app/lib`, stale `merged_jni_libs`/`merged_native_libs`/`stripped_native_libs`
  intermediates also caused Gradle to package the old binaries until those intermediates and
  APK outputs were deleted. See the fresh native/APK section for the final verified APKs.

### Fresh native build and strict 16 KB packaged APK verification (final tree)

The repository's generated `app/lib/*/librclone.so` files are gitignored and were stale from
before native commit `6f627c29` (alignment 4096). A fresh build was run after validation:

```bash
PATH="/tmp/opencode/go/bin:$PATH" timeout 1200 /tmp/opencode/gradle-task.sh \
  :rclone:buildAll --rerun-tasks
# remove stale packaging outputs before reassembling:
rm -rf app/build/intermediates/merged_jni_libs \
  app/build/intermediates/merged_native_libs \
  app/build/intermediates/stripped_native_libs \
  app/build/outputs/apk/oss/debug app/build/outputs/apk/rs/debug
PATH="/tmp/opencode/go/bin:$PATH" timeout 1200 /tmp/opencode/gradle-task.sh \
  :app:assembleOssDebug :app:assembleRsDebug
PYTHONDONTWRITEBYTECODE=1 python3 tools/verify_native.py \
  app/build/outputs/apk/oss/debug --require-16k
PYTHONDONTWRITEBYTECODE=1 python3 tools/verify_native.py \
  app/build/outputs/apk/rs/debug --require-16k
```

Results:

- `:rclone:buildAll --rerun-tasks`: **BUILD SUCCESSFUL in 41s**, 8 actionable tasks:
  8 executed; regenerated all four `app/lib/<abi>/librclone.so` files at 2026-12-16 00:11.
- Reassembly after clearing stale intermediates: **BUILD SUCCESSFUL in 29s**, 186 actionable
  tasks: 9 executed, 177 up-to-date. `:app:verifyOssNative` reported **16384** minimum PT_LOAD
  alignment for all four ABIs in every OSS split/universal APK.
- Strict `tools/verify_native.py ... --require-16k`: exit 0 for both OSS and RS; all split
  (`armeabi-v7a`, `arm64-v8a`, `x86`, `x86_64`) and universal APKs report minimum PT_LOAD
  alignment **16384**.
- Important operational note: after rebuilding native binaries, Gradle can consider existing
  `merge*NativeLibs`/package outputs up-to-date. Remove the listed generated intermediates/APK
  outputs (or run a clean equivalent) before strict packaging verification; never commit
  generated `.so`/APK artifacts.

### Fresh test/static commands recorded earlier on same code tree

- After `4bdf9d26`:
  `KTLINT_BASE=62017b12 timeout 600 /tmp/opencode/gradle-task.sh
  :app:testOssDebugUnitTest --tests 'ca.pkay.rcloneexplorer.config.LocalAliasManager*'
  --tests 'ca.pkay.rcloneexplorer.shell.ConfigImportViewModelTest'
  --tests 'ca.pkay.rcloneexplorer.RemoteConfig.*' detekt ktlintChanged -x :rclone:buildAll`
  → **BUILD SUCCESSFUL in 39s** (128 tasks, 7 executed, 121 up-to-date).
- The full validation above ran after the same commit with no source edits; only
  documentation changed for this handoff.

### Not run / unavailable evidence

- Android instrumentation (`connectedOssDebugAndroidTest` / RS) was not run locally (no
  emulator/KVM); hosted Android validation skips device instrumentation on this runner.
- Maestro flows were not run locally (no AVD); hosted results are in section I.
- Device macrobenchmarks (`connected*Benchmark`), actual startup/directory-load/scroll/memory
  traces, and native `NativeStartupTest.startsOn16kPages` on a 16 KB system image were not run.
- Release/minified builds were not run (no backing keystore).
- SAF branch validation is only the branch-local results in section E; no integration or
  Android device validation of SAF branch.

---

## I. Current CI failures and hosted status

### 2026-12-18 permanent workflow decision: GitHub Actions disabled; local validation authoritative

- **Owner decision (2026-12-18, permanent):** GitHub Actions has been disabled for this
  repository by GitHub, and the owner has chosen to continue development without it. Stop
  investigating Actions availability, do not dispatch workflows or attempt reactivation, do
  not contact GitHub Support, and do not wait for hosted validation. Existing
  `.github/workflows/*` and `.github/scripts/*` files are preserved unchanged for potential
  future use.
- **Authoritative quality gate:** `tools/validate.sh quick` during development and
  `tools/validate.sh full` before handoff. Full mode runs sequentially with log capture,
  failure reporting, and a summary table: shell/Python harnesses, six JVM test tasks,
  detekt/ktlintChanged, Kover reports/verification, OSS/RS lint, OSS/RS debug APK builds,
  AndroidTest/benchmark assemblies, native rclone build plus strict 16 KB packaging
  verification, connected instrumentation OSS/RS, and all five Maestro flows. Independent
  review remains a required pre-merge check (AGENTS.md). Local fresh checks are the validation
  of record; report separately what ran, what was cached, and what remains pending.
- **Historical hosted context (do not investigate):** latest observed runs remain on
  `1355e8d1`: Android validation `50187778824` failure
  (https://github.com/blesser663/Round-Sync/actions/runs/50187778824), Maestro UI smoke
  `50187778934` success (https://github.com/blesser663/Round-Sync/actions/runs/50187778934).
  Pushes for `a2604c2f`/`b1ab02d3` created 0 runs/check-runs; manual dispatch returned
  HTTP 422 "Actions has been disabled for this repository." No repository settings were
  changed and no dummy commits were pushed. Last fully hosted-green checkpoint remains
  `57695868` (`49978899648`, `49978899616`, `49978899658`).

### 2026-12-18 prior hosted investigation notes (`b1ab02d3`; historical only)

### 2026-12-18 prior session hosted status (`ff91b4ef`; historical)

- Latest observed hosted runs on pushed `1355e8d1`:
  - Android validation `50187778824` **failure** (https://github.com/blesser663/Round-Sync/actions/runs/50187778824):
    `OnboardingActivityTest.v1ToV2UpgradeResetsOptInShowsUpdateSlideAndCompletes`,
    `ExplorerStateScrollTest.remotePickerEmptyAndErrorStatesScrollToReachContentInCompactLandscape`,
    then `:app:testOssDebugUnitTest` exceeded its 8-minute timeout after 1367 tests. Root causes
    were addressed locally in `26722a46`, `4738c048`, `c7399b49`, `66bd288a` (Robolectric
    lifecycle/DataStore/lock/startup-recovery isolation, multi-launch animated test split,
    global `SuspendedInfiniteAnimationPolicy` + stale recomposer cancellation).
  - Maestro UI smoke `50187778934` **success**
    (https://github.com/blesser663/Round-Sync/actions/runs/50187778934).
- For `cab352f3` and final `ff91b4ef`, pushes created **no hosted runs** (API query by
  `head_sha=ff91b4ef...` returned 0 runs). Manual workflow dispatch at `2026-12-18T03:15:26Z`
  returned `HTTP 422: Actions has been disabled for this repository.` (permissions API still
  reported `enabled: true`). Hosted validation of final `ff91b4ef` is therefore
  **pending/unavailable**; local fresh evidence in section H is the validation of record. Last
  fully hosted-green checkpoint remains `57695868` (`49978899648`, `49978899616`, `49978899658`).
- Release/minified signed builds remain blocked by absent keystore; hosted self-hosted
  instrumentation still skips without KVM.

### Overnight 2026-12-17 hosted status (historical checkpoint)

- On published baseline `4e089f05`: hosted Maestro UI smoke `49927629566` **passed** (all five
  flows and task host check); Android validation `49927629725` **failed** only the four
  `RemoteListDialogsTest` tests due to test main-dispatcher isolation, fixed in `94ed3dd6`.
- Published checkpoint `1fbcb777` (code `d31e6396`): Android validation `49963628257` **failed**
  only `StreamingProcessTest.repeatedAndConcurrentDestroyAreIdempotentAndBounded` (reader-thread
  shutdown race; fixed in `733d910b`); Maestro `49963628308` **failed** at
  `2026-12-17T03:12:49Z` in `smoke` with missing `.*:id/next` because Compose onboarding removed
  legacy AppIntro resource IDs, cascading into later flows (fixed in `fbea8a45`).
- Published checkpoint `a96c7daf` (code tree `7f03bb04`) fast-forwarded
  `origin modernization/2026` from `1fbcb777` at `03:52:15Z` (remote HEAD verified with
  `git ls-remote`). On `a96c7daf`, hosted Maestro `49971125269` passed (15m58s); Android
  validation `49971125076` attempt 1 failed at 04:12:32Z when the Gradle daemon disappeared
  during `:app:testOssDebugUnitTest` on the 7.8 GiB self-hosted runner (no test assertion
  failure), attempt 2 hung >25m and was canceled, and attempt 3 was superseded by the
  CI-only runner-memory hardening follow-up commit. That commit changes
  `.github/scripts/runner-limits.sh` (2560m Gradle heap for 7000–11999 MiB runners), was
  approved by two independent reviews, passed local `bash -n` and cold OSS unit tests under
  `-Xmx2560m` (3m41s, 122/122 tasks), and triggered Android validation, Maestro, and
  dependency verification (because `.github/scripts/**` changed). That commit `57695868` was
  pushed fast-forward at `04:50:56Z`; all three hosted runs passed:
  - Android validation `49978899648` (job `android` 04:54:11–05:13:09Z, 18m58s; runner
    `BUILD_ARGS` showed `-Xmx2560m`; JVM tests 3m43s BUILD SUCCESSFUL; static/ktlint/Kover
    gates 1m BUILD SUCCESSFUL; OSS/RS assemble + Android lint 12m58s BUILD SUCCESSFUL; 16 KB
    packaging verification passed; "Record successful full validation" ran; Android 34
    instrumentation skipped because KVM is unavailable).
  - Maestro UI smoke `49978899616` (job `smoke` 16m22s, 04:50:59–05:07:21Z).
  - Verify dependency chain `49978899658` (job `verify-dependencies` 2m52s, "No offending
    libs found").
  A docs-only commit after `57695868` records these results and changes Markdown only.
- Local API 34 emulator instrumentation ran on the integrated tree (results in `PROJECT_STATE.md`
  / `OVERNIGHT_REPORT.md`); hosted self-hosted instrumentation limitation remains as below.

### Historical 2026-12-16 hosted failures (resolved before overnight baseline)

Latest pushed checkpoint at historical handoff start: `62017b12` (same code as before the 20
integrated commits; not the final handoff tree).

| Workflow | Run | Result |
| --- | --- | --- |
| Verify dependency chain | `49653745756` | success |
| Android validation | `49653745671` | success (self-hosted; device instrumentation step skipped because KVM is unavailable; JVM/static/APK/lint passed) |
| Maestro UI smoke (runs smoke + `local-files`, `tasks`, `triggers`, `remotes` via `.maestro/run.sh`) | `49653745705` | **failure** |

Maestro `49653745705` evidence (no target-app crash/ANR found):

- `smoke`: passed.
- `local-files`: failed assertion `"Select destination" is visible` after selection/move flow.
  Root cause inspected in `app_bar_main.xml`: the toolbar's custom `LinearLayout` uses
  `match_parent` height/width and the Toolbar title is effectively zero-width; fix the toolbar
  layout/title visibility without weakening the assertion.
- `tasks` flow itself passed, but host verification failed: timed out waiting for task
  transfer/success log and missing `/sdcard/roundsync-task-file.txt`. Root cause traced to old
  picker behavior where `initialPath="/"` overwrote `currentPath` and returned `"//"`, producing
  a malformed remote target for the path alias. Picker fix `c2bc145a` is integrated on main but
  not yet hosted-verified.
- `triggers`: failed `Element not found: Text matching regex: Save Trigger`. Root cause
  inspected in `TriggerBasicsSection`: `stringResource(R.string.trigger_name)` is
  `"Description"` and is used both as the non-editable section header and the editable field
  label, causing duplicate/ambiguous semantic targets; also suspected navigation/back close
  behavior from the duplicate target. Unfixed on main; need an unambiguous field/section label
  or test selector and re-run full flow without weakening assertions.
- `remotes`: passed.
- Run ended with `4 validation step(s) failed`.

Latest fully hosted-green baseline remains **`469a8dc8`** (code identical to docs commit
`d2a06d08`): Android validation `49553192108` passed, Maestro UI smoke `49553191935` passed,
dependency verification `49553071473` passed on `d2a06d08`. `900c8bda` is not fully verified
(hosted Maestro `49545506732` failed on launcher ANR; later fixed by ANR handling).

Hosted CI for the final handoff documentation commit was triggered by the push; retrieve its
run IDs from
`gh run list --branch modernization/2026 --limit 5 --json databaseId,name,headSha,status,conclusion,url`.
The handoff itself is docs-only; no source behavior changed after `4bdf9d26`. Do not describe
the final docs commit as fully hosted-green until those runs complete and pass.

---

## J. Unpublished/local-only work

- **2026-12-19 session:** final source/test tree `2a12f0d7` pushed fast-forward to
  `origin modernization/2026` (local/remote SHA `2a12f0d70019254bcd83808580b8e6e15728c880`,
  tree `34f67ce71a49e003569a06b0d8c948d2be3214e3` verified; docs-only handoff commit
  follows), plus preserved local `s13/*` worktrees/branches at their reviewed commits
  (`shell ae99f148`, `sharing 602d788c`, `perf e9ef5497`, `adaptive f039f95b`).
  `.tmp-mockups/` untouched/uncommitted; generated build/test artifacts ignored. No
  unpublished source edits.
- **2026-12-18 owner-requested stop:** final source/script/tests commits are `4256acd2`
  (compact dialog dismissal/header polish, banner wrapping, dialog bounds/callback test),
  `04c89f6b` (keep-saved onboarding upgrade-reset test), `8eea99eb` (`tools/validate.sh` with
  review P2 fixes), and `d4d19888` (updateAttempts assertion); pushed fast-forward, docs update
  follows. Final `d4d19888` full validation is pending (interrupted at owner request). Preserved
  branches/worktrees untouched; `.tmp-mockups/` untouched/uncommitted; generated untracked
  `.kotlin/` build cache metadata is not committed.
- **2026-12-18 earlier continued-session handoff (historical):** no unpublished source edits;
  code `b1ab02d3` pushed fast-forward; docs commit pushed. Preserved branches/worktrees
  untouched; `.tmp-mockups/` untouched/uncommitted.
- **2026-12-18 prior session:** no unpublished source edits; final code `ff91b4ef` is pushed
  fast-forward and worktree clean. Only the docs-only handoff commit is local until pushed.
  Preserved branches/worktrees untouched; `.tmp-mockups/` untouched/uncommitted.
- **Not integrated content requiring work:** `wave3/safdav-verify` `c77ca9b9` (section E).
- **Preserved unintegrated experiments:** `agent6-recovered` `6f72d24f` (recovered Maestro
  flows/fixtures/instrumentation/`DirectoryBenchmark`; compile-only, emulator/device
  unverified), `agentF-perf-arch` `241693cc` (benchmark determinism/plan; compile-only, P2),
  plus all older `agent*`, `preserved/*`, `phase3/*`, and `wave2/*` local branches listed in
  section A. Their content may already be duplicated/superseded on main by cherry-picks; do
  not assume a source branch is unmerged merely because its SHA is not an ancestor.
- **No unpublished source edits:** main worktree was clean at handoff; all integrated code is
  committed and fast-forward push only. Generated `.so`/APK/build artifacts were not committed.
- **Preserved worktree cleanliness:** inspect with `git worktree list` and
  `git -C <path> status --short --branch`; all were clean at handoff. Do not delete branches,
  worktrees, or `/tmp` paths without explicit owner approval; commits remain retrievable from
  the main repo object database.

---

## K. Recommended next sequence

### 2026-12-19 session priorities (historical)

1. **Full validation is complete on final source/test tree `2a12f0d7`:** fresh `full3` passed
   all 17 gates (section H), and the tree was pushed fast-forward with local/remote SHA/tree
   verified. Push the docs-only handoff commit and verify remote; do not redo the completed
   slices or rerun full validation unless further source changes are made.
2. **Platform/device gates** (unchanged): release/minified signed builds (external keystore
   absent), 16 KB runtime `NativeStartupTest.startsOn16kPages`, device Macrobenchmarks/traces,
   real DocumentsProvider SAF scenarios, TalkBack/large-font/localization device review.
3. **Low/advisory follow-ups (optional, non-blocking)**: key `TaskRemoteFilter` fallback
   options on `state.revision` (or derive directly) and remove the latent
   `TriggerEditorScreen` `remember(state.tasks)` cache; clean up `LogScreen` title-overflow/
   reveal plumbing made mostly dead by wrapping titles; add a `TasksViewModel` test asserting
   `revision` increments on refresh/copy/delete; optional stronger long-title overflow
   assertions in `AdaptiveLayoutRegressionTest`; clear pre-existing descendant/accessibility
   focus when the sharing modal scrim activates; harden `ConfigImportViewModelTest`
   production-dispatcher completion if it flakes.
4. **Preserve** `.tmp-mockups/`, preserved branches/worktrees, contracts, and test/threshold/
   signing completeness. Fast-forward push only; never force-push, rewrite published history,
   or merge to `master`; GitHub Actions remains disabled and workflows untouched.

### 2026-12-18 continued session priorities (historical)

1. **Continue using the local authoritative gate:** run `tools/validate.sh quick` during
   development and `tools/validate.sh full` before every handoff/push checkpoint; read
   `docs/testing.md` for the exact coverage and environment overrides. Do not investigate
   GitHub Actions availability, dispatch workflows, or wait for hosted runs (permanent owner
   decision in section I); preserve existing workflow files for potential future use.
2. **Platform/device gates:** release/minified builds with secure keystore, 16 KB runtime
   `NativeStartupTest.startsOn16kPages`, device Macrobenchmarks/traces, real DocumentsProvider
   SAF scenarios, TalkBack/large-font/localization device review.
3. **Low-priority polish/follow-ups:** add direct IME-inset assertions if an emulator/UI test
   host becomes available, and keep the compact dialog header and onboarding banner wrapping
   covered when layout constraints change.
4. **Preserve** `.tmp-mockups/`, preserved branches/worktrees, contracts, and test/threshold/
   signing completeness. Fast-forward push only; never force-push or merge to `master`.

### 2026-12-18 prior session priorities (`ff91b4ef`; superseded by above)

1. **Re-run hosted validation for final `ff91b4ef` once GitHub Actions is available:**
   Android validation (`50187778824` failure causes were fixed locally in `26722a46`/
   `4738c048`/`c7399b49`/`66bd288a`), Maestro (`50187778934` last passed on `1355e8d1`), and
   dependency verification if applicable. Do not claim hosted green for `ff91b4ef` until runs
   exist and pass.
2. **Device/platform validation:** device Macrobenchmarks/traces (JVM microbenchmark results
   are non-device only), 16 KB runtime `NativeStartupTest.startsOn16kPages`, release/minified
   builds with secure keystore, real DocumentsProvider SAF scenarios, TalkBack/large-font/
   localization device review. Note the dark-theme matrix flow's back-to-editor `Title` selector
   assumption (editor retains scroll position).
3. **Low-priority advisories:** settings lock reset old-writer cancellation/join; failed
   onboarding opt-in write UI/storage consistency; global/order-dependent Compose reset policy;
   pull-to-refresh progress semantics at rest (hide semantics if desired); keep Robolectric
   activity launches lean for the `pids.max=2048` container; avoid concurrent split-APK
   packaging under the 4096m daemon heap for `--rerun-tasks` runs.
4. **Preserve** `.tmp-mockups/`, preserved branches/worktrees, contracts, and test/threshold/
   signing completeness. Fast-forward push only; never force-push or merge to `master`.

### Overnight 2026-12-17 priorities (historical)

1. **Hosted verification is complete** for CI-hardening commit `57695868` on
   `origin modernization/2026`: Android validation `49978899648`, Maestro UI smoke
   `49978899616`, and dependency verification `49978899658` all passed. Focus next on
   remaining P3 advisories, device/SAF/accessibility validation, and release-readiness
   follow-ups; if the 7.8 GiB self-hosted runner fails again, add operational swap or narrow
   the heap change. Never describe pending/running hosted runs as green.
2. **Review remaining P3/advisory items in section D**: Compose UI-level menu/scroll/long-name
   tests, TalkBack/large-font review, A5 startup-failure injection test, worker slow-spawn
   test, and documented C2/C3/C4/SAF advisories. Preserve all existing tests/thresholds.
3. **Platform/device validation**: hosted/local KVM instrumentation and Maestro, device
   macrobenchmarks/traces, 16 KB runtime `NativeStartupTest.startsOn16kPages`, and real
   DocumentsProvider SAF scenarios; release/minified validation remains blocked on the absent
   keystore.
4. **Follow-up architecture**: VCP projection/cache/listing and RCD session decomposition;
   remove legacy compatibility chrome once device/Maestro replacements exist; remove obsolete
   adapters/preferences/resources only after reference verification. Preserve result/path/
   navigation contracts and `.tmp-mockups/` privacy.
5. **Before any push:** run the full local gate on the final tree, label fresh/cached/up-to-date
   evidence, fast-forward push only to `origin modernization/2026`, verify remote HEAD with
   `git ls-remote`. Never merge to `master`, force-push, or publish WIP branches/private assets.

### Historical 2026-12-16 sequence (completed/superseded)

1. **Start from the pushed handoff HEAD on `modernization/2026`** in a clean worktree. Read
   `PROJECT_STATE.md`, `TODO.md`, `MODERNIZATION.md`, `docs/architecture-migration.md`,
   `docs/testing.md`, and this file before editing. Keep the contract/safety rules in section A.
2. **Close hosted Maestro failures first** (on main/new commits, one issue at a time with
   targeted screenshots/artifacts and no assertion weakening):
   - fix legacy toolbar title layout/visibility for `"Select destination"` and verify
     `local-files`;
   - resolve trigger `Description` duplicate semantics/selector and verify `triggers`
     (including Save Trigger validation/edit/copy/delete);
   - verify picker path fix (`c2bc145a`) end-to-end for `tasks` and `/sdcard/roundsync-task-file.txt`;
   - rerun hosted Android validation, dependency verification, and all five Maestro flows;
     record exact run IDs/results.
3. **Remediate SAF handoff branch `wave3/safdav-verify`** per section E, add deterministic tests
   for each residual gap, run SAF JVM/lint/format/full relevant Android build and provider/device
   scenarios, request independent review, and only then fast-forward integrate validated
   commits. Keep the preserved branch/worktree until resolved.
4. **Address advisory correctness items in section D** using tests first: `ConfigTransferCoordinator`
   cancellation/decision return around committed import, reconnect lock/validation
   cancellation behavior, remote-secret hidden-field/provider behavior, conflict classification
   edge, and any remaining suppression cleanup. Do not change thresholds or signing.
5. **Continue UI/architecture migration** per `docs/architecture-migration.md` Steps 2–6:
   Compose shell/ExplorerChrome, immutable explorer state/ViewModel plus Compose explorer,
   remaining legacy screens/settings mirror cleanup, share/picker rotation instrumentation, and
   accessibility device review. Use one coordinated shell/explorer owner and preserve result/
   navigation contracts.
6. **Validate platform/device work on KVM/device infrastructure:** instrumentation, Maestro
   extended flows, macrobenchmarks/traces, and `NativeStartupTest.startsOn16kPages` on a 16 KB
   page-size Android image; release/minified validation remains blocked on the absent keystore.
7. **Before any push:** run the full local gate (all six JVM suites, detekt, ktlintChanged vs
   previous pushed SHA, Android lint both variants, Kover reports + app verify, fresh native
   build, debug APK assemblies + strict `tools/verify_native.py --require-16k`, androidTest and
   benchmark assembly), distinguish fresh/cached/up-to-date evidence, then fast-forward push
   only to `origin modernization/2026` and verify remote HEAD. Never merge to `master` without
   explicit approval, never force-push, and never publish releases/sensitive files.

No further implementation or branch/worktree modifications were performed after the handoff
stop request. Await explicit instruction to resume development.
