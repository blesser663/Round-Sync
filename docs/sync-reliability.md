# WebDAV sync reliability: host measurements and fixes

This document records reproducible host measurements of Round Sync's
production rclone invocation against a fault-injecting local WebDAV server,
the defects confirmed by those measurements, and the corresponding fixes.

## How to use these results

This is a historical host study. It tests rclone against WebDAV. The Android
app separately checks [manual task approvals](architecture-migration.md#scope-of-manual-approval)
before launch. Reproduce an unexpected transfer from the [same entry point](android-boundaries.md)
and use the [transfer tests](testing.md#manual-transfer-review) to distinguish a
rejected request from a native process failure. For current evidence see
[project state](../PROJECT_STATE.md).

## Environment and scope

- Base revision: `aa729112` (`wave6/sync-reliability`), with the fixes in
  that experiment (`6f8a6cdc` and follow-up commits).
- Host: Fedora 43, Linux amd64, Python `3.14.7`.
- rclone: project pin `1.71.0` (`gradle.properties`). The original host
  measurements below used a host build from the v1.71.0 source
  (`rclone 1.71.0-extract`). The pinned host validation section adds results
  from the official Linux amd64 release binary (`rclone v1.71.0`,
  `os/arch: linux/amd64`, `go1.25.0`), downloaded from
  `https://downloads.rclone.org/v1.71.0/rclone-v1.71.0-linux-amd64.zip`
  (archive SHA-256
  `3ddbcfd535ef2e6eb00cd006831766537f1fef1c8baeed1ee4632e7bcc699e93`,
  binary SHA-256
  `5f48f53cec590e3c61c22c6b4a3368b12b74fd791cfc9b110182a14922f4b07c`)
  and stored at `/tmp/opencode/bin/rclone-1.71.0`. Pass the executable with
  `--rclone` or `RCLONE_BIN`. Neither host binary is the Android
  NDK-packaged binary.
- The harness mirrors `RcloneProcessRunner` / `RcloneFileSystem`: `--config`,
  `--cache-chunk-path`, `--cache-db-path`, `--transfers 1`, `--stats=1s`,
  `--stats-log-level NOTICE`, `--use-json-log`, optional `--checksum` and
  `--filter`, and `TMPDIR=<cache>`. Modern runs omit
  `RCLONE_LOCAL_NO_SET_MODTIME`; legacy runs force it to model Android < 7
  (SDK < 24). Harness runs set `HOME=<workdir>/home`, `TZ=UTC`, and
  `LANG=C.UTF-8` only to isolate bisync config/cache state and make listings
  deterministic. Production `RcloneProcessRunner.getRcloneEnv()` does not set
  `HOME`, `TZ`, `XDG_CACHE_HOME`, or `LANG`; it sets proxy variables,
  `TMPDIR=context.cacheDir`, and the legacy modtime flag only on SDK < 24.
  Production always passes `--config` explicitly, and passes
  `--cache-chunk-path`/`--cache-db-path` set to `context.cacheDir` to configure
  the cache backend's storage paths. Those flags do not set `--cache-dir`:
  bisync's default workdir is `<cache-dir>/bisync`, where rclone's cache dir
  is `os.UserCacheDir()/rclone` (`$XDG_CACHE_HOME/rclone` or
  `$HOME/.cache/rclone` on Unix/Android) with fallback to
  `os.TempDir()/rclone` (`$TMPDIR/rclone`, i.e. `context.cacheDir/rclone` in
  production) when the home/cache-directory lookup fails. The harness sets
  `HOME=<workdir>/home` and `TMPDIR=<workdir>/cache`, so its bisync workdir
  lands under `<workdir>/home/.cache/rclone/bisync`; it also passes
  `<workdir>/cache` to the two cache-backend path flags, matching production,
  not as `--cache-dir`.
- WebDAV configurations use `vendor = other`, `vendor = nextcloud`
  (`nextcloud_chunk_size = 0` to simplify the lab server), and `vendor = owncloud`.
- Scope: standalone rclone behavior and command/environment construction.
  It does not exercise Android's UI, WorkManager scheduling, storage/SDCard
  layer, `chtimes` syscall behavior, app lifecycle, or the packaged binary.
  Timings are single-run loopback measurements and are not Android benchmarks.

## Harness

Files:

- `tools/sync_reliability/webdav_server.py`: stdlib HTTP/WebDAV server with
  PROPFIND timestamp/checksum modes, Range GET, and control-file faults
  (drop GET/PUT bodies, stalls, HTTP errors, delays).
- `tools/sync_reliability/harness.py`: command/environment construction,
  fault injection, request/error parsing, RSS/child sampling, tree hashing,
  and JSON results.
- `tools/sync_reliability/test_harness.py`: stdlib `unittest` checks for the
  WebDAV temporary-file/checksum-cache behavior, bisync session naming,
  scenario validators, and unit helpers. `tools/__init__.py` and
  `tools/sync_reliability/__init__.py` make both test modules discoverable.

Run all scenarios:

```bash
PYTHONDONTWRITEBYTECODE=1 python3 tools/sync_reliability/harness.py \
  --rclone "$RCLONE_BIN" \
  --workdir /tmp/round-sync-harness \
  --scenarios all \
  --output /tmp/round-sync-harness/results.json
```

Run one or more scenarios with `--scenarios unchanged_1k,checksums`.
`--rclone` or `RCLONE_BIN` selects the rclone executable. The default
`--workdir` is `<system-tempdir>/round-sync-harness`; all generated data,
server logs, and caches stay under `--workdir` (outside the repository).
Scenarios: `unchanged_1k`, `unchanged_10k`, `incremental_1pct`, `checksums`,
`timestamp_precision`, `interrupted`, `stall_cancel`, `cancel_restart`,
`interrupted_incremental`, `unicode_nested`, `large_files`, `cancel_recovery`,
`mixed_large_payload`, `equal_size_large_edits`, `missing_metadata`,
`concurrent_triggers`. `bisync_long_lock_renewal` is opt-in and is not included
in `--scenarios all` because it runs for about 2.5 minutes; select it
explicitly.

Generic WebDAV (`vendor = other`) advertises `ModTimeNotSupported` and does
not honor `X-OC-Mtime`; the lab server's PUT therefore uses server current
time unless a vendor that sends/honors `X-OC-Mtime` is selected
(`owncloud`, `nextcloud`, `rclone`, `fastmail`). Timestamp-sensitive bisync
scenarios use `vendor = nextcloud` for that reason. This is a server/vendor
limitation, not a production-workaround claim for arbitrary WebDAV servers.

## Measurements

The reproduction run completed all 12 scenarios without a harness error.
Detailed final validation results were written to a disposable `results.json`
under a workdir outside the repository; the representative measurements are
summarized below. Timings are single-run loopback measurements.

### Unchanged repeats (1,000 and 10,000 small files)

| Dataset | Direction | Exit | GET/PUT counts | Bytes transferred | Time | Peak RSS | Max children | Verification |
|---|---|---:|---|---:|---:|---:|---:|---|
| 1,000 x 1 KiB | upload repeat 1 | 0 | 0 / 0 | 0 | 0.163 s | 57.2 MB | 0 | identical |
| 1,000 x 1 KiB | upload repeat 2 | 0 | 0 / 0 | 0 | 0.122 s | 62.3 MB | 0 | identical |
| 1,000 x 1 KiB | first download | 0 | 1,000 GET / 0 PUT | 1,024,000 B | 10.998 s | 65.6 MB | 0 | identical |
| 1,000 x 1 KiB | download repeat | 0 | 0 / 0 | 0 | 0.163 s | 58.2 MB | 0 | identical |
| 10,000 x 256 B | upload repeat 1 | 0 | 0 / 0 | 0 | 1.067 s | 76.6 MB | 0 | identical |
| 10,000 x 256 B | upload repeat 2 | 0 | 0 / 0 | 0 | 0.765 s | 78.2 MB | 0 | identical |
| 10,000 x 256 B | first download | 0 | 10,000 GET / 0 PUT | 2,560,000 B | 110.149 s | 74.4 MB | 0 | identical |
| 10,000 x 256 B | download repeat | 0 | 0 / 0 | 0 | 1.121 s | 79.2 MB | 0 | identical |

Repeat syncs transferred no payload; listings were one PROPFIND each. The
long first-download times are dominated by per-request loopback/server
overhead in this lab harness (roughly 11 ms per GET), not payload size.

### Same-size incremental edits (1,000 files, 10 changed per batch)

All runs exited 0. "Mismatches" compares SHA-256 of every local and remote file.

| Case | Vendor / environment | Flags | PUTs | Mismatches |
|---|---|---|---:|---:|
| Generic WebDAV | `other`, modern | none | 0 | 10 |
| Generic WebDAV | `other`, modern | `--checksum` | 0 | 10 |
| Nextcloud | `nextcloud`, legacy `RCLONE_LOCAL_NO_SET_MODTIME=true` | none | 0 | 10 |
| Nextcloud | `nextcloud`, modern (flag omitted) | none | 10 | 0 |
| Nextcloud | `nextcloud`, modern | `--checksum` | 10 | 0 |
| Generic WebDAV, size-changing edits | `other`, modern | none | 10 | 0 |

### Inconsistent or absent server checksums (Nextcloud, `--checksum`, 200 files)

| Case | Exit | GET or PUT requests | Errors | Files present / total | Outcome |
|---|---:|---:|---:|---:|---|
| Correct checksums, first download | 0 | 200 GET | 0 | 200 / 200 | identical |
| Correct checksums, repeat | 0 | 0 GET | 0 | 200 / 200 | identical |
| Omitted checksums, first download | 0 | 200 GET | 0 | 200 / 200 | identical |
| Omitted checksums, repeat | 0 | 0 GET | 0 | 200 / 200 | identical |
| Wrong checksums, first download | 1 | 578 GET | 577 | 11 / 200 | `corrupted on transfer: sha1 hashes differ` |
| Wrong checksums, repeat | 1 | 567 GET | 577 | 11 / 200 | fails again |
| Wrong checksums, first upload | 1 | 567 PUT | 577 | 11 / 200 | fails loudly, partial destination |
| Wrong checksums, repeat upload | 1 | 567 PUT | 577 | 11 / 200 | fails again |

Checksum mismatches are not silently accepted: rclone retries, reports the
hash difference, exits nonzero, and leaves a partial destination.

### Timestamp skew (100 files, Nextcloud)

Server PROPFIND timestamps are +2 s ahead of stored mtimes.

| Environment | First download | Download after local mtime -5 s | Upload after local mtime +10 s |
|---|---:|---|---|
| Legacy `NO_SET_MODTIME=true` | 100 GET | 0 GET, 0 PUT | 0 PUT, 0 PROPPATCH |
| Modern (flag omitted) | 100 GET | 0 GET, 0 PUT | 0 PUT, 100 PROPPATCH |

Modern rclone repairs changed timestamp metadata (PROPPATCH on upload) and
skips payload when remote content/hash matches. Legacy disables local modtime
precision, so metadata updates are skipped and equal-sized files are treated
as equal without checking hashes; same-size content changes are covered by the
previous table.

### Interrupted connections and retry exhaustion (20 files, generic WebDAV)

| Fault | Exit | Elapsed | Requests | Injected faults | Errors | Verification |
|---|---:|---:|---|---:|---:|---|
| Three GET drops after 8 KiB | 0 | 0.303 s | 23 GET | 3 `drop_get` | 0 | 20/20 identical |
| Three PUT drops after 4 KiB | 0 | 3.359 s | 8 PUT | 3 `drop_put` | 0 | 5/5 identical |
| Persistent GET drop (unlimited) | 5 | 3.484 s | 319 GET | 300 `drop_get` | 13 | 19/20 files; `file_00001.bin` absent |

The persistent-fault run exhausted 3 attempts (`Attempt 1/3` ... `3/3`) and
reported `unexpected EOF`, `Failed to copy`, and that it was not deleting
files due to IO errors. No partial file content differed from the source;
the failed file was omitted rather than corrupted.

### Stalls, cancellation, and bisync locks

| Case | Exit | Signal / result | Notes |
|---|---:|---|---|
| Production flags, GET response stalled | -9 | harness killed at 8.013 s | timed out by harness; 1 PROPFIND, 1 stall event; no app timeout flags |
| Stalled GET, SIGTERM after 1 s | 143 | exited 0.020 s after signal | graceful cancellation works for responsive rclone |
| SIGSTOP + SIGTERM | still alive | alive 1.5 s after SIGTERM | models a process ignoring SIGTERM; old `destroy()` alone cannot ensure exit |
| Diagnostic `--timeout=1s --low-level-retries=2 --retries=1` | 0 | 1.288 s | 20 GET / 1,310,720 B; diagnostic only, not adopted |
| Bisync stalled PUT, SIGTERM after 1 s (`--max-lock=2m`) | 143 | exited 0.020 s after signal | no lock file left |
| Bisync stalled PUT, SIGKILL after 1 s (`--max-lock=2m`) | -9 | exited 0.020 s after signal | left `.lck` with `TimeRenewed` -> `TimeExpires` exactly +2 min |
| Next incremental with leftover lock | 1 | 0.042 s | `prior lock file found` |
| Next `--resync` with leftover lock | 1 | 0.061 s | `prior lock file found` |
| Incremental after aging lock expiry | 7 | 0.061 s | `Bisync critical error: cannot find prior Path1 or Path2 listings`; `--resync` required |
| Resync after aging lock expiry | 0 | 1.370 s | 60 PUT; sync completes |

Long-running lock renewal check, reproducible with the opt-in harness
scenario:

```bash
PYTHONDONTWRITEBYTECODE=1 python3 -B tools/sync_reliability/harness.py \
  --rclone "$RCLONE_BIN" \
  --workdir /tmp/round-sync-harness-long-lock \
  --scenarios bisync_long_lock_renewal \
  --output /tmp/round-sync-harness-long-lock/results.json
```

The scenario runs `bisync --max-lock=2m --resync` over 105 x 4 KiB files with
a 1.3 s delay on every PUT (generic WebDAV), snapshots the `.lck` file every
5 s, starts a concurrent incremental invocation at 125 s, and hard-stops the
first run at 210 s if it has not exited. The validation run (~138 s) observed
the lock in 28 snapshots from 0.251 s to 135.527 s and renewed at 60.357 s and
120.474 s, moving `TimeRenewed` and `TimeExpires` forward while keeping expiry
about 2 minutes ahead. The concurrent incremental invocation started at
125.233 s and was rejected in 0.026 s (exit 1, `prior lock file found`). The
first run exited 0 at 138.031 s with 105 PUT / 107 PROPFIND and 0 failed
requests, identical 105-file trees, and no lock left after exit. The JSON
output is written to
`--output` (default `<workdir>/results.json`) and includes the command,
parameters, snapshots, concurrent result, lock state, verification, and
server request counts; raw first-run stderr is
`<workdir>/bisync_long_lock_renewal/first_stderr.txt`.

The production command has no explicit `--timeout` or retry flags, so it
relies on rclone defaults (`--timeout` 5 m I/O idle, `--contimeout` 60 s,
`--low-level-retries` 10, `--retries` 3). A shorter timeout was not added
because real slow/large transfers can be misclassified by an arbitrary value.

### Paths, large files, and concurrent invocations

| Case | Result |
|---|---|
| Unicode, spaces, deep nested dirs (6 files) | upload 6 PUT / 174 B, download 6 GET / 174 B, identical; repeats 0 PUT / 0 GET |
| Large files 4 MiB + 16 MiB | upload 2 PUT / 20,971,520 B in 0.142 s; download 2 GET / 20,971,520 B in 0.102 s; identical |
| Large files with 2 mid-stream GET drops | 4 GET total (4 MiB full, 2 MiB + 2 MiB dropped, 12 MiB Range resume), 20,971,520 B total, exit 0, identical |
| Four simultaneous unchanged triggers | all exit 0; 4 PROPFIND, 0 GET/PUT; identical in 0.126 s |
| Four simultaneous triggers adding 20 files | all exit 0; 80 PUT (4 duplicate uploads per file = 81,920 B), 84 PROPFIND; identical in 0.546 s |

The app's `SyncExecutionGate` serializes overlapping work before rclone starts;
the host concurrency case measures unguarded processes to show that separate
invocations can duplicate uploads even without corrupting data.

### Pinned official rclone 1.71.0 host validation (2026-12-17)

All commands used the disposable workdir root
`/var/home/localhost/Documents/roundsync-overnight-2026-12-17/webdav-workdir`
and the pinned binary above; no personal cloud or real data was used.

```bash
PYTHONDONTWRITEBYTECODE=1 python3 -B tools/sync_reliability/harness.py \
  --rclone /tmp/opencode/bin/rclone-1.71.0 \
  --workdir <workdir>/run-all-pinned --scenarios all \
  --output <workdir>/run-all-pinned/results.json

PYTHONDONTWRITEBYTECODE=1 python3 -B tools/sync_reliability/harness.py \
  --rclone /tmp/opencode/bin/rclone-1.71.0 \
  --workdir <workdir>/run-unchanged-10k-pinned --scenarios unchanged_10k \
  --output <workdir>/run-unchanged-10k-pinned/results.json

PYTHONDONTWRITEBYTECODE=1 python3 -B tools/sync_reliability/harness.py \
  --rclone /tmp/opencode/bin/rclone-1.71.0 \
  --workdir <workdir>/run-bisync-long-lock-pinned \
  --scenarios bisync_long_lock_renewal \
  --output <workdir>/run-bisync-long-lock-pinned/results.json
```

`--scenarios all` completed the 12-scenario suite that existed before the
four new scenarios were added, with exit 0, `validation_failures: {}`, and a
sum of scenario wall times of 232.4 s
(`unchanged_1k` 11.7 s, `unchanged_10k` 115.0 s, `incremental_1pct` 3.9 s,
`checksums` 67.4 s, `timestamp_precision` 3.7 s, `interrupted` 7.2 s,
`stall_cancel` 12.9 s, `cancel_restart` 3.7 s, `interrupted_incremental`
5.1 s, `unicode_nested` 0.6 s, `large_files` 0.4 s,
`concurrent_triggers` 0.8 s). Pinned results matched the documented outcomes:
unchanged repeats transferred 0 payload bytes; generic WebDAV and legacy
Nextcloud same-size edits produced 10/10 mismatches with 0 PUT while modern
Nextcloud and `--checksum` produced 10 PUT / 0 mismatches; wrong server
checksums failed loudly (578 GET / 577 errors first download, 567 GET repeat,
567 PUT / 24.661 s upload); interrupted GET/PUT drops recovered and persistent
GET drops exited 5 with 319 GET, 13 errors, and 19/20 files; stalls remained
blocked for 8.028 s under production flags, exited 143 within 0.020 s of
SIGTERM, and ignored SIGTERM while SIGSTOPped; and concurrent unchanged/write
triggers exited 0 with 4 PROPFIND and 80 duplicate PUT / 81,920 B respectively.

The separate `unchanged_10k` run exited 0 with `validation_failures: {}`:
unchanged upload repeats took 1.047 s and 0.584 s with 0 GET/PUT (RSS 81.5 /
80.6 MB); first download took 110.176 s with 10,000 GET / 2,560,000 B and
77.6 MB peak RSS; repeat download took 1.199 s with 0 GET/PUT and 81.6 MB
RSS; max children was 0 in every run; all 10,000-file trees were identical
(SHA-256 manifest
`c24afcb3a65f8d9e31972eb53b0709c7b3de2bda78caf21109be0381cf07cd99`).
The 1,000-file scenario's trees matched at manifest
`0ece507aa641fd1f9442c9689c16148f321a2e582a38f73fd2a8130284babe59`.

Four new pinned scenarios (`--scenarios <name>` with the same binary and
separate workdirs under the same root, all exit 0 and `validation_failures:
{}`):

| Scenario | Measurement |
|---|---|
| `mixed_large_payload` | 1,093 files / 339,738,680 B: one 256 MiB file, 64 x 1 MiB, 1,024 x 4 KiB, 4 deep/Unicode files. Upload 1,093 PUT / 339,738,680 B in 36.935 s, 91.2 MB peak RSS; repeat 0 GET/PUT in 0.224 s; download 1,096 GET (1,092 full + four 206 byte-range GETs for the 256 MiB file) / 339,738,680 B in 12.488 s, 68.4 MB peak RSS; repeat 0 GET/PUT in 0.224 s; download with 2 injected mid-stream GET drops 1,098 GET / 339,738,680 B in 12.428 s, 69.0 MB peak RSS, 2 failed requests, 0 rclone errors, identical. Max children 0 throughout; local, downloaded, resumed-download, and remote manifests all `2a2dd64e3e7322181077539bb2a00c15f53df07f5ef4796161f68076bf634f23`. |
| `equal_size_large_edits` | 512 B and 16 MiB same-size edits, 16 cases (all four vendor/checksum/mtime combinations for both sizes). Generic (`other`) with or without `--checksum`, with mtime changed or preserved: 0 PUT and 1 content mismatch per case (backend advertises `ModTimeNotSupported` and no common hash). Nextcloud without `--checksum`: mtime changed -> 1 PUT / 0 mismatches; mtime preserved -> 0 PUT / 1 mismatch. Nextcloud with `--checksum`: mtime changed or preserved -> 1 PUT / 16,777,216 B and 0 mismatches for the large file. Peak RSS 57.8-64.4 MB, max children 0. |
| `missing_metadata` | PROPFIND omits `getlastmodified`, 20 x 1 KiB files; the validator also enforces 0 GET/bytes during uploads and 0 PUT/bytes during downloads. Nextcloud: upload 20 PUT / 20,480 B in 0.484 s; repeat 0 PUT + 20 PROPPATCH / 0 GET in 0.262 s; download 20 GET / 20,480 B / 0 PUT in 0.262 s; repeat 0 GET / 0 PUT in 0.041 s. Generic: upload 20 PUT in 0.484 s; repeat 0 PUT + 0 PROPPATCH / 0 GET in 0.041 s; download 20 GET / 0 PUT in 0.262 s; repeat 0 GET / 0 PUT in 0.061 s. All 20/20 trees identical; max children 0; peak RSS 57-60 MB for transferring runs. |
| `cancel_recovery` | Validator requires one injected `fault_applied:stall_before_response` per cancelled run. Stalled GET cancelled by SIGTERM: exit 143, 1.027 s total, 0.020 s after signal, 59.0 MB peak RSS; rerun recovered 20 GET / 1,310,720 B in 0.283 s, 20/20 identical (manifest `830d49165076121f27c93d678a5246f5622e9ba3413a54dd8dc99863b1fa7816`). Stalled PUT cancelled: exit -15, 1.028 s total, 0.020 s after signal, 58.5 MB peak RSS; rerun recovered 5 PUT / 163,840 B in 0.243 s, 5/5 identical (`4c169e856b6a3127b94b5bb4bde52af547200e8f69fdbc583cd1da0d05e2ee9f`). Max children 0. |

The opt-in `bisync_long_lock_renewal` re-run with RSS/child sampling
completed in 138.301 s (exit 0, no timeout), observed 28 lock snapshots from
0.253 s to 136.041 s, renewed `TimeRenewed` at 60.575 s and 120.915 s while
keeping expiry about 2 minutes ahead, and rejected the concurrent incremental
invocation at 125.201 s (exit 1, 0.047 s, `prior lock file found`). It
recorded 105 PUT / 107 PROPFIND / 0 failed requests, 0 GET, identical 105-file
trees (manifest
`366044e767f0b35790857f6e958b80a5eacbe58d65188375cdaf1af8b59a9591`), no lock
after exit, 62,784 KB peak RSS, and max children 0.

## Confirmed defects and fixes

### 1. `RCLONE_LOCAL_NO_SET_MODTIME=true` was set on every Android version

Root cause (rclone 1.71.0 source): `backend/local/local.go` returns
`fs.ModTimeNotSupported` from `Precision()` when `NoSetModTime` is set.
`fs.GetModifyWindow` propagates `ModTimeNotSupported`, and
`fs/operations/operations.go` `equal()` returns "equal" for equal-sized files
when the modify window is unsupported, before checking hashes. Thus ordinary
syncs can silently skip same-size edits. The harness reproduced this on
Nextcloud (`0 PUT`, 10/10 mismatches) under the legacy environment versus
`10 PUT`, 0 mismatches with the flag omitted.

Fix: set `RCLONE_LOCAL_NO_SET_MODTIME=true` only when
`Build.VERSION.SDK_INT < Build.VERSION_CODES.N` (API 23 / Android 6).
`rclone#2446` reported Android 6 `chtimes` errors on shared storage and
`rclone#4471` added the `no_set_modtime` backend option for that failure; the
SDK < 24 scope preserves the workaround for the originally affected OS while
restoring modtime precision and content-change detection on modern Android.
Changed `RcloneProcessRunner.kt` and `RcdEnvironment.kt`; updated
`RcloneCollaboratorsTest.kt` and `RcdEnvironmentTest.kt` for modern and
`@Config(sdk = [23])` behavior.

Residual risk: the host harness cannot reproduce Android's `chtimes` syscall
behavior or Android 6 storage. A newer Android device or local mount whose
filesystem rejects `utimensat` (for example some removable/FUSE-backed
storage) may still log or fail a modtime update now that the workaround is
omitted; that case needs real-device testing before further changing the
boundary. Generic WebDAV (`vendor=other`) advertises
`Precision() == ModTimeNotSupported` and `Hashes() == hash.None` by design.
Same-size edits there remain undetectable even on modern Android and even with
`--checksum`, which falls back to size-only when no hash is common. Provider
hash support (Nextcloud/ownCloud OC checksums) or server modtime precision is
required. `--checksum` was not enabled by default because it is already tied
to the task's `md5sum` option and hashing every file adds cost / still cannot
help backends without common hashes.

### 2. Cancellation only requested graceful termination

`Process.destroy()` sends SIGTERM. A child that ignores or stalls on SIGTERM
can keep the worker and its notification/io cleanup blocked indefinitely
(harness: SIGSTOP + SIGTERM still alive 1.5 s later; a stalled HTTP response
ran past 8 s under production flags). On Android,
`Process.destroyForcibly()` is not a reliable SIGKILL: the platform's default
only calls `destroy()`/SIGTERM, so reflection can appear to succeed without
killing an unresponsive child.

Fix in `ProcessWatcher.kt`: keep graceful `destroy()` first so rclone can exit
and release bisync locks. If the child is still alive after
`DEFAULT_DESTROY_GRACE_MILLIS = 1000` ms, `ProcessForceKiller` extracts the
child PID (public `pid()` method when present, private `pid` field walking the
process class hierarchy, then `Process.toString()` parsing `pid=...`) and
sends `Os.kill(pid, SIGKILL)` via API 21+ `android.system.Os`. It returns true
only when SIGKILL delivery succeeded; if PID extraction or the syscall fails,
it falls back to reflective `destroyForcibly()` (API 26+) and then
`destroy()` and reports false. `destroyAndAwaitQuietly` waits off the main
thread for exit during the grace window, escalates, and waits up to a bounded
`FORCE_DESTROY_WAIT_MILLIS = 500` ms; `watchProcess`, `SyncWorker`, and
`EphemeralWorker` await that cleanup before releasing references or starting
the next run. Connectivity callbacks remain non-suspending and use
`destroyQuietly`, which schedules the same escalation on a daemon executor.
The grace is injectable through `watchProcess(..., destroyGraceMillis)` and
the killer is injectable for tests. Added unit coverage in
`ProcessWatcherTest.kt` and a real-process instrumentation test in
`ProcessWatcherInstrumentedTest.kt`.

Evidence: JVM tests cover SIGKILL delivery, PID extraction from method/field/
string forms, fallback ordering, and bounded cancellation. On an API 34
emulator, `ProcessWatcherInstrumentedTest.sigtermIgnoringChildIsKilledAfterGrace`
passed (1 test, 0 failures): a real `sh -c "trap '' TERM; ..."` ignored
SIGTERM, and `destroyAndAwaitQuietly` killed it after the grace window (test
time 0.731 s; suite 1.207 s).

Limitations: if Android hidden-API restrictions block both the private field
and the `toString()` PID (or `Os.kill` fails), only SIGTERM fallbacks remain
and the return value is false, so a child that ignores SIGTERM can survive
the bounded 500 ms force wait; cleanup then proceeds instead of hanging
forever. A process in an uninterruptible kernel state cannot be killed by
SIGKILL either. The 1 s grace is a bounded cleanup window, not a network
timeout; it was chosen to exceed graceful rclone shutdown observed in the lab
(~20 ms) without pinning cancellation.

### 3. Bisync lock expiration defaulted to effectively forever

Source: `cmd/bisync/cmd.go` defaults `--max-lock` to 0 and
`cmd/bisync/lockfile.go` converts 0 to `basicallyforever` (200 years), with
renewal disabled. A SIGKILLed bisync leaves `.lck` that rejects later
incremental and `--resync` runs with `prior lock file found` (harness: exit 1
in ~0.04-0.06 s). `--max-lock` has a 2-minute minimum.

Fix: add `--max-lock=2m` to both initial/incremental bisync commands in
`RcloneFileSystem.buildSyncCommand`; updated `RcloneFileSystemBisyncTest.kt`.
Measured lock metadata now records a 2-minute expiry, renewed every minute;
graceful SIGTERM removes the lock, while a hard kill leaves a lock that stops
blocking after expiry. The long-running renewal/concurrency check above also
confirms renewal while the first run is still active and rejection of a
concurrent run.

Limitation: an immediate retry before the 2-minute expiry still fails with
`prior lock file found`.

### 4. Interrupted incremental bisync required a manual `--resync`

Once an expired lock is ignored after an interrupted incremental run, rclone
1.71.0 without `--recover` exits 7 with
`Bisync critical error: cannot find prior Path1 or Path2 listings, likely due
to critical error on prior run` and requires `--resync`. The harness
`interrupted_incremental` scenario (Nextcloud vendor, 30 x 8 KiB files)
measured:

| Variant | Next incremental after aging lock expiry | Result |
|---|---|---|
| Control without `--recover` | exit 7, 0.041 s, 0 PUT | 3 content differences remain; `Bisync aborted. Must run --resync to recover.` |
| Production incremental with `--recover` | exit 0, 0.182 s, 3 PUT | 0 content differences; trees identical |

`--recover` uses rclone's retained prior listing backup to retry/verify the
interrupted changes without discarding bisync history. The flag is added only
for incremental `SyncDirectionObject.SYNC_BIDIRECTIONAL`; initial
`SYNC_BIDIRECTIONAL_INITIAL` continues to pass `--resync`. Default conflict
handling is unchanged: no `--resilient` or `--conflict-resolve` was added. In
the recovered conflict check, the same filename changed differently on both
sides, the run exited 0, the original filename was absent on both paths, and
both conflict copies (`LOCAL-CONFLICT` and `REMOTE-CONFLICT`, `.conflict1`/
`.conflict2` names) were preserved on local and remote. The clean incremental
baseline also exited 0 with `--recover` present (2 PUT) and without it.

Limitations: per rclone's documented `--recover` semantics, a file synced
successfully in the interrupted run and then changed again before the next
run can be treated as a conflict (handled by preserving both versions rather
than overwriting). Interrupted initial `--resync` still requires a later
`--resync`; this change does not add `--resilient` or automatic lock removal,
so retries inside the 2-minute lock window still fail closed.

### 5. Harness WebDAV temporary files could be listed as remote files

The lab WebDAV server originally wrote in-progress PUT bodies to
`<destination>.rs-harness-tmp-...` and only filtered paths beginning with
`.rs-harness-tmp-`, so an in-progress temporary file in the destination
directory could appear in PROPFIND/COPYTREE results during concurrent or
interrupted operations, and some PUT failure paths were not cleaned up.

Fix in `tools/sync_reliability/webdav_server.py`: write to a hidden sibling
`<dir>/.rs-harness-tmp-<pid>-<thread>-<basename>`, skip that prefix in
directory listings and recursive copies, and remove the temp path in a
`finally` block. `tools/sync_reliability/test_harness.py` verifies hidden
placement, that an in-progress PUT is not listed and commits atomically, and
that an aborted PUT removes its temp file (4 tests passing).

This is a harness-only defect/fix; production rclone does not run this Python
server.

### 6. Harness WebDAV checksum cache could report stale hashes

The lab server cached checksums by `(path, mtime, size)`. An atomic PUT that
replaced a file with different equal-sized content while preserving the
advertised `X-OC-Mtime` (as a timestamp-preserving edit does) created a new
inode but could reuse the previous content's cached SHA-1/MD5 on the next
PROPFIND. With Nextcloud `--checksum`, rclone then reported a false
`corrupted on transfer: sha1 hashes differ` and retried uploads that had
already succeeded. The cache key in `tools/sync_reliability/webdav_server.py`
now includes inode and ctime; `test_checksum_cache_invalidated_when_replaced_with_same_size_and_mtime`
covers the replacement case. This is a harness-only defect/fix, not a
production server or rclone change.

## Tests and validation

Run on the worktree using the shared Gradle wrapper with
`-x :rclone:buildAll`:

- `tools/sync_reliability/harness.py --scenarios all`: the original
  12-scenario suite completed; pinned official v1.71.0 re-run passed
  validation, and the four newly added scenarios were each run individually
  with the pinned binary and passed validation.
- Opt-in `--scenarios bisync_long_lock_renewal`: historical run completed in
  138.031 s and pinned re-run in 138.301 s; both observed 28 lock snapshots,
  renewals at about 60 s and 120 s, rejection of the concurrent invocation at
  about 125 s, 105 PUT / 107 PROPFIND / 0 failed requests, identical trees,
  and no lock left after exit.
- Pinned negative control: `harness.py --rclone /usr/bin/false --scenarios
  unchanged_1k` exited 1 with 8 validation failures, 0 GET/PUT, and
  `left_files=1000 right_files=0`, confirming invalid runs cannot pass.
- `PYTHONDONTWRITEBYTECODE=1 python3 -B -m unittest
  tools/sync_reliability/test_harness.py -v`: 28 tests passed (plus 7 native
  packaging tests in `tools/test_verify_native.py`; 35 tests via
  `unittest discover -s tools -p 'test*.py'`). CI explicitly runs both
  modules in `.github/workflows/lint.yml`. Validator negative tests cover
  cross-direction payload transfers in `missing_metadata`, the injected
  stall-event requirement in `cancel_recovery`, and the exact 16-case
  `equal_size_large_edits` matrix.
- `:app:connectedOssDebugAndroidTest` filtered to
  `ProcessWatcherInstrumentedTest`: 1 test passed on `roundsync-api34`
  emulator (API 34, `sigtermIgnoringChildIsKilledAfterGrace`).
- `:app:testOssDebugUnitTest`: 148 test suites, 1010 tests, 0 failures,
  0 errors, 0 skipped.
- `:app:testRsDebugUnitTest`: 148 test suites, 1010 tests, 0 failures,
  0 errors, 0 skipped.
- `:app:lintOssDebug`: passed (0 errors, 456 warnings in the existing report).
- `detekt` and `ktlintChanged`: passed.
- Targeted tests for changed classes: `RcloneCollaboratorsTest`,
  `RcdEnvironmentTest`, `ProcessWatcherTest`, `SyncWorkerCancellationTest`,
  `RcloneFileSystemBisyncTest` passed.

Pending / not run in this environment:

- `:app:assembleOssDebug` reached `:app:verifyOssNative` and failed because
  `-x :rclone:buildAll` intentionally skipped the Android native rclone build,
  leaving no rclone entries in the split APK. Native packaging verification
  must be rerun with the Android native build enabled.
- Emulator packaged-rclone checkout/sync checks, the full instrumentation suite
  (other existing tests), Maestro flows, and real-device checks for Android 6
  `chtimes`, cancellation, and bisync restart behavior. The separate
  `ProcessWatcherInstrumentedTest` did run on the API 34 emulator; the app
  build used there also skipped the native rclone build.
- Independent review agent sign-off is pending; no separate review agent was
  available in this environment.
