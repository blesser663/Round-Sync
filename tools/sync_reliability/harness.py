#!/usr/bin/env python3
"""Host harness reproducing Round Sync WebDAV sync command construction.

This is a disposable, local-only measurement tool. It is not used by the app.
All generated data stays under --workdir (default: <tempdir>/round-sync-harness).

The caller invokes rclone with the same command-line flags and environment as
RcloneProcessRunner/RcloneFileSystem, against tools/sync_reliability/webdav_server.py.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import shutil
import signal
import socket
import subprocess
import sys
import tempfile
import threading
import time
import urllib.request
from dataclasses import dataclass, field
from datetime import datetime, timezone
from pathlib import Path

TOOLS_DIR = Path(__file__).resolve().parent
SERVER_SCRIPT = TOOLS_DIR / "webdav_server.py"
DEFAULT_RCLONE = "rclone"
DEFAULT_WORKDIR = os.path.join(tempfile.gettempdir(), "round-sync-harness")

# Round Sync SyncDirectionObject values
SYNC_LOCAL_TO_REMOTE = 1
SYNC_REMOTE_TO_LOCAL = 2
COPY_LOCAL_TO_REMOTE = 3
COPY_REMOTE_TO_LOCAL = 4
SYNC_BIDIRECTIONAL_INITIAL = 5
SYNC_BIDIRECTIONAL = 6

# Realistic mixed payload: one 256 MiB file, medium files, many small files,
# and deep/Unicode names. Constants are shared with the validation tests.
# Cost note: mixed_large_payload materializes four ~324 MiB trees (~1.3 GiB)
# and takes about a minute on loopback; run it in a disposable workdir with
# spare disk. new_context() removes and recreates the scenario tree on rerun.
MIXED_LARGE_LARGE_BYTES = 256 * 1024 * 1024
MIXED_LARGE_MEDIUM_COUNT = 64
MIXED_LARGE_MEDIUM_BYTES = 1024 * 1024
MIXED_LARGE_SMALL_COUNT = 1024
MIXED_LARGE_SMALL_BYTES = 4096
MIXED_LARGE_UNICODE_FILES = {
    "plain/readme.txt": b"readme-content\n",
    "déep/日本語/with space/😀 note.txt": "unicode-content-日本語\n".encode("utf-8"),
    "a/b/c/d/e/f/deep.txt": b"deep\n",
    "emoji/😀/file ü.txt": "umlaut-ü\n".encode("utf-8"),
}
MIXED_LARGE_FILE_COUNT = 1 + MIXED_LARGE_MEDIUM_COUNT + MIXED_LARGE_SMALL_COUNT + len(
    MIXED_LARGE_UNICODE_FILES
)
MIXED_LARGE_TOTAL_BYTES = (
    MIXED_LARGE_LARGE_BYTES
    + MIXED_LARGE_MEDIUM_COUNT * MIXED_LARGE_MEDIUM_BYTES
    + MIXED_LARGE_SMALL_COUNT * MIXED_LARGE_SMALL_BYTES
    + sum(len(data) for data in MIXED_LARGE_UNICODE_FILES.values())
)

EQUAL_SIZE_LARGE_FILE_BYTES = 16 * 1024 * 1024
EQUAL_SIZE_SMALL_FILE_BYTES = 512


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as fh:
        while True:
            chunk = fh.read(1024 * 1024)
            if not chunk:
                break
            h.update(chunk)
    return h.hexdigest()


def tree_digest(root: Path) -> dict[str, dict]:
    out = {}
    if not root.exists():
        return out
    for dirpath, _dirnames, filenames in os.walk(root):
        for name in filenames:
            path = Path(dirpath) / name
            rel = str(path.relative_to(root)).replace(os.sep, "/")
            out[rel] = {"size": path.stat().st_size, "sha256": sha256_file(path)}
    return out


def compare_trees(left: Path, right: Path) -> dict:
    a = tree_digest(left)
    b = tree_digest(right)
    only_left = sorted(set(a) - set(b))
    only_right = sorted(set(b) - set(a))
    differing = sorted(k for k in set(a) & set(b) if a[k] != b[k])
    return {
        "left_files": len(a),
        "right_files": len(b),
        "only_left": len(only_left),
        "only_right": len(only_right),
        "content_differences": len(differing),
        "sample_differences": differing[:10],
        "identical": not only_left and not only_right and not differing,
    }


def make_files(root: Path, count: int, size: int, prefix: str = "file") -> dict[str, bytes]:
    root.mkdir(parents=True, exist_ok=True)
    contents = {}
    for i in range(count):
        rel = f"{prefix}_{i:05d}.bin"
        # Include the index and fill deterministically so same-size edits are distinct.
        seed = f"{rel}:".encode() + bytes([(i * 31 + j * 17) % 251 for j in range(min(64, size))])
        data = (seed * ((size // len(seed)) + 1))[:size]
        (root / rel).write_bytes(data)
        contents[rel] = data
    return contents


def seed_tree_from_local(local_root: Path, remote_root: Path, mtime_offset: float = 0.0) -> int:
    count = 0
    if remote_root.exists():
        shutil.rmtree(remote_root)
    remote_root.mkdir(parents=True, exist_ok=True)
    for dirpath, _dirnames, filenames in os.walk(local_root):
        for name in filenames:
            src = Path(dirpath) / name
            rel = src.relative_to(local_root)
            dst = remote_root / rel
            dst.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(src, dst)
            st = src.stat()
            shutil.copystat(src, dst)
            if mtime_offset:
                m = st.st_mtime + mtime_offset
                os.utime(dst, (m, m))
            count += 1
    return count


def find_free_port() -> int:
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        return sock.getsockname()[1]


@dataclass
class Server:
    root: Path
    log_path: Path
    control_path: Path
    port: int = 0
    process: subprocess.Popen | None = None

    def start(self) -> None:
        self.root.mkdir(parents=True, exist_ok=True)
        self.log_path.parent.mkdir(parents=True, exist_ok=True)
        self.control_path.write_text("{}\n", encoding="utf-8")
        cmd = [
            sys.executable,
            str(SERVER_SCRIPT),
            "--root",
            str(self.root),
            "--port",
            str(self.port),
            "--log",
            str(self.log_path),
            "--control",
            str(self.control_path),
        ]
        self._stderr_file = open(str(self.log_path) + ".server-stderr", "w", encoding="utf-8")
        self.process = subprocess.Popen(
            cmd,
            stdout=subprocess.PIPE,
            stderr=self._stderr_file,
            text=True,
            start_new_session=True,
        )
        line = self.process.stdout.readline().strip()
        if not line.startswith("READY "):
            self._stderr_file.flush()
            stderr = Path(str(self.log_path) + ".server-stderr").read_text(encoding="utf-8", errors="replace")
            raise RuntimeError(f"webdav server failed to start: {line!r} {stderr!r}")
        self.port = int(line.split()[1])

    def stop(self) -> None:
        if self.process is None:
            return
        try:
            self.process.terminate()
            self.process.wait(timeout=3)
        except Exception:
            try:
                self.process.kill()
            except Exception:
                pass
        try:
            if self.process.stdout is not None:
                self.process.stdout.close()
        except Exception:
            pass
        self.process = None
        try:
            self._stderr_file.close()
        except Exception:
            pass

    def set_control(self, control: dict) -> None:
        tmp = self.control_path.with_suffix(".tmp")
        tmp.write_text(json.dumps(control), encoding="utf-8")
        os.replace(tmp, self.control_path)
        # Ensure mtime changes even on coarse filesystems.
        os.utime(self.control_path, None)

    def log_size(self) -> int:
        try:
            return self.log_path.stat().st_size
        except OSError:
            return 0

    def read_log_since(self, offset: int) -> list[dict]:
        records = []
        if not self.log_path.exists():
            return records
        with open(self.log_path, "rb") as fh:
            fh.seek(offset)
            data = fh.read()
        for line in data.decode("utf-8", errors="replace").splitlines():
            line = line.strip()
            if not line:
                continue
            try:
                records.append(json.loads(line))
            except ValueError:
                continue
        return records


def summarize_requests(records: list[dict]) -> dict:
    summary = {
        "requests": len(records),
        "by_method": {},
        "by_status": {},
        "get_requests": 0,
        "get_ok": 0,
        "get_partial_requests": 0,
        "get_bytes": 0,
        "put_requests": 0,
        "put_ok": 0,
        "put_bytes": 0,
        "propfind_requests": 0,
        "proppatch_requests": 0,
        "delete_requests": 0,
        "move_requests": 0,
        "failed_requests": 0,
        "faults": {},
        "fault_events": {},
    }
    for rec in records:
        event = rec.get("event")
        if event:
            key = f"{event}:{rec.get('action', '?')}"
            summary["fault_events"][key] = summary["fault_events"].get(key, 0) + 1
            continue
        method = rec.get("method", "?")
        status = rec.get("status", 0)
        summary["by_method"][method] = summary["by_method"].get(method, 0) + 1
        summary["by_status"][str(status)] = summary["by_status"].get(str(status), 0) + 1
        if method == "GET":
            summary["get_requests"] += 1
            if status == 200:
                summary["get_ok"] += 1
            if status == 206:
                summary["get_partial_requests"] += 1
            summary["get_bytes"] += int(rec.get("bytes_out", 0))
        elif method == "PUT":
            summary["put_requests"] += 1
            if status in (200, 201, 204):
                summary["put_ok"] += 1
            summary["put_bytes"] += int(rec.get("bytes_in", 0))
        elif method == "PROPFIND":
            summary["propfind_requests"] += 1
        elif method == "PROPPATCH":
            summary["proppatch_requests"] += 1
        elif method == "DELETE":
            summary["delete_requests"] += 1
        elif method in ("MOVE", "COPY"):
            summary["move_requests"] += 1
        if int(status) < 0 or int(status) >= 400:
            summary["failed_requests"] += 1
        fault = rec.get("fault")
        if fault:
            summary["faults"][fault] = summary["faults"].get(fault, 0) + 1
    return summary


def _read_rss_kb(pid: int) -> int:
    try:
        with open(f"/proc/{pid}/status", "r", encoding="utf-8") as fh:
            for line in fh:
                if line.startswith("VmRSS:"):
                    return int(line.split()[1])
    except (OSError, ValueError):
        pass
    return 0


def _child_pids(pid: int) -> list[int]:
    children: list[int] = []
    try:
        task_dir = f"/proc/{pid}/task"
        for tid in os.listdir(task_dir):
            try:
                with open(f"{task_dir}/{tid}/children", "r", encoding="utf-8") as fh:
                    children.extend(int(x) for x in fh.read().split())
            except (OSError, ValueError):
                pass
    except OSError:
        pass
    return children


def _descendants(pid: int) -> list[int]:
    out = []
    stack = _child_pids(pid)
    seen = set()
    while stack:
        child = stack.pop()
        if child in seen:
            continue
        seen.add(child)
        out.append(child)
        stack.extend(_child_pids(child))
    return out


def build_round_sync_command(
    rclone: str,
    config: str,
    cache_dir: str,
    command_args: list[str],
    checksum: bool = False,
    extra_flags: list[str] | None = None,
) -> list[str]:
    flags = [
        "--cache-chunk-path",
        cache_dir,
        "--cache-db-path",
        cache_dir,
        "--config",
        config,
    ]
    flags.extend(command_args)
    flags.extend(["--transfers", "1", "--stats=1s", "--stats-log-level", "NOTICE", "--use-json-log"])
    if checksum:
        flags.append("--checksum")
    if extra_flags:
        flags.extend(extra_flags)
    return [rclone, *flags]


def bisync_session_name(remote_section: str, local_path: str) -> str:
    """Mirror rclone's bisync session filename for a remote/local pair."""

    def canonical(value: str) -> str:
        trimmed = value.strip("/\\")
        return re.sub(r"[\s\\/:?*]", "_", trimmed)

    return canonical(remote_section) + ".." + canonical(os.path.abspath(local_path))


def round_sync_args(
    direction: int,
    local_path: str,
    remote_section: str,
    resync: bool = False,
    recover: bool = True,
) -> list[str]:
    if direction == SYNC_LOCAL_TO_REMOTE:
        args = ["sync", local_path, remote_section]
    elif direction == SYNC_REMOTE_TO_LOCAL:
        args = ["sync", remote_section, local_path]
    elif direction == COPY_LOCAL_TO_REMOTE:
        args = ["copy", local_path, remote_section]
    elif direction == COPY_REMOTE_TO_LOCAL:
        args = ["copy", remote_section, local_path]
    elif direction in (SYNC_BIDIRECTIONAL_INITIAL, SYNC_BIDIRECTIONAL):
        args = ["bisync", remote_section, local_path, "--max-lock=2m"]
        if resync or direction == SYNC_BIDIRECTIONAL_INITIAL:
            args.append("--resync")
        elif recover:
            args.append("--recover")
    else:
        raise ValueError(direction)
    return args


def round_sync_env(
    cache_dir: str,
    home_dir: str,
    local_no_set_modtime: bool = False,
    extra: dict[str, str] | None = None,
) -> dict[str, str]:
    env = {
        "PATH": os.environ.get("PATH", "/usr/bin:/bin"),
        "HOME": home_dir,
        "TMPDIR": cache_dir,
        "TZ": "UTC",
        "LANG": "C.UTF-8",
    }
    # Production sets this only on legacy Android (SDK < 24); modern Android
    # omits it. Diagnostic scenarios can force either behavior.
    if local_no_set_modtime:
        env["RCLONE_LOCAL_NO_SET_MODTIME"] = "true"
    if extra:
        env.update(extra)
    return env


@dataclass
class RunResult:
    exit_code: int
    elapsed_s: float
    timed_out: bool
    cancelled: bool
    signal_sent: str | None
    exit_after_signal_s: float | None
    still_alive_after_signal: bool
    peak_rss_kb: int
    max_children: int
    stderr_lines: list[str] = field(default_factory=list)
    stats_events: int = 0
    error_messages: list[str] = field(default_factory=list)
    warning_messages: list[str] = field(default_factory=list)
    fatal_errors: list[str] = field(default_factory=list)
    raw_stderr: list[str] = field(default_factory=list)
    json_records: list[dict] = field(default_factory=list)
    log_offset_before: int = 0
    log_offset_after: int = 0
    server_requests: dict = field(default_factory=dict)


def run_rclone(
    command: list[str],
    env: dict[str, str],
    cwd: str,
    server: Server | None = None,
    timeout: float = 120.0,
    signal_after: float | None = None,
    signal_name: str = "SIGTERM",
    kill_group_marker_file: str | None = None,
) -> RunResult:
    offset_before = server.log_size() if server else 0
    start = time.monotonic()
    proc = subprocess.Popen(
        command,
        env=env,
        cwd=cwd,
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        text=True,
        bufsize=1,
        start_new_session=True,
    )
    stderr_lines: list[str] = []
    if kill_group_marker_file:
        Path(kill_group_marker_file).write_text(str(proc.pid), encoding="utf-8")

    def reader():
        assert proc.stderr is not None
        for line in proc.stderr:
            stderr_lines.append(line.rstrip("\n"))

    read_thread = threading.Thread(target=reader, daemon=True)
    read_thread.start()

    peak_rss = 0
    max_children = 0
    stop_sampler = threading.Event()

    def sampler():
        nonlocal peak_rss, max_children
        while not stop_sampler.is_set():
            pid = proc.pid
            rss = _read_rss_kb(pid)
            descendants = _descendants(pid)
            for child in descendants:
                rss += _read_rss_kb(child)
            if rss > peak_rss:
                peak_rss = rss
            if len(descendants) > max_children:
                max_children = len(descendants)
            stop_sampler.wait(0.05)

    sampler_thread = threading.Thread(target=sampler, daemon=True)
    sampler_thread.start()

    timed_out = False
    cancelled = False
    signal_sent = None
    exit_after_signal = None
    still_alive_after_signal = False
    signal_started = None
    try:
        while True:
            elapsed = time.monotonic() - start
            if signal_after is not None and signal_sent is None and elapsed >= signal_after:
                sig = getattr(signal, signal_name)
                try:
                    os.kill(proc.pid, sig)
                except ProcessLookupError:
                    pass
                signal_sent = signal_name
                signal_started = time.monotonic()
            if proc.poll() is not None:
                break
            if elapsed >= timeout and signal_sent is None:
                timed_out = True
                # Clean up the harness run; mark clearly that production command did not finish.
                proc.kill()
                proc.wait(timeout=5)
                break
            if signal_sent is not None and signal_started is not None:
                if time.monotonic() - signal_started > 5.0:
                    still_alive_after_signal = True
                    try:
                        os.killpg(proc.pid, signal.SIGKILL)
                    except ProcessLookupError:
                        pass
                    proc.wait(timeout=5)
                    break
            time.sleep(0.02)
    finally:
        stop_sampler.set()
        sampler_thread.join(timeout=1)
        read_thread.join(timeout=2)
        if proc.poll() is None:
            try:
                os.killpg(proc.pid, signal.SIGKILL)
            except ProcessLookupError:
                pass
            proc.wait(timeout=5)
        if signal_sent is not None and signal_started is not None and not still_alive_after_signal:
            exit_after_signal = time.monotonic() - signal_started

    # Close stdout pipe to avoid fd leaks.
    try:
        if proc.stdout is not None:
            proc.stdout.close()
    except Exception:
        pass

    records = server.read_log_since(offset_before) if server else []
    parsed: list[dict] = []
    stats_events = 0
    ansi_escape = re.compile(r"\x1b\[[0-9;]*m")
    error_messages: list[str] = []
    warning_messages: list[str] = []
    fatal_errors: list[str] = []
    raw_stderr: list[str] = []
    for line in stderr_lines:
        line = line.strip()
        if not line:
            continue
        if not line.startswith("{"):
            raw_stderr.append(ansi_escape.sub("", line))
            if "ERROR" in line or "error" in line.lower() or "prior lock" in line.lower():
                error_messages.append(ansi_escape.sub("", line))
            continue
        try:
            obj = json.loads(line)
        except ValueError:
            continue
        parsed.append(obj)
        level = str(obj.get("level", "")).lower()
        msg = ansi_escape.sub("", str(obj.get("msg", "")))
        has_stats = bool(obj.get("stats"))
        if has_stats:
            stats_events += 1
        if level in ("warning", "warn") or msg.startswith("WARNING:"):
            warning_messages.append(msg)
        if level in ("error", "fatal", "critical"):
            error_messages.append(msg)
            if "Failed to" in msg or "couldn't" in msg or "error" in msg.lower() or (
                "attempt" in msg.lower() and "failed" in msg.lower()
            ):
                fatal_errors.append(msg)
        elif not has_stats and (
            msg.startswith("Failed to ")
            or "Bisync critical error" in msg
            or "Bisync aborted" in msg
            or "prior lock file found" in msg
        ):
            error_messages.append(msg)
            fatal_errors.append(msg)
    signal_errors = [e for e in error_messages if "signal" in e.lower() or "context canceled" in e.lower()]

    elapsed = time.monotonic() - start
    return RunResult(
        exit_code=proc.returncode if proc.returncode is not None else -999,
        elapsed_s=round(elapsed, 3),
        timed_out=timed_out,
        cancelled=cancelled,
        signal_sent=signal_sent,
        exit_after_signal_s=round(exit_after_signal, 3) if exit_after_signal is not None else None,
        still_alive_after_signal=still_alive_after_signal,
        peak_rss_kb=peak_rss,
        max_children=max_children,
        stderr_lines=stderr_lines,
        stats_events=stats_events,
        error_messages=error_messages,
        warning_messages=warning_messages,
        fatal_errors=fatal_errors,
        raw_stderr=raw_stderr,
        json_records=parsed,
        log_offset_before=offset_before,
        log_offset_after=server.log_size() if server else 0,
        server_requests=summarize_requests(records),
    )


@dataclass
class ScenarioContext:
    name: str
    rclone: str
    workdir: Path
    server: Server
    config: str
    cache_dir: str
    home_dir: str
    local_no_set_modtime: bool = False
    extra_flags: list[str] | None = None
    artifacts: Path = field(init=False)

    def __post_init__(self):
        self.artifacts = self.workdir / self.name
        self.artifacts.mkdir(parents=True, exist_ok=True)

    def config_text(self) -> str:
        return (
            "[wd]\n"
            "type = webdav\n"
            f"url = http://127.0.0.1:{self.server.port}/\n"
            "vendor = other\n\n"
            "[nc]\n"
            "type = webdav\n"
            f"url = http://127.0.0.1:{self.server.port}/\n"
            "vendor = nextcloud\n"
            "nextcloud_chunk_size = 0\n\n"
            "[oc]\n"
            "type = webdav\n"
            f"url = http://127.0.0.1:{self.server.port}/\n"
            "vendor = owncloud\n"
        )

    def write_config(self) -> None:
        Path(self.config).write_text(self.config_text(), encoding="utf-8")

    def env(self, extra: dict[str, str] | None = None) -> dict[str, str]:
        return round_sync_env(
            self.cache_dir,
            self.home_dir,
            local_no_set_modtime=self.local_no_set_modtime,
            extra=extra,
        )

    def command(
        self,
        direction: int,
        local_path: Path,
        remote: str = "wd:",
        checksum: bool = False,
        resync: bool = False,
        recover: bool = True,
        extra_flags: list[str] | None = None,
    ) -> list[str]:
        args = round_sync_args(direction, str(local_path), remote, resync=resync, recover=recover)
        flags = [*(self.extra_flags or []), *(extra_flags or [])]
        return build_round_sync_command(
            self.rclone,
            self.config,
            self.cache_dir,
            args,
            checksum=checksum,
            extra_flags=flags,
        )


class ScenarioRunner:
    def __init__(self, rclone: str, workdir: Path):
        self.rclone = rclone
        self.workdir = workdir
        self.results: dict[str, dict] = {}

    def new_context(
        self,
        name: str,
        local_no_set_modtime: bool = False,
        extra_flags: list[str] | None = None,
    ) -> ScenarioContext:
        base = self.workdir / name
        if base.exists():
            shutil.rmtree(base)
        base.mkdir(parents=True, exist_ok=True)
        server = Server(
            root=base / "remote",
            log_path=base / "server.log",
            control_path=base / "control.json",
        )
        server.start()
        ctx = ScenarioContext(
            name=name,
            rclone=self.rclone,
            workdir=self.workdir,
            server=server,
            config=str(base / "rclone.conf"),
            cache_dir=str(base / "cache"),
            home_dir=str(base / "home"),
            local_no_set_modtime=local_no_set_modtime,
            extra_flags=extra_flags,
        )
        Path(ctx.cache_dir).mkdir(parents=True, exist_ok=True)
        Path(ctx.home_dir).mkdir(parents=True, exist_ok=True)
        ctx.write_config()
        return ctx

    def finish(self, ctx: ScenarioContext, result: dict) -> dict:
        ctx.server.stop()
        result["name"] = ctx.name
        self.results[ctx.name] = result
        return result

    def scenario_unchanged_1k(self) -> dict:
        ctx = self.new_context("unchanged_1k")
        try:
            local = ctx.artifacts / "local"
            remote_root = ctx.server.root
            make_files(local, 1000, 1024)
            seed_tree_from_local(local, remote_root)
            env = ctx.env()

            upload1 = run_rclone(ctx.command(SYNC_LOCAL_TO_REMOTE, local), env, str(ctx.artifacts), ctx.server, timeout=120)
            upload2 = run_rclone(ctx.command(SYNC_LOCAL_TO_REMOTE, local), env, str(ctx.artifacts), ctx.server, timeout=120)

            local_dl = ctx.artifacts / "downloaded"
            local_dl.mkdir()
            download1 = run_rclone(ctx.command(SYNC_REMOTE_TO_LOCAL, local_dl), env, str(ctx.artifacts), ctx.server, timeout=120)
            download2 = run_rclone(ctx.command(SYNC_REMOTE_TO_LOCAL, local_dl), env, str(ctx.artifacts), ctx.server, timeout=120)
            match = compare_trees(local, local_dl)

            def brief(run: RunResult) -> dict:
                return {
                    "exit_code": run.exit_code,
                    "elapsed_s": run.elapsed_s,
                    "put_requests": run.server_requests.get("put_requests"),
                    "put_bytes": run.server_requests.get("put_bytes"),
                    "get_requests": run.server_requests.get("get_requests"),
                    "get_bytes": run.server_requests.get("get_bytes"),
                    "propfind_requests": run.server_requests.get("propfind_requests"),
                    "peak_rss_kb": run.peak_rss_kb,
                    "max_children": run.max_children,
                    "stats_events": run.stats_events,
                    "warnings/errors": len(run.error_messages),
                }

            return {
                "scenario": "1000 small files (1 KiB), unchanged repeats",
                "files": 1000,
                "upload_repeat": {"first": brief(upload1), "second": brief(upload2)},
                "download_repeat": {"first": brief(download1), "second": brief(download2)},
                "verification": match,
            }
        finally:
            ctx.server.stop()

    def scenario_unchanged_10k(self) -> dict:
        ctx = self.new_context("unchanged_10k")
        result = {}
        try:
            local = ctx.artifacts / "local"
            make_files(local, 10000, 256)
            seed_tree_from_local(local, ctx.server.root)
            env = ctx.env()
            upload1 = run_rclone(ctx.command(SYNC_LOCAL_TO_REMOTE, local), env, str(ctx.artifacts), ctx.server, timeout=300)
            upload2 = run_rclone(ctx.command(SYNC_LOCAL_TO_REMOTE, local), env, str(ctx.artifacts), ctx.server, timeout=300)
            local_dl = ctx.artifacts / "downloaded"
            local_dl.mkdir()
            download1 = run_rclone(ctx.command(SYNC_REMOTE_TO_LOCAL, local_dl), env, str(ctx.artifacts), ctx.server, timeout=300)
            download2 = run_rclone(ctx.command(SYNC_REMOTE_TO_LOCAL, local_dl), env, str(ctx.artifacts), ctx.server, timeout=300)
            match = compare_trees(local, local_dl)

            def brief(run: RunResult) -> dict:
                return {
                    "exit_code": run.exit_code,
                    "elapsed_s": run.elapsed_s,
                    "put_requests": run.server_requests.get("put_requests"),
                    "put_bytes": run.server_requests.get("put_bytes"),
                    "get_requests": run.server_requests.get("get_requests"),
                    "get_bytes": run.server_requests.get("get_bytes"),
                    "propfind_requests": run.server_requests.get("propfind_requests"),
                    "peak_rss_kb": run.peak_rss_kb,
                    "max_children": run.max_children,
                    "stats_events": run.stats_events,
                    "warnings/errors": len(run.error_messages),
                }

            result = {
                "scenario": "10000 small files (256 B), unchanged repeats",
                "files": 10000,
                "upload_repeat": {"first": brief(upload1), "second": brief(upload2)},
                "download_repeat": {"first": brief(download1), "second": brief(download2)},
                "verification": match,
            }
            return result
        finally:
            ctx.server.stop()

    def scenario_incremental_1pct(self) -> dict:
        ctx = self.new_context("incremental_1pct")
        try:
            local = ctx.artifacts / "local"
            contents = make_files(local, 1000, 512)
            seed_tree_from_local(local, ctx.server.root)
            env_modern = ctx.env()
            env_legacy = ctx.env(extra={"RCLONE_LOCAL_NO_SET_MODTIME": "true"})
            baseline = run_rclone(ctx.command(SYNC_LOCAL_TO_REMOTE, local), env_modern, str(ctx.artifacts), ctx.server, timeout=120)

            def brief(run: RunResult) -> dict:
                return {
                    "exit_code": run.exit_code,
                    "elapsed_s": run.elapsed_s,
                    "put_requests": run.server_requests.get("put_requests"),
                    "put_bytes": run.server_requests.get("put_bytes"),
                    "get_requests": run.server_requests.get("get_requests"),
                    "proppatch_requests": run.server_requests.get("proppatch_requests"),
                    "error_count": len(run.error_messages),
                    "sample_errors": run.error_messages[:3],
                    "warning_count": len(run.warning_messages),
                    "sample_warnings": run.warning_messages[:3],
                }

            def same_size_edit(rel: str, marker: int) -> None:
                data = bytearray(contents[rel])
                data[-1] ^= marker
                (local / rel).write_bytes(data)
                os.utime(local / rel, None)

            def size_change(rel: str) -> None:
                with open(local / rel, "ab") as fh:
                    fh.write(b"extra")
                os.utime(local / rel, None)

            # 1) Generic WebDAV (vendor=other): no modtime precision and no hashes.
            first_batch = sorted(contents)[:10]
            for rel in first_batch:
                same_size_edit(rel, 0x55)
            wd_same_size = run_rclone(
                ctx.command(SYNC_LOCAL_TO_REMOTE, local, "wd:"),
                env_modern,
                str(ctx.artifacts),
                ctx.server,
                timeout=120,
            )
            wd_mismatch = compare_trees(local, ctx.server.root)["content_differences"]

            # --checksum falls back to size-only when no hash type is shared.
            wd_checksum = run_rclone(
                ctx.command(SYNC_LOCAL_TO_REMOTE, local, "wd:", checksum=True),
                env_modern,
                str(ctx.artifacts),
                ctx.server,
                timeout=120,
            )
            wd_checksum_mismatch = compare_trees(local, ctx.server.root)["content_differences"]

            # Re-seed remote, then same-size edits against nextcloud (OC SHA1)
            # without --checksum, under the legacy Android no-set-modtime env.
            seed_tree_from_local(local, ctx.server.root)
            second_batch = sorted(contents)[10:20]
            for rel in second_batch:
                same_size_edit(rel, 0x66)
            nc_no_checksum_prod = run_rclone(
                ctx.command(SYNC_LOCAL_TO_REMOTE, local, "nc:"),
                env_legacy,
                str(ctx.artifacts),
                ctx.server,
                timeout=120,
            )
            nc_prod_mismatch = compare_trees(local, ctx.server.root)["content_differences"]

            # Re-seed again and repeat with modern Android env (no
            # RCLONE_LOCAL_NO_SET_MODTIME).
            seed_tree_from_local(local, ctx.server.root)
            third_batch = sorted(contents)[20:30]
            for rel in third_batch:
                same_size_edit(rel, 0x77)
            nc_no_checksum_modern = run_rclone(
                ctx.command(SYNC_LOCAL_TO_REMOTE, local, "nc:"),
                env_modern,
                str(ctx.artifacts),
                ctx.server,
                timeout=120,
            )
            nc_env_off_mismatch = compare_trees(local, ctx.server.root)["content_differences"]

            # nextcloud with --checksum under modern env.
            seed_tree_from_local(local, ctx.server.root)
            fourth_batch = sorted(contents)[30:40]
            for rel in fourth_batch:
                same_size_edit(rel, 0x88)
            nc_checksum = run_rclone(
                ctx.command(SYNC_LOCAL_TO_REMOTE, local, "nc:", checksum=True),
                env_modern,
                str(ctx.artifacts),
                ctx.server,
                timeout=120,
            )
            nc_checksum_mismatch = compare_trees(local, ctx.server.root)["content_differences"]

            # Size-changing edits on generic WebDAV should always be detected.
            size_batch = sorted(contents)[40:50]
            for rel in size_batch:
                size_change(rel)
            wd_size_change = run_rclone(
                ctx.command(SYNC_LOCAL_TO_REMOTE, local, "wd:"),
                env_modern,
                str(ctx.artifacts),
                ctx.server,
                timeout=120,
            )
            wd_size_mismatch = compare_trees(local, ctx.server.root)["content_differences"]

            return {
                "scenario": "1000 files, 1% same-size edit vs size-changing edit",
                "baseline": brief(baseline),
                "changed_same_size_files_per_batch": 10,
                "wd_no_checksum_same_size": {
                    **brief(wd_same_size),
                    "remote_content_mismatches_after": wd_mismatch,
                },
                "wd_checksum_same_size": {
                    **brief(wd_checksum),
                    "remote_content_mismatches_after": wd_checksum_mismatch,
                },
                "nc_no_checksum_same_size_legacy_env": {
                    **brief(nc_no_checksum_prod),
                    "remote_content_mismatches_after": nc_prod_mismatch,
                },
                "nc_no_checksum_same_size_modern_env": {
                    **brief(nc_no_checksum_modern),
                    "remote_content_mismatches_after": nc_env_off_mismatch,
                },
                "nc_checksum_same_size": {
                    **brief(nc_checksum),
                    "remote_content_mismatches_after": nc_checksum_mismatch,
                    "checksum_error_messages": [e for e in nc_checksum.error_messages if "checksum" in e.lower()][:3],
                },
                "wd_size_changing": {
                    **brief(wd_size_change),
                    "remote_content_mismatches_after": wd_size_mismatch,
                },
            }
        finally:
            ctx.server.stop()

    def scenario_checksums(self) -> dict:
        ctx = self.new_context("checksums")
        try:
            source = ctx.artifacts / "source"
            make_files(source, 200, 512)
            env = ctx.env()
            ctx.write_config()

            def run_brief(run: RunResult, *, include_put: bool = False) -> dict:
                payload = {
                    "exit_code": run.exit_code,
                    "elapsed_s": run.elapsed_s,
                    "get_requests": run.server_requests.get("get_requests"),
                    "get_bytes": run.server_requests.get("get_bytes"),
                    "put_requests": run.server_requests.get("put_requests"),
                    "put_bytes": run.server_requests.get("put_bytes"),
                    "peak_rss_kb": run.peak_rss_kb,
                    "max_children": run.max_children,
                    "error_count": len(run.error_messages),
                    "sample_errors": run.error_messages[:3],
                    "sample_warnings": run.warning_messages[:3],
                    "raw_stderr": run.raw_stderr[:3],
                    "checksum_messages": [
                        e
                        for e in run.error_messages
                        if "checksum" in e.lower() or "hash" in e.lower()
                    ][:3],
                }
                if include_put:
                    payload["put_bytes"] = run.server_requests.get("put_bytes")
                return payload

            results = {}
            for mode in ("correct", "omit", "wrong"):
                local = ctx.artifacts / f"mode_{mode}" / "local"
                local.mkdir(parents=True)
                remote_dir = ctx.server.root / f"part_{mode}"
                seed_tree_from_local(source, remote_dir)
                ctx.server.set_control({"propfind": {"checksum_mode": mode}})
                first = run_rclone(
                    ctx.command(SYNC_REMOTE_TO_LOCAL, local, f"nc:part_{mode}", checksum=True),
                    env,
                    str(ctx.artifacts),
                    ctx.server,
                    timeout=180,
                )
                after_first = compare_trees(source, local)
                repeat = run_rclone(
                    ctx.command(SYNC_REMOTE_TO_LOCAL, local, f"nc:part_{mode}", checksum=True),
                    env,
                    str(ctx.artifacts),
                    ctx.server,
                    timeout=180,
                )
                after_repeat = compare_trees(source, local)
                results[mode] = {
                    "first_download": run_brief(first),
                    "verification_after_first": after_first,
                    "repeat_unchanged": run_brief(repeat),
                    "verification_after_repeat": after_repeat,
                }

            # Local->remote upload with wrong server checksums and unchanged local files.
            upload_source = ctx.artifacts / "upload_source"
            make_files(upload_source, 200, 512)
            upload_local = ctx.artifacts / "upload_wrong" / "local"
            seed_tree_from_local(upload_source, upload_local)
            seed_tree_from_local(upload_source, ctx.server.root / "upload_part")
            ctx.server.set_control({"propfind": {"checksum_mode": "wrong"}})
            up1 = run_rclone(
                ctx.command(SYNC_LOCAL_TO_REMOTE, upload_local, "nc:upload_part", checksum=True),
                env,
                str(ctx.artifacts),
                ctx.server,
                timeout=240,
            )
            up2 = run_rclone(
                ctx.command(SYNC_LOCAL_TO_REMOTE, upload_local, "nc:upload_part", checksum=True),
                env,
                str(ctx.artifacts),
                ctx.server,
                timeout=240,
            )
            results["local_to_remote_wrong"] = {
                "first_upload": run_brief(up1),
                "repeat_unchanged": run_brief(up2),
                "verification_vs_source": compare_trees(upload_source, ctx.server.root / "upload_part"),
            }
            return {
                "scenario": "nextcloud WebDAV with --checksum; correct, omitted, and inconsistent server checksums",
                "modes": results,
            }
        finally:
            ctx.server.stop()

    def scenario_timestamp_precision(self) -> dict:
        # Compare the legacy Android environment (no-set-modtime) with the
        # modern default where rclone can update destination modtimes.
        results = {}
        for legacy in (True, False):
            label = "legacy_no_set_modtime" if legacy else "modern_modtime_enabled"
            ctx = self.new_context(f"timestamp_{label}", local_no_set_modtime=legacy)
            try:
                local = ctx.artifacts / "local"
                make_files(local, 100, 512)
                seed_tree_from_local(local, ctx.server.root)
                env = ctx.env()
                # Server reports timestamps 2 seconds ahead of stored mtimes (clock skew/rounding).
                ctx.server.set_control({"propfind": {"timestamp_offset_seconds": 2}})
                ctx.write_config()
                # Download to fresh local dir, then repeat.
                dl = ctx.artifacts / "downloaded"
                dl.mkdir()
                first = run_rclone(ctx.command(SYNC_REMOTE_TO_LOCAL, dl, "nc:"), env, str(ctx.artifacts), ctx.server, timeout=120)
                # Introduce local mtimes 5 seconds behind to ensure timestamp mismatch even without offset.
                for dirpath, _d, names in os.walk(dl):
                    for name in names:
                        p = Path(dirpath) / name
                        st = p.stat()
                        os.utime(p, (st.st_atime, st.st_mtime - 5))
                second = run_rclone(ctx.command(SYNC_REMOTE_TO_LOCAL, dl, "nc:"), env, str(ctx.artifacts), ctx.server, timeout=120)
                # Local->remote upload page: change local mtime of every file by +10s, same content/size.
                for dirpath, _d, names in os.walk(local):
                    for name in names:
                        p = Path(dirpath) / name
                        st = p.stat()
                        os.utime(p, (st.st_atime, st.st_mtime + 10))
                up = run_rclone(ctx.command(SYNC_LOCAL_TO_REMOTE, local, "nc:"), env, str(ctx.artifacts), ctx.server, timeout=120)
                results[label] = {
                    "download_first_exit_code": first.exit_code,
                    "download_first_get_requests": first.server_requests.get("get_requests"),
                    "download_first_error_count": len(first.error_messages),
                    "download_first_sample_errors": first.error_messages[:4],
                    "verification_after_first_download": compare_trees(local, dl),
                    "download_after_mtime_shift": {
                        "exit_code": second.exit_code,
                        "get_requests": second.server_requests.get("get_requests"),
                        "get_bytes": second.server_requests.get("get_bytes"),
                        "error_count": len(second.error_messages),
                        "sample_errors": second.error_messages[:4],
                    },
                    "upload_after_mtime_shift": {
                        "exit_code": up.exit_code,
                        "put_requests": up.server_requests.get("put_requests"),
                        "put_bytes": up.server_requests.get("put_bytes"),
                        "proppatch_requests": up.server_requests.get("proppatch_requests"),
                        "error_count": len(up.error_messages),
                        "sample_errors": up.error_messages[:4],
                    },
                }
            finally:
                ctx.server.stop()
        return {"scenario": "timestamp skew with nextcloud vendor", "results": results}

    def scenario_interrupted(self) -> dict:
        ctx = self.new_context("interrupted")
        try:
            local = ctx.artifacts / "local"
            make_files(local, 20, 32 * 1024)
            env = ctx.env()

            # Isolate each sub-run in its own remote directory so earlier test
            # directories do not leak into later tree comparisons.
            seed_tree_from_local(local, ctx.server.root / "dl_part")
            dl = ctx.artifacts / "downloaded"
            dl.mkdir()
            # Drop the first three GET responses for one file after 8 KiB.
            ctx.server.set_control(
                {"rules": [{"method": "GET", "path_contains": "file_00000.bin", "action": "drop_get_after_bytes", "bytes": 8192, "limit": 3}]}
            )
            download = run_rclone(ctx.command(SYNC_REMOTE_TO_LOCAL, dl, "wd:dl_part"), env, str(ctx.artifacts), ctx.server, timeout=120)
            verify_dl = compare_trees(local, dl)
            # Drop PUT bodies for one file repeatedly.
            ctx.server.set_control(
                {"rules": [{"method": "PUT", "path_contains": "put_fault_00000.bin", "action": "drop_put_after_bytes", "bytes": 4096, "limit": 3}]}
            )
            local_put = ctx.artifacts / "local_put"
            make_files(local_put, 5, 16 * 1024, prefix="put_fault")
            upload = run_rclone(ctx.command(SYNC_LOCAL_TO_REMOTE, local_put, "wd:put_part"), env, str(ctx.artifacts), ctx.server, timeout=120)
            verify_put = compare_trees(local_put, ctx.server.root / "put_part")

            # Fault budget exceeding retries should fail cleanly without corrupting files.
            seed_tree_from_local(local, ctx.server.root / "dl_fail_part")
            ctx.server.set_control(
                {"rules": [{"method": "GET", "path_contains": "file_00001.bin", "action": "drop_get_after_bytes", "bytes": 1024, "limit": -1}]}
            )
            dl_fail = ctx.artifacts / "downloaded_fail"
            dl_fail.mkdir()
            failed = run_rclone(ctx.command(SYNC_REMOTE_TO_LOCAL, dl_fail, "wd:dl_fail_part"), env, str(ctx.artifacts), ctx.server, timeout=120)

            def brief(run: RunResult) -> dict:
                return {
                    "exit_code": run.exit_code,
                    "elapsed_s": run.elapsed_s,
                    "get_requests": run.server_requests.get("get_requests"),
                    "put_requests": run.server_requests.get("put_requests"),
                    "faults": run.server_requests.get("faults"),
                    "peak_rss_kb": run.peak_rss_kb,
                    "max_children": run.max_children,
                    "error_count": len(run.error_messages),
                    "sample_errors": run.error_messages[:4],
                    "retry_messages": [e for e in run.error_messages if "retry" in e.lower() or "attempt" in e.lower()][:4],
                }

            return {
                "scenario": "interrupted GET/PUT connections and retry exhaustion",
                "download_with_transient_drops": {**brief(download), "verification": verify_dl},
                "upload_with_transient_drops": {**brief(upload), "verification": verify_put},
                "download_retry_exhausted": {
                    **brief(failed),
                    "verification_against_source": compare_trees(local, dl_fail),
                },
            }
        finally:
            ctx.server.stop()

    def scenario_stall_cancel(self) -> dict:
        ctx = self.new_context("stall_cancel")
        try:
            local = ctx.artifacts / "local"
            make_files(local, 20, 64 * 1024)
            seed_tree_from_local(local, ctx.server.root)
            env = ctx.env()

            def stall_get(seconds: int = 600) -> dict:
                return {
                    "rules": [
                        {
                            "method": "GET",
                            "path_contains": "file_00000.bin",
                            "action": "stall_before_response",
                            "seconds": seconds,
                            "limit": 1,
                        }
                    ]
                }

            # 1) Single stalled response, production flags: observe no completion within 8s.
            ctx.server.set_control(stall_get())
            dl = ctx.artifacts / "downloaded_stall"
            dl.mkdir()
            stalled = run_rclone(ctx.command(SYNC_REMOTE_TO_LOCAL, dl), env, str(ctx.artifacts), ctx.server, timeout=8)

            # 2) Same stall cancelled with SIGTERM after 1s (Android Process.destroy).
            ctx.server.set_control(stall_get())
            dl_cancel = ctx.artifacts / "downloaded_cancel"
            dl_cancel.mkdir()
            cancelled = run_rclone(
                ctx.command(SYNC_REMOTE_TO_LOCAL, dl_cancel),
                env,
                str(ctx.artifacts),
                ctx.server,
                timeout=15,
                signal_after=1.0,
                signal_name="SIGTERM",
            )

            # 3) A process that cannot handle SIGTERM (SIGSTOP models this) remains alive
            # after destroy(), showing the need for forced termination escalation.
            ctx.server.set_control(stall_get())
            dl_stopped = ctx.artifacts / "downloaded_stopped"
            dl_stopped.mkdir()
            proc = subprocess.Popen(
                ctx.command(SYNC_REMOTE_TO_LOCAL, dl_stopped),
                env=env,
                cwd=str(ctx.artifacts),
                stdout=subprocess.DEVNULL,
                stderr=subprocess.DEVNULL,
                start_new_session=True,
            )
            time.sleep(1.0)
            os.kill(proc.pid, signal.SIGSTOP)
            os.kill(proc.pid, signal.SIGTERM)
            time.sleep(1.5)
            still_alive_after_sigterm = proc.poll() is None
            try:
                os.kill(proc.pid, signal.SIGCONT)
                os.kill(proc.pid, signal.SIGKILL)
            except ProcessLookupError:
                pass
            try:
                proc.wait(timeout=5)
            except subprocess.TimeoutExpired:
                pass

            # 4) Diagnostic: short explicit rclone idle timeout + reduced retries.
            ctx.server.set_control(stall_get(seconds=10))
            dl_timeout = ctx.artifacts / "downloaded_timeout"
            dl_timeout.mkdir()
            diagnostic_timeout = run_rclone(
                ctx.command(
                    SYNC_REMOTE_TO_LOCAL,
                    dl_timeout,
                    extra_flags=["--timeout=1s", "--low-level-retries=2", "--retries=1"],
                ),
                env,
                str(ctx.artifacts),
                ctx.server,
                timeout=60,
            )

            def brief(run: RunResult) -> dict:
                return {
                    "exit_code": run.exit_code,
                    "elapsed_s": run.elapsed_s,
                    "timed_out_by_harness": run.timed_out,
                    "signal_sent": run.signal_sent,
                    "exit_after_signal_s": run.exit_after_signal_s,
                    "still_alive_after_signal": run.still_alive_after_signal,
                    "peak_rss_kb": run.peak_rss_kb,
                    "max_children": run.max_children,
                    "stats_events": run.stats_events,
                    "server_requests": run.server_requests,
                    "error_count": len(run.error_messages),
                    "sample_errors": run.error_messages[:5],
                }

            return {
                "scenario": "stalled WebDAV response, cancellation and retry diagnostics",
                "production_stall_without_timeout": {
                    **brief(stalled),
                    "note": "harness stopped after 8s; production command has no explicit timeout/retry limits",
                },
                "production_stall_with_sigterm_cancel": brief(cancelled),
                "stopped_process_sigterm_escalation": {
                    "still_alive_1_5s_after_sigterm": still_alive_after_sigterm,
                    "note": "SIGSTOP models a process that does not handle SIGTERM; Android Process.destroy only sends SIGTERM",
                },
                "diagnostic_explicit_timeout": {
                    **brief(diagnostic_timeout),
                    "note": "diagnostic-only flags --timeout=1s --low-level-retries=2 --retries=1",
                },
            }
        finally:
            ctx.server.stop()

    def scenario_cancel_restart(self) -> dict:
        ctx = self.new_context("cancel_restart")
        try:
            local = ctx.artifacts / "local"
            make_files(local, 60, 64 * 1024)
            env = ctx.env()
            workdir_files = lambda: sorted(str(p) for p in Path(ctx.artifacts).rglob("*.lck"))

            def lock_metadata() -> list[dict]:
                out = []
                for path in workdir_files():
                    try:
                        data = json.loads(Path(path).read_text(encoding="utf-8"))
                    except (OSError, ValueError):
                        data = {}
                    out.append(
                        {
                            "path": path,
                            "TimeRenewed": data.get("TimeRenewed"),
                            "TimeExpires": data.get("TimeExpires"),
                            "PID": data.get("PID"),
                        }
                    )
                return out

            def is_lock_error(run: RunResult) -> bool:
                text = "\n".join(run.error_messages + run.raw_stderr).lower()
                return "prior lock file found" in text or "valid lock file found" in text

            stall_put_bisync = {
                "rules": [
                    {
                        "method": "PUT",
                        "path_contains": "file_00000.bin",
                        "action": "stall_before_response",
                        "seconds": 600,
                        "limit": 1,
                    }
                ]
            }

            # 1) Graceful SIGTERM cancellation (Android Process.destroy) during a stalled PUT.
            ctx.server.set_control(stall_put_bisync)
            graceful = run_rclone(
                ctx.command(SYNC_BIDIRECTIONAL_INITIAL, local, "wd:"),
                env,
                str(ctx.artifacts),
                ctx.server,
                timeout=60,
                signal_after=1.0,
                signal_name="SIGTERM",
            )
            locks_after_sigterm = workdir_files()

            # 2) Abrupt SIGKILL (models OS kill or forced escalation) during stalled PUT.
            ctx.server.set_control(stall_put_bisync)
            hard = run_rclone(
                ctx.command(SYNC_BIDIRECTIONAL_INITIAL, local, "wd:"),
                env,
                str(ctx.artifacts),
                ctx.server,
                timeout=60,
                signal_after=1.0,
                signal_name="SIGKILL",
            )
            locks_after_sigkill = workdir_files()
            lock_info_after_sigkill = lock_metadata()

            # 3) Next runs with the leftover lock fail immediately.
            ctx.server.set_control({})
            retry_plain = run_rclone(
                ctx.command(SYNC_BIDIRECTIONAL, local, "wd:"),
                env,
                str(ctx.artifacts),
                ctx.server,
                timeout=30,
            )
            retry_resync = run_rclone(
                ctx.command(SYNC_BIDIRECTIONAL_INITIAL, local, "wd:"),
                env,
                str(ctx.artifacts),
                ctx.server,
                timeout=30,
            )

            # 4) Age the lock's recorded expiry to demonstrate expiry semantics
            # (with rclone's default --max-lock=0 the recorded expiry is ~200 years).
            for lock in locks_after_sigkill:
                try:
                    data = json.loads(Path(lock).read_text(encoding="utf-8"))
                    data["TimeRenewed"] = "2000-01-01T00:00:00Z"
                    data["TimeExpires"] = "2000-01-01T00:00:02Z"
                    Path(lock).write_text(json.dumps(data), encoding="utf-8")
                except (OSError, ValueError):
                    pass
            expired_incremental = None
            expired_resync = None
            if locks_after_sigkill and any(Path(p).exists() for p in locks_after_sigkill):
                ctx.server.set_control({})
                expired_incremental = run_rclone(
                    ctx.command(SYNC_BIDIRECTIONAL, local, "wd:"),
                    env,
                    str(ctx.artifacts),
                    ctx.server,
                    timeout=60,
                )
                ctx.server.set_control({})
                expired_resync = run_rclone(
                    ctx.command(SYNC_BIDIRECTIONAL_INITIAL, local, "wd:"),
                    env,
                    str(ctx.artifacts),
                    ctx.server,
                    timeout=60,
                )

            def brief(run: RunResult | None) -> dict | None:
                if run is None:
                    return None
                return {
                    "exit_code": run.exit_code,
                    "elapsed_s": run.elapsed_s,
                    "signal_sent": run.signal_sent,
                    "exit_after_signal_s": run.exit_after_signal_s,
                    "still_alive_after_signal": run.still_alive_after_signal,
                    "put_requests": run.server_requests.get("put_requests"),
                    "get_requests": run.server_requests.get("get_requests"),
                    "fault_events": run.server_requests.get("fault_events"),
                    "error_count": len(run.error_messages),
                    "sample_errors": run.error_messages[:3],
                    "sample_raw_stderr": run.raw_stderr[:5],
                }

            return {
                "scenario": "bisync cancel/restart and stale lock behavior",
                "initial_resync_cancelled_sigterm": {
                    **brief(graceful),
                    "lock_files_after": locks_after_sigterm,
                },
                "hard_killed_sigkill": {
                    **brief(hard),
                    "lock_files_after": locks_after_sigkill,
                    "lock_metadata_after": lock_info_after_sigkill,
                },
                "next_incremental_with_leftover_lock": {
                    **brief(retry_plain),
                    "lock_error": is_lock_error(retry_plain),
                },
                "next_resync_with_leftover_lock": {
                    **brief(retry_resync),
                    "lock_error": is_lock_error(retry_resync),
                },
                "after_lock_expiry_incremental": {
                    **brief(expired_incremental),
                    "lock_error": is_lock_error(expired_incremental) if expired_incremental else None,
                },
                "after_lock_expiry_resync": brief(expired_resync),
            }
        finally:
            ctx.server.stop()

    def scenario_interrupted_incremental(self) -> dict:
        ctx = self.new_context("interrupted_incremental")
        try:
            def run_variant(label: str, recover: bool) -> dict:
                local = ctx.artifacts / label / "local"
                # Use a WebDAV vendor with modtime support (nextcloud). Generic
                # vendor=other reports ModTimeNotSupported, so uploads get the
                # server's current time and resync listings cannot reliably
                # detect later incremental changes.
                remote = f"nc:{label}"
                env = ctx.env()
                ctx.server.set_control({})

                def brief(run: RunResult) -> dict:
                    return {
                        "exit_code": run.exit_code,
                        "elapsed_s": run.elapsed_s,
                        "signal_sent": run.signal_sent,
                        "exit_after_signal_s": run.exit_after_signal_s,
                        "put_requests": run.server_requests.get("put_requests"),
                        "get_requests": run.server_requests.get("get_requests"),
                        "error_count": len(run.error_messages),
                        "sample_errors": run.error_messages[:3],
                    }

                make_files(local, 30, 8192)
                # Whole-second mtimes keep the generic WebDAV server's
                # second-precision listings deterministic across run boundaries.
                base_mtime = int(time.time()) - 3600
                for index, path in enumerate(sorted(local.iterdir())):
                    os.utime(path, (base_mtime + index, base_mtime + index))
                initial = run_rclone(
                    ctx.command(SYNC_BIDIRECTIONAL_INITIAL, local, remote),
                    env,
                    str(ctx.artifacts),
                    ctx.server,
                    timeout=60,
                )
                # Establish incremental history (.lst-old) with a successful run.
                for index, path in enumerate(sorted(local.iterdir())[:2]):
                    with open(path, "ab") as fh:
                        fh.write(b"baseline-change")
                    mtime = base_mtime + 100 + index
                    os.utime(path, (mtime, mtime))
                baseline = run_rclone(
                    ctx.command(SYNC_BIDIRECTIONAL, local, remote, recover=recover),
                    env,
                    str(ctx.artifacts),
                    ctx.server,
                    timeout=60,
                )
                for index, path in enumerate(sorted(local.iterdir())[:6]):
                    with open(path, "ab") as fh:
                        fh.write(b"interrupted-change")
                    mtime = base_mtime + 200 + index
                    os.utime(path, (mtime, mtime))

                ctx.server.set_control(
                    {
                        "rules": [
                            {
                                "method": "PUT",
                                "action": "delay",
                                "seconds": 0.3,
                                "limit": -1,
                            }
                        ]
                    }
                )
                killed = run_rclone(
                    ctx.command(SYNC_BIDIRECTIONAL, local, remote, recover=recover),
                    env,
                    str(ctx.artifacts),
                    ctx.server,
                    timeout=20,
                    signal_after=1.0,
                    signal_name="SIGKILL",
                )
                lock_name = f"{bisync_session_name(remote, str(local))}.lck"
                lock_paths = sorted(
                    p for p in Path(ctx.artifacts).rglob("*.lck") if p.name == lock_name
                )
                lock_metadata = []
                for path in lock_paths:
                    try:
                        data = json.loads(path.read_text(encoding="utf-8"))
                    except (OSError, ValueError):
                        data = {}
                    lock_metadata.append(
                        {
                            "TimeRenewed": data.get("TimeRenewed"),
                            "TimeExpires": data.get("TimeExpires"),
                            "PID": data.get("PID"),
                        }
                    )
                    # Age the lock deterministically instead of waiting two minutes.
                    data["TimeRenewed"] = "2000-01-01T00:00:00Z"
                    data["TimeExpires"] = "2000-01-01T00:00:02Z"
                    path.write_text(json.dumps(data), encoding="utf-8")
                verification_after_kill = compare_trees(local, ctx.server.root / label)

                ctx.server.set_control({})
                next_run = run_rclone(
                    ctx.command(SYNC_BIDIRECTIONAL, local, remote, recover=recover),
                    env,
                    str(ctx.artifacts),
                    ctx.server,
                    timeout=60,
                )
                verification_after_next = compare_trees(local, ctx.server.root / label)
                lock_error = any(
                    "prior lock file found" in message.lower()
                    for message in next_run.error_messages
                )
                requires_resync = any(
                    "cannot find prior path1 or path2 listings" in message.lower()
                    for message in next_run.error_messages
                )

                conflict = None
                if recover and next_run.exit_code == 0:
                    conflict_name = sorted(p.name for p in local.iterdir())[0]
                    local_file = local / conflict_name
                    remote_file = ctx.server.root / label / conflict_name
                    local_file.write_bytes(b"LOCAL-CONFLICT")
                    os.utime(local_file, (base_mtime + 300, base_mtime + 300))
                    remote_file.write_bytes(b"REMOTE-CONFLICT")
                    os.utime(remote_file, (base_mtime + 301, base_mtime + 301))
                    conflict_run = run_rclone(
                        ctx.command(SYNC_BIDIRECTIONAL, local, remote, recover=True),
                        env,
                        str(ctx.artifacts),
                        ctx.server,
                        timeout=60,
                    )
                    local_conflicts = {
                        p.name: p.read_text(encoding="utf-8", errors="replace")
                        for p in sorted(local.iterdir())
                        if "conflict" in p.name
                    }
                    remote_conflicts = {
                        p.name: p.read_text(encoding="utf-8", errors="replace")
                        for p in sorted((ctx.server.root / label).iterdir())
                        if "conflict" in p.name
                    }
                    conflict = {
                        **brief(conflict_run),
                        "original_name": conflict_name,
                        "original_present_local": local_file.exists(),
                        "original_present_remote": remote_file.exists(),
                        "local_conflict_files": local_conflicts,
                        "remote_conflict_files": remote_conflicts,
                        "both_versions_preserved": sorted(local_conflicts.values())
                        == ["LOCAL-CONFLICT", "REMOTE-CONFLICT"]
                        and local_conflicts == remote_conflicts,
                    }

                return {
                    "initial_resync": brief(initial),
                    "incremental_baseline": brief(baseline),
                    "killed_incremental": {
                        **brief(killed),
                        "locks_after": lock_metadata,
                        "verification_before_retry": verification_after_kill,
                    },
                    "next_incremental_after_lock_expiry": {
                        **brief(next_run),
                        "lock_error": lock_error,
                        "requires_resync": requires_resync,
                        "verification": verification_after_next,
                    },
                    "conflict_after_recovery": conflict,
                }

            return {
                "scenario": "interrupted established incremental bisync, lock expiry and --recover",
                "note": "lock expiry aged deterministically; production incremental adds --recover, control omits it",
                "without_recover_control": run_variant("no_recover", recover=False),
                "production_with_recover": run_variant("recover", recover=True),
            }
        finally:
            ctx.server.stop()

    def scenario_unicode_nested(self) -> dict:
        ctx = self.new_context("unicode_nested")
        try:
            local = ctx.artifacts / "local"
            local.mkdir(parents=True)
            names = [
                "plain.txt",
                "with space.txt",
                "unicodé-日本語-😀.txt",
                "dir with space/nested file ü.txt",
                "a/b/c/d/deep.txt",
                "a/b/c/other.txt",
            ]
            for i, name in enumerate(names):
                p = local / name
                p.parent.mkdir(parents=True, exist_ok=True)
                p.write_bytes(f"content-{i}-".encode() + name.encode("utf-8"))
            env = ctx.env()
            up = run_rclone(ctx.command(SYNC_LOCAL_TO_REMOTE, local), env, str(ctx.artifacts), ctx.server, timeout=60)
            dl = ctx.artifacts / "downloaded"
            dl.mkdir()
            down = run_rclone(ctx.command(SYNC_REMOTE_TO_LOCAL, dl), env, str(ctx.artifacts), ctx.server, timeout=60)
            verify = compare_trees(local, dl)
            repeat_up = run_rclone(ctx.command(SYNC_LOCAL_TO_REMOTE, local), env, str(ctx.artifacts), ctx.server, timeout=60)
            repeat_down = run_rclone(ctx.command(SYNC_REMOTE_TO_LOCAL, dl), env, str(ctx.artifacts), ctx.server, timeout=60)
            return {
                "scenario": "unicode, spaces, nested directories",
                "files": len(names),
                "upload": {
                    "exit_code": up.exit_code,
                    "put_requests": up.server_requests.get("put_requests"),
                    "put_bytes": up.server_requests.get("put_bytes"),
                    "errors": up.error_messages[:4],
                },
                "download": {
                    "exit_code": down.exit_code,
                    "get_requests": down.server_requests.get("get_requests"),
                    "get_bytes": down.server_requests.get("get_bytes"),
                    "errors": down.error_messages[:4],
                },
                "verification": verify,
                "repeat_unchanged_upload": {
                    "exit_code": repeat_up.exit_code,
                    "put_requests": repeat_up.server_requests.get("put_requests"),
                    "errors": repeat_up.error_messages[:4],
                },
                "repeat_unchanged_download": {
                    "exit_code": repeat_down.exit_code,
                    "get_requests": repeat_down.server_requests.get("get_requests"),
                    "errors": repeat_down.error_messages[:4],
                },
                "repeat_unchanged_upload_put_requests": repeat_up.server_requests.get("put_requests"),
                "repeat_unchanged_download_get_requests": repeat_down.server_requests.get("get_requests"),
            }
        finally:
            ctx.server.stop()

    def scenario_large_files(self) -> dict:
        ctx = self.new_context("large_files")
        try:
            local = ctx.artifacts / "local"
            local.mkdir(parents=True)
            for idx, size_mb in ((0, 4), (1, 16)):
                p = local / f"large_{idx}_{size_mb}mb.bin"
                with open(p, "wb") as fh:
                    chunk = bytes([idx + 1]) * (1024 * 1024)
                    for _ in range(size_mb):
                        fh.write(chunk)
            env = ctx.env()
            up = run_rclone(ctx.command(SYNC_LOCAL_TO_REMOTE, local), env, str(ctx.artifacts), ctx.server, timeout=180)
            dl = ctx.artifacts / "downloaded"
            dl.mkdir()
            down = run_rclone(ctx.command(SYNC_REMOTE_TO_LOCAL, dl), env, str(ctx.artifacts), ctx.server, timeout=180)
            verify = compare_trees(local, dl)
            # Resume/retry with drop midway through large GET.
            dl_resume = ctx.artifacts / "downloaded_resume"
            dl_resume.mkdir()
            ctx.server.set_control(
                {"rules": [{"method": "GET", "path_contains": "16mb", "action": "drop_get_after_bytes", "bytes": 2 * 1024 * 1024, "limit": 2}]}
            )
            down_resume = run_rclone(ctx.command(SYNC_REMOTE_TO_LOCAL, dl_resume), env, str(ctx.artifacts), ctx.server, timeout=180)
            verify_resume = compare_trees(local, dl_resume)

            def brief(run: RunResult) -> dict:
                return {
                    "exit_code": run.exit_code,
                    "elapsed_s": run.elapsed_s,
                    "put_requests": run.server_requests.get("put_requests"),
                    "put_bytes": run.server_requests.get("put_bytes"),
                    "get_requests": run.server_requests.get("get_requests"),
                    "get_bytes": run.server_requests.get("get_bytes"),
                    "peak_rss_kb": run.peak_rss_kb,
                    "max_children": run.max_children,
                    "faults": run.server_requests.get("faults"),
                    "error_count": len(run.error_messages),
                    "sample_errors": run.error_messages[:4],
                }

            return {
                "scenario": "large files 4 MiB + 16 MiB with mid-stream drop",
                "upload": brief(up),
                "download": brief(down),
                "verification": verify,
                "download_with_transient_mid_stream_drop": {**brief(down_resume), "verification": verify_resume},
            }
        finally:
            ctx.server.stop()

    def scenario_cancel_recovery(self) -> dict:
        ctx = self.new_context("cancel_recovery")
        try:
            local = ctx.artifacts / "local"
            make_files(local, 20, 64 * 1024)
            seed_tree_from_local(local, ctx.server.root)
            env = ctx.env()

            def brief(run: RunResult) -> dict:
                return {
                    "exit_code": run.exit_code,
                    "elapsed_s": run.elapsed_s,
                    "timed_out_by_harness": run.timed_out,
                    "signal_sent": run.signal_sent,
                    "exit_after_signal_s": run.exit_after_signal_s,
                    "still_alive_after_signal": run.still_alive_after_signal,
                    "peak_rss_kb": run.peak_rss_kb,
                    "max_children": run.max_children,
                    "get_requests": run.server_requests.get("get_requests"),
                    "put_requests": run.server_requests.get("put_requests"),
                    "fault_events": run.server_requests.get("fault_events"),
                    "error_count": len(run.error_messages),
                    "sample_errors": run.error_messages[:3],
                }

            # Cancel a stalled download, then rerun the same sync to recover.
            ctx.server.set_control(
                {
                    "rules": [
                        {
                            "method": "GET",
                            "path_contains": "file_00000.bin",
                            "action": "stall_before_response",
                            "seconds": 600,
                            "limit": 1,
                        }
                    ]
                }
            )
            dl = ctx.artifacts / "downloaded"
            dl.mkdir()
            dl_cancelled = run_rclone(
                ctx.command(SYNC_REMOTE_TO_LOCAL, dl),
                env,
                str(ctx.artifacts),
                ctx.server,
                timeout=15,
                signal_after=1.0,
                signal_name="SIGTERM",
            )
            ctx.server.set_control({})
            dl_recovered = run_rclone(
                ctx.command(SYNC_REMOTE_TO_LOCAL, dl),
                env,
                str(ctx.artifacts),
                ctx.server,
                timeout=120,
            )
            dl_verify = compare_trees(local, dl)

            # Cancel a stalled upload, then rerun the same sync to recover.
            local_put = ctx.artifacts / "local_put"
            make_files(local_put, 5, 32 * 1024, prefix="put_file")
            ctx.server.set_control(
                {
                    "rules": [
                        {
                            "method": "PUT",
                            "path_contains": "put_file_00000.bin",
                            "action": "stall_before_response",
                            "seconds": 600,
                            "limit": 1,
                        }
                    ]
                }
            )
            up_cancelled = run_rclone(
                ctx.command(SYNC_LOCAL_TO_REMOTE, local_put, "wd:put_part"),
                env,
                str(ctx.artifacts),
                ctx.server,
                timeout=15,
                signal_after=1.0,
                signal_name="SIGTERM",
            )
            ctx.server.set_control({})
            up_recovered = run_rclone(
                ctx.command(SYNC_LOCAL_TO_REMOTE, local_put, "wd:put_part"),
                env,
                str(ctx.artifacts),
                ctx.server,
                timeout=120,
            )
            up_verify = compare_trees(local_put, ctx.server.root / "put_part")
            return {
                "scenario": "stalled download/upload cancelled with SIGTERM, then restart recovery",
                "download_cancelled": brief(dl_cancelled),
                "download_recovered": {**brief(dl_recovered), "verification": dl_verify},
                "upload_cancelled": brief(up_cancelled),
                "upload_recovered": {**brief(up_recovered), "verification": up_verify},
            }
        finally:
            ctx.server.stop()

    def scenario_mixed_large_payload(self) -> dict:
        """Measure a 1,093-file/~324 MiB payload plus interrupted download recovery.

        This intentionally creates local, remote, downloaded, and resumed-download
        trees (~1.3 GiB total) and takes roughly 60 s against loopback; keep the
        workdir disposable and allow extra disk headroom.
        """
        ctx = self.new_context("mixed_large_payload")
        try:
            local = ctx.artifacts / "local"
            local.mkdir(parents=True)
            large_path = local / "large_256mb.bin"
            pattern = bytes(((j * 17 + 3) % 251) for j in range(65536))
            chunk = (pattern * ((1024 * 1024) // len(pattern) + 1))[: 1024 * 1024]
            with open(large_path, "wb") as fh:
                for _ in range(MIXED_LARGE_LARGE_BYTES // (1024 * 1024)):
                    fh.write(chunk)
            make_files(
                local / "medium",
                MIXED_LARGE_MEDIUM_COUNT,
                MIXED_LARGE_MEDIUM_BYTES,
                prefix="medium",
            )
            make_files(
                local / "small",
                MIXED_LARGE_SMALL_COUNT,
                MIXED_LARGE_SMALL_BYTES,
                prefix="small",
            )
            for rel, data in MIXED_LARGE_UNICODE_FILES.items():
                path = local / rel
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_bytes(data)
            file_count = MIXED_LARGE_FILE_COUNT
            total_bytes = MIXED_LARGE_TOTAL_BYTES
            env = ctx.env()

            def brief(run: RunResult) -> dict:
                return {
                    "exit_code": run.exit_code,
                    "elapsed_s": run.elapsed_s,
                    "get_requests": run.server_requests.get("get_requests"),
                    "get_partial_requests": run.server_requests.get("get_partial_requests"),
                    "get_bytes": run.server_requests.get("get_bytes"),
                    "put_requests": run.server_requests.get("put_requests"),
                    "put_bytes": run.server_requests.get("put_bytes"),
                    "propfind_requests": run.server_requests.get("propfind_requests"),
                    "faults": run.server_requests.get("faults"),
                    "failed_requests": run.server_requests.get("failed_requests"),
                    "peak_rss_kb": run.peak_rss_kb,
                    "max_children": run.max_children,
                    "error_count": len(run.error_messages),
                    "sample_errors": run.error_messages[:4],
                }

            up = run_rclone(
                ctx.command(SYNC_LOCAL_TO_REMOTE, local),
                env,
                str(ctx.artifacts),
                ctx.server,
                timeout=600,
            )
            up_repeat = run_rclone(
                ctx.command(SYNC_LOCAL_TO_REMOTE, local),
                env,
                str(ctx.artifacts),
                ctx.server,
                timeout=600,
            )
            dl = ctx.artifacts / "downloaded"
            dl.mkdir()
            down = run_rclone(
                ctx.command(SYNC_REMOTE_TO_LOCAL, dl),
                env,
                str(ctx.artifacts),
                ctx.server,
                timeout=600,
            )
            down_repeat = run_rclone(
                ctx.command(SYNC_REMOTE_TO_LOCAL, dl),
                env,
                str(ctx.artifacts),
                ctx.server,
                timeout=600,
            )
            verify = compare_trees(local, dl)
            verify_remote = compare_trees(local, ctx.server.root)

            dl_resume = ctx.artifacts / "downloaded_resume"
            dl_resume.mkdir()
            ctx.server.set_control(
                {
                    "rules": [
                        {
                            "method": "GET",
                            "path_contains": "large_256mb.bin",
                            "action": "drop_get_after_bytes",
                            "bytes": 8 * 1024 * 1024,
                            "limit": 2,
                        }
                    ]
                }
            )
            down_resume = run_rclone(
                ctx.command(SYNC_REMOTE_TO_LOCAL, dl_resume),
                env,
                str(ctx.artifacts),
                ctx.server,
                timeout=600,
            )
            verify_resume = compare_trees(local, dl_resume)
            return {
                "scenario": "mixed payload: one 256 MiB file, 64 x 1 MiB files, 1024 x 4 KiB files, deep/Unicode names",
                "files": file_count,
                "total_bytes": total_bytes,
                "large_file_bytes": MIXED_LARGE_LARGE_BYTES,
                "upload": brief(up),
                "upload_repeat": brief(up_repeat),
                "download": brief(down),
                "download_repeat": brief(down_repeat),
                "verification": verify,
                "verification_against_remote": verify_remote,
                "download_with_transient_mid_stream_drop": {
                    **brief(down_resume),
                    "verification": verify_resume,
                },
            }
        finally:
            ctx.server.stop()

    def scenario_equal_size_large_edits(self) -> dict:
        ctx = self.new_context("equal_size_large_edits")
        try:
            local = ctx.artifacts / "local"
            local.mkdir(parents=True)
            small = local / "small.bin"
            large = local / "large.bin"
            small.write_bytes(b"S" * EQUAL_SIZE_SMALL_FILE_BYTES)
            large_bytes = bytearray(bytes((i * 29 + 11) % 251 for i in range(4096)))
            large_pattern = bytes(large_bytes)
            large_chunk = (large_pattern * ((EQUAL_SIZE_LARGE_FILE_BYTES // len(large_pattern)) + 1))[
                :EQUAL_SIZE_LARGE_FILE_BYTES
            ]
            large.write_bytes(large_chunk)
            base_mtime = int(time.time()) - 3600
            env = ctx.env()

            def normalize_mtimes(paths: list[Path], mtime: int) -> None:
                for path in paths:
                    if path.exists():
                        os.utime(path, (mtime, mtime))

            def brief(run: RunResult, mismatches: int) -> dict:
                return {
                    "exit_code": run.exit_code,
                    "elapsed_s": run.elapsed_s,
                    "put_requests": run.server_requests.get("put_requests"),
                    "put_bytes": run.server_requests.get("put_bytes"),
                    "get_requests": run.server_requests.get("get_requests"),
                    "propfind_requests": run.server_requests.get("propfind_requests"),
                    "peak_rss_kb": run.peak_rss_kb,
                    "max_children": run.max_children,
                    "error_count": len(run.error_messages),
                    "sample_errors": run.error_messages[:3],
                    "remote_content_mismatches_after": mismatches,
                }

            cases = [
                ("wd_no_checksum_mtime_changed_small", "wd", False, False, "small.bin"),
                ("wd_no_checksum_mtime_changed_large", "wd", False, False, "large.bin"),
                ("wd_no_checksum_mtime_preserved_small", "wd", False, True, "small.bin"),
                ("wd_no_checksum_mtime_preserved_large", "wd", False, True, "large.bin"),
                ("wd_checksum_mtime_changed_small", "wd", True, False, "small.bin"),
                ("wd_checksum_mtime_changed_large", "wd", True, False, "large.bin"),
                ("wd_checksum_mtime_preserved_small", "wd", True, True, "small.bin"),
                ("wd_checksum_mtime_preserved_large", "wd", True, True, "large.bin"),
                ("nc_no_checksum_mtime_changed_small", "nc", False, False, "small.bin"),
                ("nc_no_checksum_mtime_changed_large", "nc", False, False, "large.bin"),
                ("nc_no_checksum_mtime_preserved_small", "nc", False, True, "small.bin"),
                ("nc_no_checksum_mtime_preserved_large", "nc", False, True, "large.bin"),
                ("nc_checksum_mtime_changed_small", "nc", True, False, "small.bin"),
                ("nc_checksum_mtime_changed_large", "nc", True, False, "large.bin"),
                ("nc_checksum_mtime_preserved_small", "nc", True, True, "small.bin"),
                ("nc_checksum_mtime_preserved_large", "nc", True, True, "large.bin"),
            ]
            results = {}
            for label, vendor, checksum, preserve_mtime, filename in cases:
                seed_tree_from_local(local, ctx.server.root)
                normalize_mtimes([small, large], base_mtime)
                normalize_mtimes([ctx.server.root / "small.bin", ctx.server.root / "large.bin"], base_mtime)
                target = local / filename
                data = bytearray(target.read_bytes())
                data[-1] ^= 0x55
                target.write_bytes(data)
                os.utime(target, (base_mtime if preserve_mtime else base_mtime + 120,) * 2)
                ctx.server.set_control({})
                run = run_rclone(
                    ctx.command(SYNC_LOCAL_TO_REMOTE, local, f"{vendor}:", checksum=checksum),
                    env,
                    str(ctx.artifacts),
                    ctx.server,
                    timeout=240,
                )
                mismatches = compare_trees(local, ctx.server.root)["content_differences"]
                results[label] = {
                    **brief(run, mismatches),
                    "file": filename,
                    "file_bytes": EQUAL_SIZE_SMALL_FILE_BYTES
                    if filename == "small.bin"
                    else EQUAL_SIZE_LARGE_FILE_BYTES,
                }
            return {
                "scenario": "equal-size content edits on generic vs Nextcloud WebDAV for small and 16 MiB files",
                "files": 2,
                "small_file_bytes": EQUAL_SIZE_SMALL_FILE_BYTES,
                "large_file_bytes": EQUAL_SIZE_LARGE_FILE_BYTES,
                "cases": results,
            }
        finally:
            ctx.server.stop()

    def scenario_missing_metadata(self) -> dict:
        results = {}
        for vendor, label in (("nc", "nextcloud"), ("wd", "generic")):
            ctx = self.new_context(f"missing_lastmodified_{label}")
            try:
                local = ctx.artifacts / "local"
                make_files(local, 20, 1024)
                env = ctx.env()
                ctx.server.set_control({"propfind": {"include_lastmodified": False}})

                def brief(run: RunResult) -> dict:
                    return {
                        "exit_code": run.exit_code,
                        "elapsed_s": run.elapsed_s,
                        "get_requests": run.server_requests.get("get_requests"),
                        "get_bytes": run.server_requests.get("get_bytes"),
                        "put_requests": run.server_requests.get("put_requests"),
                        "put_bytes": run.server_requests.get("put_bytes"),
                        "propfind_requests": run.server_requests.get("propfind_requests"),
                        "proppatch_requests": run.server_requests.get("proppatch_requests"),
                        "peak_rss_kb": run.peak_rss_kb,
                        "max_children": run.max_children,
                        "error_count": len(run.error_messages),
                        "sample_errors": run.error_messages[:3],
                    }

                up1 = run_rclone(
                    ctx.command(SYNC_LOCAL_TO_REMOTE, local, f"{vendor}:"),
                    env,
                    str(ctx.artifacts),
                    ctx.server,
                    timeout=180,
                )
                up2 = run_rclone(
                    ctx.command(SYNC_LOCAL_TO_REMOTE, local, f"{vendor}:"),
                    env,
                    str(ctx.artifacts),
                    ctx.server,
                    timeout=180,
                )
                dl = ctx.artifacts / "downloaded"
                dl.mkdir()
                down1 = run_rclone(
                    ctx.command(SYNC_REMOTE_TO_LOCAL, dl, f"{vendor}:"),
                    env,
                    str(ctx.artifacts),
                    ctx.server,
                    timeout=180,
                )
                down2 = run_rclone(
                    ctx.command(SYNC_REMOTE_TO_LOCAL, dl, f"{vendor}:"),
                    env,
                    str(ctx.artifacts),
                    ctx.server,
                    timeout=180,
                )
                results[label] = {
                    "upload": brief(up1),
                    "upload_repeat": brief(up2),
                    "download": brief(down1),
                    "download_repeat": brief(down2),
                    "verification": compare_trees(local, dl),
                    "verification_against_remote": compare_trees(local, ctx.server.root),
                }
            finally:
                ctx.server.stop()
        return {
            "scenario": "PROPFIND without getlastmodified: upload, repeat, download, repeat",
            "files": 20,
            "file_bytes": 1024,
            "results": results,
        }

    def scenario_concurrent_triggers(self) -> dict:
        ctx = self.new_context("concurrent_triggers")
        try:
            local = ctx.artifacts / "local"
            make_files(local, 200, 1024)
            seed_tree_from_local(local, ctx.server.root)
            env = ctx.env()

            def run_concurrent(label: str) -> dict:
                cmd = ctx.command(SYNC_LOCAL_TO_REMOTE, local)
                procs = []
                start = time.monotonic()
                offset = ctx.server.log_size()
                for _ in range(4):
                    procs.append(
                        subprocess.Popen(
                            cmd,
                            env=env,
                            cwd=str(ctx.artifacts),
                            stdout=subprocess.PIPE,
                            stderr=subprocess.PIPE,
                            text=True,
                        )
                    )
                outcomes = []
                for proc in procs:
                    _out, err = proc.communicate(timeout=120)
                    errors = []
                    for line in err.splitlines():
                        stripped = line.strip()
                        if not stripped:
                            continue
                        try:
                            obj = json.loads(stripped)
                        except ValueError:
                            if "error" in stripped.lower():
                                errors.append(stripped)
                            continue
                        if str(obj.get("level", "")).lower() == "error":
                            errors.append(str(obj.get("msg", stripped)))
                    outcomes.append({"exit_code": proc.returncode, "errors": errors[:3]})
                elapsed = time.monotonic() - start
                records = ctx.server.read_log_since(offset)
                summary = summarize_requests(records)
                return {
                    "label": label,
                    "processes": outcomes,
                    "elapsed_s": round(elapsed, 3),
                    "server_requests": summary,
                    "verification": compare_trees(local, ctx.server.root),
                }

            unchanged = run_concurrent("four unchanged triggers")
            # Add new files so every concurrent process has work to do.
            new_files = ctx.artifacts / "new_files"
            make_files(new_files, 20, 1024, prefix="concurrent_new")
            for path in new_files.iterdir():
                path.rename(local / path.name)
            writing = run_concurrent("four overlapping write triggers for new files")
            return {
                "scenario": "four concurrent sync invocations for same paths (host equivalent of overlapping WorkManager runs before serialization)",
                "note": "SyncExecutionGate serializes in app; this measures simultaneous rclone processes without the gate",
                "unchanged": unchanged,
                "overlapping_writes": writing,
            }
        finally:
            ctx.server.stop()

    def scenario_bisync_long_lock_renewal(self) -> dict:
        ctx = self.new_context("bisync_long_lock_renewal")
        try:
            local = ctx.artifacts / "local"
            make_files(local, 105, 4096)
            env = ctx.env()
            cmd = ctx.command(SYNC_BIDIRECTIONAL_INITIAL, local, "wd:")
            ctx.server.set_control(
                {
                    "rules": [
                        {
                            "method": "PUT",
                            "action": "delay",
                            "seconds": 1.3,
                            "limit": -1,
                        }
                    ]
                }
            )

            def read_lock() -> dict | None:
                locks = sorted(Path(ctx.home_dir).rglob("*.lck"))
                if not locks:
                    return None
                path = locks[0]
                try:
                    stat = path.stat()
                except OSError:
                    return None
                try:
                    data = json.loads(path.read_text(encoding="utf-8"))
                except (OSError, ValueError):
                    data = {}
                return {
                    "path": str(path),
                    "PID": data.get("PID"),
                    "TimeRenewed": data.get("TimeRenewed"),
                    "TimeExpires": data.get("TimeExpires"),
                    "mtime_ns": stat.st_mtime_ns,
                }

            stdout_path = ctx.artifacts / "first_stdout.txt"
            stderr_path = ctx.artifacts / "first_stderr.txt"
            snapshots: list[dict] = []
            last_snapshot = -100.0
            concurrent_result = None
            timed_out = False
            peak_rss_kb = 0
            max_children = 0
            started = time.monotonic()
            with open(stdout_path, "w", encoding="utf-8") as out_f, open(
                stderr_path, "w", encoding="utf-8"
            ) as err_f:
                proc = subprocess.Popen(
                    cmd,
                    env=env,
                    cwd=str(ctx.artifacts),
                    stdout=out_f,
                    stderr=err_f,
                    text=True,
                    start_new_session=True,
                )
                try:
                    while proc.poll() is None:
                        t = time.monotonic() - started
                        peak_rss_kb = max(peak_rss_kb, _read_rss_kb(proc.pid))
                        max_children = max(max_children, len(_child_pids(proc.pid)))
                        lock = read_lock()
                        if lock is not None and t - last_snapshot >= 5.0:
                            snapshots.append({"t": round(t, 3), **lock})
                            last_snapshot = t
                        if concurrent_result is None and t >= 125.0:
                            before = read_lock()
                            concurrent_started = time.monotonic()
                            second = subprocess.run(
                                ctx.command(SYNC_BIDIRECTIONAL, local, "wd:"),
                                env=env,
                                cwd=str(ctx.artifacts),
                                capture_output=True,
                                text=True,
                                timeout=20,
                            )
                            concurrent_result = {
                                "started_at_s": round(t, 3),
                                "lock_before": before,
                                "elapsed_s": round(time.monotonic() - concurrent_started, 3),
                                "exit_code": second.returncode,
                                "stderr_tail": second.stderr[-1500:],
                            }
                        if t > 210.0:
                            timed_out = True
                            os.killpg(proc.pid, signal.SIGKILL)
                            proc.wait(timeout=5)
                            break
                        time.sleep(0.25)
                    proc.wait(timeout=5)
                finally:
                    if proc.poll() is None:
                        os.killpg(proc.pid, signal.SIGKILL)
                        proc.wait(timeout=5)
            elapsed = time.monotonic() - started
            stderr_text = stderr_path.read_text(encoding="utf-8", errors="replace")
            return {
                "scenario": "bisync --max-lock=2m renewal and concurrent rejection during a >2 min run",
                "parameters": {
                    "files": 105,
                    "file_size_bytes": 4096,
                    "put_delay_seconds": 1.3,
                    "snapshot_interval_seconds": 5.0,
                    "concurrent_invocation_at_seconds": 125.0,
                    "max_runtime_seconds": 210.0,
                    "poll_interval_seconds": 0.25,
                },
                "command": cmd,
                "first_exit_code": proc.returncode,
                "first_elapsed_s": round(elapsed, 3),
                "timed_out": timed_out,
                "peak_rss_kb": peak_rss_kb,
                "max_children": max_children,
                "snapshot_count": len(snapshots),
                "lock_snapshots": snapshots,
                "concurrent_invocation": concurrent_result,
                "lock_after_first_exit": read_lock(),
                "first_stderr_tail": stderr_text[-2000:],
                "verification": compare_trees(local, ctx.server.root),
                "server_requests": summarize_requests(ctx.server.read_log_since(0)),
            }
        finally:
            ctx.server.stop()


_MISSING = object()


def _is_int(value: object) -> bool:
    return isinstance(value, int) and not isinstance(value, bool)


def _is_number(value: object) -> bool:
    return isinstance(value, (int, float)) and not isinstance(value, bool)


def _parse_lock_timestamp(value: object) -> datetime | None:
    if not isinstance(value, str) or not value.strip():
        return None
    text = value.strip()
    if text.endswith(("Z", "z")):
        text = text[:-1] + "+00:00"
    try:
        parsed = datetime.fromisoformat(text)
    except ValueError:
        # Trim nanoseconds beyond microseconds for older fromisoformat parsers.
        match = re.match(r"^(.*\.\d{6})\d+(.*)$", text)
        if not match:
            return None
        try:
            parsed = datetime.fromisoformat(match.group(1) + match.group(2))
        except ValueError:
            return None
    if parsed.tzinfo is None:
        parsed = parsed.replace(tzinfo=timezone.utc)
    return parsed


class _ScenarioValidator:
    """Collect scenario-specific contract failures without aborting on malformed data."""

    def __init__(self, scenario: str):
        self.scenario = scenario
        self.failures: list[str] = []

    def fail(self, path: str, message: str) -> None:
        self.failures.append(f"{path}: {message}")

    def _path(self, path: str, key: str) -> str:
        return f"{path}.{key}" if path else key

    def value(self, obj: object, key: str, path: str) -> object:
        full = self._path(path, key)
        if not isinstance(obj, dict) or key not in obj:
            self.fail(full, "missing field")
            return _MISSING
        return obj[key]

    def mapping(self, obj: object, key: str, path: str) -> dict:
        full = self._path(path, key)
        value = self.value(obj, key, path)
        if value is _MISSING:
            return {}
        if not isinstance(value, dict):
            self.fail(full, f"expected object, got {type(value).__name__}")
            return {}
        return value

    def array(self, obj: object, key: str, path: str) -> list:
        full = self._path(path, key)
        value = self.value(obj, key, path)
        if value is _MISSING:
            return []
        if not isinstance(value, list):
            self.fail(full, f"expected array, got {type(value).__name__}")
            return []
        return value

    def expect(self, obj: object, key: str, expected: object, path: str) -> None:
        full = self._path(path, key)
        value = self.value(obj, key, path)
        if value is _MISSING:
            return
        if expected is None:
            matches = value is None
        elif isinstance(expected, bool):
            matches = isinstance(value, bool) and value is expected
        elif _is_int(expected):
            matches = _is_int(value) and value == expected
        else:
            matches = type(value) is type(expected) and value == expected
        if not matches:
            self.fail(full, f"expected {expected!r}, got {value!r}")

    def expect_nonempty_string(self, obj: object, key: str, path: str) -> str | None:
        full = self._path(path, key)
        value = self.value(obj, key, path)
        if value is _MISSING:
            return None
        if not isinstance(value, str) or not value.strip():
            self.fail(full, f"expected non-empty string, got {value!r}")
            return None
        return value

    def expect_positive_int(self, obj: object, key: str, path: str) -> None:
        full = self._path(path, key)
        value = self.value(obj, key, path)
        if value is _MISSING:
            return
        if not _is_int(value) or value <= 0:
            self.fail(full, f"expected positive integer, got {value!r}")

    def exit_code(self, run: dict, path: str, *, expect_zero: bool | None) -> None:
        code = self.value(run, "exit_code", path)
        if code is _MISSING:
            return
        if not _is_int(code):
            self.fail(f"{path}.exit_code", f"expected integer exit code, got {code!r}")
            return
        if expect_zero is True and code != 0:
            self.fail(f"{path}.exit_code", f"expected exit code 0, got {code}")
        elif expect_zero is False and code == 0:
            self.fail(
                f"{path}.exit_code",
                "expected nonzero exit code for documented failure/fault-injection case, got 0",
            )
        if expect_zero is True:
            if run.get("timed_out_by_harness") is True:
                self.fail(f"{path}.timed_out_by_harness", "expected run to finish without a harness timeout")
            if run.get("still_alive_after_signal") is True:
                self.fail(f"{path}.still_alive_after_signal", "expected run to terminate")

    def comparison(
        self,
        value: object,
        path: str,
        *,
        expect_identical: bool | None = None,
        left_files: int | None = None,
        right_files: int | None = None,
    ) -> dict:
        if not isinstance(value, dict):
            self.fail(path, "missing comparison object")
            return {}
        counts: dict[str, int] = {}
        for key in ("left_files", "right_files", "only_left", "only_right", "content_differences"):
            raw = value.get(key, _MISSING)
            if raw is _MISSING:
                self.fail(f"{path}.{key}", "missing field")
            elif not _is_int(raw) or raw < 0:
                self.fail(f"{path}.{key}", f"expected nonnegative integer, got {raw!r}")
            else:
                counts[key] = raw
        identical = value.get("identical", _MISSING)
        if identical is _MISSING:
            self.fail(f"{path}.identical", "missing field")
        elif not isinstance(identical, bool):
            self.fail(f"{path}.identical", f"expected boolean, got {identical!r}")
        else:
            required = ("only_left", "only_right", "content_differences")
            if all(key in counts for key in required):
                calculated = all(counts[key] == 0 for key in required)
                if identical is not calculated:
                    self.fail(
                        f"{path}.identical",
                        f"inconsistent with difference counts (claimed {identical}, counts imply {calculated})",
                    )
            if expect_identical is not None and identical is not expect_identical:
                self.fail(f"{path}.identical", f"expected {expect_identical}, got {identical}")
        if expect_identical is True:
            for key in ("only_left", "only_right", "content_differences"):
                if key in counts and counts[key] != 0:
                    self.fail(f"{path}.{key}", f"expected 0 for identical trees, got {counts[key]}")
        if left_files is not None and "left_files" in counts and counts["left_files"] != left_files:
            self.fail(f"{path}.left_files", f"expected {left_files}, got {counts['left_files']}")
        if right_files is not None and "right_files" in counts and counts["right_files"] != right_files:
            self.fail(f"{path}.right_files", f"expected {right_files}, got {counts['right_files']}")
        return value

    def validate_unchanged(self, data: dict, expected_files: int) -> None:
        root = self.scenario
        self.expect(data, "files", expected_files, root)
        upload = self.mapping(data, "upload_repeat", root)
        for label in ("first", "second"):
            path = f"{root}.upload_repeat.{label}"
            run = self.mapping(upload, label, f"{root}.upload_repeat")
            self.exit_code(run, path, expect_zero=True)
            self.expect(run, "put_requests", 0, path)
        download = self.mapping(data, "download_repeat", root)
        first_path = f"{root}.download_repeat.first"
        first = self.mapping(download, "first", f"{root}.download_repeat")
        self.exit_code(first, first_path, expect_zero=True)
        self.expect(first, "get_requests", expected_files, first_path)
        second_path = f"{root}.download_repeat.second"
        second = self.mapping(download, "second", f"{root}.download_repeat")
        self.exit_code(second, second_path, expect_zero=True)
        self.expect(second, "get_requests", 0, second_path)
        verification = self.value(data, "verification", root)
        self.comparison(
            verification,
            f"{root}.verification",
            expect_identical=True,
            left_files=expected_files,
            right_files=expected_files,
        )

    def validate_incremental(self, data: dict) -> None:
        root = self.scenario
        self.expect(data, "changed_same_size_files_per_batch", 10, root)
        baseline = self.mapping(data, "baseline", root)
        self.exit_code(baseline, f"{root}.baseline", expect_zero=True)
        expected_mismatches = {
            # Generic WebDAV has no modtime precision or common hash: same-size
            # edits are documented negative controls.
            "wd_no_checksum_same_size": 10,
            "wd_checksum_same_size": 10,
            "nc_no_checksum_same_size_legacy_env": 10,
            # Modern modtime handling, hashes, and size changes must detect edits.
            "nc_no_checksum_same_size_modern_env": 0,
            "nc_checksum_same_size": 0,
            "wd_size_changing": 0,
        }
        for key, expected in expected_mismatches.items():
            path = f"{root}.{key}"
            run = self.mapping(data, key, root)
            self.exit_code(run, path, expect_zero=True)
            self.expect(run, "remote_content_mismatches_after", expected, path)

    def validate_checksums(self, data: dict) -> None:
        root = self.scenario
        modes = self.mapping(data, "modes", root)
        for mode in ("correct", "omit"):
            path = f"{root}.modes.{mode}"
            section = self.mapping(modes, mode, f"{root}.modes")
            first = self.mapping(section, "first_download", path)
            self.exit_code(first, f"{path}.first_download", expect_zero=True)
            self.expect(first, "get_requests", 200, f"{path}.first_download")
            self.expect(first, "error_count", 0, f"{path}.first_download")
            self.comparison(
                section.get("verification_after_first"),
                f"{path}.verification_after_first",
                expect_identical=True,
                left_files=200,
                right_files=200,
            )
            repeat = self.mapping(section, "repeat_unchanged", path)
            self.exit_code(repeat, f"{path}.repeat_unchanged", expect_zero=True)
            self.expect(repeat, "get_requests", 0, f"{path}.repeat_unchanged")
            self.expect(repeat, "error_count", 0, f"{path}.repeat_unchanged")
            self.comparison(
                section.get("verification_after_repeat"),
                f"{path}.verification_after_repeat",
                expect_identical=True,
                left_files=200,
                right_files=200,
            )

        wrong_path = f"{root}.modes.wrong"
        wrong = self.mapping(modes, "wrong", f"{root}.modes")
        for label, comparison_key in (
            ("first_download", "verification_after_first"),
            ("repeat_unchanged", "verification_after_repeat"),
        ):
            run_path = f"{wrong_path}.{label}"
            run = self.mapping(wrong, label, wrong_path)
            self.exit_code(run, run_path, expect_zero=False)
            self.expect_positive_int(run, "error_count", run_path)
            checksum_messages = self.array(run, "checksum_messages", run_path)
            if "checksum_messages" in run and not checksum_messages:
                self.fail(f"{run_path}.checksum_messages", "expected checksum/hash diagnostics")
            comparison_path = f"{wrong_path}.{comparison_key}"
            comparison = self.comparison(
                wrong.get(comparison_key),
                comparison_path,
                expect_identical=False,
                left_files=200,
                right_files=11,
            )
            self.expect(comparison, "only_left", 189, comparison_path)
            self.expect(comparison, "only_right", 0, comparison_path)
            self.expect(comparison, "content_differences", 0, comparison_path)

        upload_path = f"{root}.modes.local_to_remote_wrong"
        upload = self.mapping(modes, "local_to_remote_wrong", f"{root}.modes")
        for label in ("first_upload", "repeat_unchanged"):
            run_path = f"{upload_path}.{label}"
            run = self.mapping(upload, label, upload_path)
            self.exit_code(run, run_path, expect_zero=False)
            self.expect_positive_int(run, "error_count", run_path)
            checksum_messages = self.array(run, "checksum_messages", run_path)
            if "checksum_messages" in run and not checksum_messages:
                self.fail(f"{run_path}.checksum_messages", "expected checksum/hash diagnostics")
        upload_comparison_path = f"{upload_path}.verification_vs_source"
        upload_comparison = self.comparison(
            upload.get("verification_vs_source"),
            upload_comparison_path,
            expect_identical=False,
            left_files=200,
            right_files=11,
        )
        self.expect(upload_comparison, "only_left", 189, upload_comparison_path)
        self.expect(upload_comparison, "only_right", 0, upload_comparison_path)
        self.expect(upload_comparison, "content_differences", 0, upload_comparison_path)

    def validate_timestamp_precision(self, data: dict) -> None:
        root = self.scenario
        results = self.mapping(data, "results", root)
        for legacy, label in ((True, "legacy_no_set_modtime"), (False, "modern_modtime_enabled")):
            path = f"{root}.results.{label}"
            section = self.mapping(results, label, f"{root}.results")
            self.expect(section, "download_first_get_requests", 100, path)
            self.expect(section, "download_first_exit_code", 0, path)
            self.expect(section, "download_first_error_count", 0, path)
            self.comparison(
                section.get("verification_after_first_download"),
                f"{path}.verification_after_first_download",
                expect_identical=True,
                left_files=100,
                right_files=100,
            )
            second = self.mapping(section, "download_after_mtime_shift", path)
            self.exit_code(second, f"{path}.download_after_mtime_shift", expect_zero=True)
            self.expect(second, "get_requests", 0, f"{path}.download_after_mtime_shift")
            self.expect(second, "get_bytes", 0, f"{path}.download_after_mtime_shift")
            self.expect(second, "error_count", 0, f"{path}.download_after_mtime_shift")
            upload = self.mapping(section, "upload_after_mtime_shift", path)
            self.exit_code(upload, f"{path}.upload_after_mtime_shift", expect_zero=True)
            self.expect(upload, "put_requests", 0, f"{path}.upload_after_mtime_shift")
            self.expect(upload, "put_bytes", 0, f"{path}.upload_after_mtime_shift")
            self.expect(
                upload,
                "proppatch_requests",
                0 if legacy else 100,
                f"{path}.upload_after_mtime_shift",
            )
            self.expect(upload, "error_count", 0, f"{path}.upload_after_mtime_shift")

    def validate_interrupted(self, data: dict) -> None:
        root = self.scenario
        download_path = f"{root}.download_with_transient_drops"
        download = self.mapping(data, "download_with_transient_drops", root)
        self.exit_code(download, download_path, expect_zero=True)
        self.expect(download, "error_count", 0, download_path)
        faults = self.mapping(download, "faults", download_path)
        self.expect(faults, "drop_get", 3, download_path + ".faults")
        self.comparison(
            download.get("verification"),
            f"{download_path}.verification",
            expect_identical=True,
            left_files=20,
            right_files=20,
        )

        upload_path = f"{root}.upload_with_transient_drops"
        upload = self.mapping(data, "upload_with_transient_drops", root)
        self.exit_code(upload, upload_path, expect_zero=True)
        self.expect(upload, "error_count", 0, upload_path)
        upload_faults = self.mapping(upload, "faults", upload_path)
        self.expect(upload_faults, "drop_put", 3, upload_path + ".faults")
        self.comparison(
            upload.get("verification"),
            f"{upload_path}.verification",
            expect_identical=True,
            left_files=5,
            right_files=5,
        )

        failed_path = f"{root}.download_retry_exhausted"
        failed = self.mapping(data, "download_retry_exhausted", root)
        self.exit_code(failed, failed_path, expect_zero=False)
        self.expect_positive_int(failed, "error_count", failed_path)
        retry_messages = self.array(failed, "retry_messages", failed_path)
        if "retry_messages" in failed and not retry_messages:
            self.fail(f"{failed_path}.retry_messages", "expected retry/failure diagnostics")
        failed_faults = self.mapping(failed, "faults", failed_path)
        self.expect_positive_int(failed_faults, "drop_get", failed_path + ".faults")
        verification = self.comparison(
            failed.get("verification_against_source"),
            f"{failed_path}.verification_against_source",
            expect_identical=False,
            left_files=20,
            right_files=19,
        )
        self.expect(verification, "only_left", 1, f"{failed_path}.verification_against_source")
        self.expect(verification, "only_right", 0, f"{failed_path}.verification_against_source")
        self.expect(verification, "content_differences", 0, f"{failed_path}.verification_against_source")

    def validate_stall_cancel(self, data: dict) -> None:
        root = self.scenario
        stalled_path = f"{root}.production_stall_without_timeout"
        stalled = self.mapping(data, "production_stall_without_timeout", root)
        self.expect(stalled, "timed_out_by_harness", True, stalled_path)
        self.exit_code(stalled, stalled_path, expect_zero=False)
        self.expect(stalled, "signal_sent", None, stalled_path)

        cancelled_path = f"{root}.production_stall_with_sigterm_cancel"
        cancelled = self.mapping(data, "production_stall_with_sigterm_cancel", root)
        self.expect(cancelled, "timed_out_by_harness", False, cancelled_path)
        self.expect(cancelled, "signal_sent", "SIGTERM", cancelled_path)
        self.exit_code(cancelled, cancelled_path, expect_zero=False)
        self.expect(cancelled, "still_alive_after_signal", False, cancelled_path)
        exit_after = self.value(cancelled, "exit_after_signal_s", cancelled_path)
        if exit_after is _MISSING:
            pass
        elif not isinstance(exit_after, (int, float)) or isinstance(exit_after, bool) or not 0 <= exit_after <= 5:
            self.fail(f"{cancelled_path}.exit_after_signal_s", f"expected 0..5 seconds, got {exit_after!r}")

        stopped = self.mapping(data, "stopped_process_sigterm_escalation", root)
        self.expect(
            stopped,
            "still_alive_1_5s_after_sigterm",
            True,
            f"{root}.stopped_process_sigterm_escalation",
        )

        diagnostic_path = f"{root}.diagnostic_explicit_timeout"
        diagnostic = self.mapping(data, "diagnostic_explicit_timeout", root)
        self.expect(diagnostic, "timed_out_by_harness", False, diagnostic_path)
        self.exit_code(diagnostic, diagnostic_path, expect_zero=True)
        self.expect(diagnostic, "still_alive_after_signal", False, diagnostic_path)

    def validate_cancel_restart(self, data: dict) -> None:
        root = self.scenario
        graceful_path = f"{root}.initial_resync_cancelled_sigterm"
        graceful = self.mapping(data, "initial_resync_cancelled_sigterm", root)
        self.expect(graceful, "signal_sent", "SIGTERM", graceful_path)
        self.exit_code(graceful, graceful_path, expect_zero=False)
        self.expect(graceful, "still_alive_after_signal", False, graceful_path)
        locks_after_graceful = self.array(graceful, "lock_files_after", graceful_path)
        if "lock_files_after" in graceful and locks_after_graceful:
            self.fail(f"{graceful_path}.lock_files_after", "expected graceful SIGTERM to remove bisync locks")

        hard_path = f"{root}.hard_killed_sigkill"
        hard = self.mapping(data, "hard_killed_sigkill", root)
        self.expect(hard, "signal_sent", "SIGKILL", hard_path)
        self.exit_code(hard, hard_path, expect_zero=False)
        hard_locks = self.array(hard, "lock_files_after", hard_path)
        if "lock_files_after" in hard and not hard_locks:
            self.fail(f"{hard_path}.lock_files_after", "expected SIGKILL to leave a bisync lock file")
        lock_metadata = self.array(hard, "lock_metadata_after", hard_path)
        if "lock_metadata_after" in hard and not lock_metadata:
            self.fail(f"{hard_path}.lock_metadata_after", "expected metadata for the leftover lock")
        for index, metadata in enumerate(lock_metadata):
            item_path = f"{hard_path}.lock_metadata_after[{index}]"
            if not isinstance(metadata, dict):
                self.fail(item_path, "expected object")
                continue
            self.expect_nonempty_string(metadata, "TimeExpires", item_path)
            self.expect_nonempty_string(metadata, "TimeRenewed", item_path)

        plain_path = f"{root}.next_incremental_with_leftover_lock"
        plain = self.mapping(data, "next_incremental_with_leftover_lock", root)
        self.exit_code(plain, plain_path, expect_zero=False)
        self.expect(plain, "lock_error", True, plain_path)

        resync_path = f"{root}.next_resync_with_leftover_lock"
        resync = self.mapping(data, "next_resync_with_leftover_lock", root)
        self.exit_code(resync, resync_path, expect_zero=False)
        self.expect(resync, "lock_error", True, resync_path)

        expired_inc_path = f"{root}.after_lock_expiry_incremental"
        expired_inc = self.mapping(data, "after_lock_expiry_incremental", root)
        if not expired_inc:
            self.fail(expired_inc_path, "expected non-empty incremental run result after lock expiry")
        self.exit_code(expired_inc, expired_inc_path, expect_zero=False)
        self.expect(expired_inc, "lock_error", False, expired_inc_path)

        expired_resync_path = f"{root}.after_lock_expiry_resync"
        expired_resync = self.mapping(data, "after_lock_expiry_resync", root)
        if not expired_resync:
            self.fail(expired_resync_path, "expected non-empty resync run result after lock expiry")
        self.exit_code(expired_resync, expired_resync_path, expect_zero=True)

    def validate_interrupted_incremental(self, data: dict) -> None:
        root = self.scenario
        for label, recover in (
            ("without_recover_control", False),
            ("production_with_recover", True),
        ):
            path = f"{root}.{label}"
            variant = self.mapping(data, label, root)
            initial = self.mapping(variant, "initial_resync", path)
            self.exit_code(initial, f"{path}.initial_resync", expect_zero=True)
            baseline = self.mapping(variant, "incremental_baseline", path)
            self.exit_code(baseline, f"{path}.incremental_baseline", expect_zero=True)

            killed_path = f"{path}.killed_incremental"
            killed = self.mapping(variant, "killed_incremental", path)
            self.expect(killed, "signal_sent", "SIGKILL", killed_path)
            self.exit_code(killed, killed_path, expect_zero=False)
            locks = self.array(killed, "locks_after", killed_path)
            if "locks_after" in killed and not locks:
                self.fail(f"{killed_path}.locks_after", "expected an aged bisync lock after SIGKILL")
            for index, lock in enumerate(locks):
                lock_path = f"{killed_path}.locks_after[{index}]"
                if not isinstance(lock, dict):
                    self.fail(lock_path, "expected object")
                    continue
                self.expect_nonempty_string(lock, "TimeRenewed", lock_path)
                self.expect_nonempty_string(lock, "TimeExpires", lock_path)
            before_retry = self.comparison(
                killed.get("verification_before_retry"),
                f"{killed_path}.verification_before_retry",
                expect_identical=False,
                left_files=30,
                right_files=30,
            )
            self.expect(before_retry, "only_left", 0, f"{killed_path}.verification_before_retry")
            self.expect(before_retry, "only_right", 0, f"{killed_path}.verification_before_retry")

            next_path = f"{path}.next_incremental_after_lock_expiry"
            next_run = self.mapping(variant, "next_incremental_after_lock_expiry", path)
            self.expect(next_run, "lock_error", False, next_path)
            if recover:
                self.exit_code(next_run, next_path, expect_zero=True)
                self.expect(next_run, "requires_resync", False, next_path)
                self.comparison(
                    next_run.get("verification"),
                    f"{next_path}.verification",
                    expect_identical=True,
                    left_files=30,
                    right_files=30,
                )
                conflict_path = f"{path}.conflict_after_recovery"
                conflict = self.mapping(variant, "conflict_after_recovery", path)
                if not conflict:
                    self.fail(conflict_path, "expected conflict recovery result with --recover")
                else:
                    self.exit_code(conflict, conflict_path, expect_zero=True)
                    self.expect(conflict, "original_present_local", False, conflict_path)
                    self.expect(conflict, "original_present_remote", False, conflict_path)
                    self.expect(conflict, "both_versions_preserved", True, conflict_path)
            else:
                self.exit_code(next_run, next_path, expect_zero=False)
                self.expect(next_run, "requires_resync", True, next_path)
                remaining = self.comparison(
                    next_run.get("verification"),
                    f"{next_path}.verification",
                    expect_identical=False,
                    left_files=30,
                    right_files=30,
                )
                self.expect(remaining, "only_left", 0, f"{next_path}.verification")
                self.expect(remaining, "only_right", 0, f"{next_path}.verification")
                self.expect_positive_int(remaining, "content_differences", f"{next_path}.verification")
                self.expect(variant, "conflict_after_recovery", None, path)

    def validate_unicode_nested(self, data: dict) -> None:
        root = self.scenario
        self.expect(data, "files", 6, root)
        upload_path = f"{root}.upload"
        upload = self.mapping(data, "upload", root)
        self.exit_code(upload, upload_path, expect_zero=True)
        self.expect(upload, "put_requests", 6, upload_path)
        self.expect_positive_int(upload, "put_bytes", upload_path)
        upload_errors = self.array(upload, "errors", upload_path)
        if "errors" in upload and upload_errors:
            self.fail(f"{upload_path}.errors", f"expected no upload errors, got {upload_errors!r}")
        download_path = f"{root}.download"
        download = self.mapping(data, "download", root)
        self.exit_code(download, download_path, expect_zero=True)
        self.expect(download, "get_requests", 6, download_path)
        self.expect_positive_int(download, "get_bytes", download_path)
        download_errors = self.array(download, "errors", download_path)
        if "errors" in download and download_errors:
            self.fail(f"{download_path}.errors", f"expected no download errors, got {download_errors!r}")
        self.comparison(
            data.get("verification"),
            f"{root}.verification",
            expect_identical=True,
            left_files=6,
            right_files=6,
        )
        repeat_upload_path = f"{root}.repeat_unchanged_upload"
        repeat_upload = self.mapping(data, "repeat_unchanged_upload", root)
        self.exit_code(repeat_upload, repeat_upload_path, expect_zero=True)
        self.expect(repeat_upload, "put_requests", 0, repeat_upload_path)
        repeat_upload_errors = self.array(repeat_upload, "errors", repeat_upload_path)
        if "errors" in repeat_upload and repeat_upload_errors:
            self.fail(f"{repeat_upload_path}.errors", f"expected no repeat upload errors, got {repeat_upload_errors!r}")
        repeat_download_path = f"{root}.repeat_unchanged_download"
        repeat_download = self.mapping(data, "repeat_unchanged_download", root)
        self.exit_code(repeat_download, repeat_download_path, expect_zero=True)
        self.expect(repeat_download, "get_requests", 0, repeat_download_path)
        repeat_download_errors = self.array(repeat_download, "errors", repeat_download_path)
        if "errors" in repeat_download and repeat_download_errors:
            self.fail(
                f"{repeat_download_path}.errors",
                f"expected no repeat download errors, got {repeat_download_errors!r}",
            )
        self.expect(data, "repeat_unchanged_upload_put_requests", 0, root)
        self.expect(data, "repeat_unchanged_download_get_requests", 0, root)

    def validate_large_files(self, data: dict) -> None:
        root = self.scenario
        total_bytes = 20 * 1024 * 1024
        upload_path = f"{root}.upload"
        upload = self.mapping(data, "upload", root)
        self.exit_code(upload, upload_path, expect_zero=True)
        self.expect(upload, "put_requests", 2, upload_path)
        self.expect(upload, "put_bytes", total_bytes, upload_path)
        self.expect(upload, "error_count", 0, upload_path)
        download_path = f"{root}.download"
        download = self.mapping(data, "download", root)
        self.exit_code(download, download_path, expect_zero=True)
        self.expect(download, "get_requests", 2, download_path)
        self.expect(download, "get_bytes", total_bytes, download_path)
        self.expect(download, "error_count", 0, download_path)
        self.comparison(
            data.get("verification"),
            f"{root}.verification",
            expect_identical=True,
            left_files=2,
            right_files=2,
        )
        resume_path = f"{root}.download_with_transient_mid_stream_drop"
        resume = self.mapping(data, "download_with_transient_mid_stream_drop", root)
        self.exit_code(resume, resume_path, expect_zero=True)
        self.expect(resume, "error_count", 0, resume_path)
        self.expect(resume, "get_requests", 4, resume_path)
        self.expect(resume, "get_bytes", total_bytes, resume_path)
        resume_faults = self.mapping(resume, "faults", resume_path)
        self.expect(resume_faults, "drop_get", 2, resume_path + ".faults")
        self.comparison(
            resume.get("verification"),
            f"{resume_path}.verification",
            expect_identical=True,
            left_files=2,
            right_files=2,
        )

    def validate_concurrent_triggers(self, data: dict) -> None:
        root = self.scenario
        unchanged_path = f"{root}.unchanged"
        unchanged = self.mapping(data, "unchanged", root)
        processes = self.array(unchanged, "processes", unchanged_path)
        if "processes" in unchanged and len(processes) != 4:
            self.fail(f"{unchanged_path}.processes", f"expected 4 process outcomes, got {len(processes)}")
        for index, process in enumerate(processes):
            process_path = f"{unchanged_path}.processes[{index}]"
            if not isinstance(process, dict):
                self.fail(process_path, "expected object")
                continue
            self.exit_code(process, process_path, expect_zero=True)
        self.comparison(
            unchanged.get("verification"),
            f"{unchanged_path}.verification",
            expect_identical=True,
            left_files=200,
            right_files=200,
        )

        writing_path = f"{root}.overlapping_writes"
        writing = self.mapping(data, "overlapping_writes", root)
        write_processes = self.array(writing, "processes", writing_path)
        if "processes" in writing and len(write_processes) != 4:
            self.fail(f"{writing_path}.processes", f"expected 4 process outcomes, got {len(write_processes)}")
        # Unguarded overlapping triggers may expose race errors; that is the
        # negative-control behavior being measured. Final data must still match.
        for index, process in enumerate(write_processes):
            process_path = f"{writing_path}.processes[{index}]"
            if not isinstance(process, dict):
                self.fail(process_path, "expected object")
                continue
            self.exit_code(process, process_path, expect_zero=None)
        self.comparison(
            writing.get("verification"),
            f"{writing_path}.verification",
            expect_identical=True,
            left_files=220,
            right_files=220,
        )

    def validate_cancel_recovery(self, data: dict) -> None:
        root = self.scenario
        for label, files, expected_requests, request_key in (
            ("download", 20, 20, "get_requests"),
            ("upload", 5, 5, "put_requests"),
        ):
            cancelled_path = f"{root}.{label}_cancelled"
            cancelled = self.mapping(data, f"{label}_cancelled", root)
            self.expect(cancelled, "signal_sent", "SIGTERM", cancelled_path)
            self.exit_code(cancelled, cancelled_path, expect_zero=False)
            self.expect(cancelled, "timed_out_by_harness", False, cancelled_path)
            self.expect(cancelled, "still_alive_after_signal", False, cancelled_path)
            faults_path = f"{cancelled_path}.fault_events"
            fault_events = self.mapping(cancelled, "fault_events", cancelled_path)
            self.expect(
                fault_events,
                "fault_applied:stall_before_response",
                1,
                faults_path,
            )
            exit_after = self.value(cancelled, "exit_after_signal_s", cancelled_path)
            if exit_after is _MISSING:
                pass
            elif not _is_number(exit_after) or not 0 <= float(exit_after) <= 5:
                self.fail(
                    f"{cancelled_path}.exit_after_signal_s",
                    f"expected 0..5 seconds, got {exit_after!r}",
                )
            recovered_path = f"{root}.{label}_recovered"
            recovered = self.mapping(data, f"{label}_recovered", root)
            self.exit_code(recovered, recovered_path, expect_zero=True)
            self.expect(recovered, "error_count", 0, recovered_path)
            self.expect(recovered, request_key, expected_requests, recovered_path)
            self.comparison(
                recovered.get("verification"),
                f"{recovered_path}.verification",
                expect_identical=True,
                left_files=files,
                right_files=files,
            )

    def validate_mixed_large_payload(self, data: dict) -> None:
        root = self.scenario
        self.expect(data, "files", MIXED_LARGE_FILE_COUNT, root)
        self.expect(data, "total_bytes", MIXED_LARGE_TOTAL_BYTES, root)
        self.expect(data, "large_file_bytes", MIXED_LARGE_LARGE_BYTES, root)

        upload_path = f"{root}.upload"
        upload = self.mapping(data, "upload", root)
        self.exit_code(upload, upload_path, expect_zero=True)
        self.expect(upload, "put_requests", MIXED_LARGE_FILE_COUNT, upload_path)
        self.expect(upload, "put_bytes", MIXED_LARGE_TOTAL_BYTES, upload_path)
        self.expect(upload, "get_requests", 0, upload_path)
        self.expect(upload, "error_count", 0, upload_path)

        repeat_up_path = f"{root}.upload_repeat"
        repeat_up = self.mapping(data, "upload_repeat", root)
        self.exit_code(repeat_up, repeat_up_path, expect_zero=True)
        self.expect(repeat_up, "put_requests", 0, repeat_up_path)
        self.expect(repeat_up, "put_bytes", 0, repeat_up_path)
        self.expect(repeat_up, "get_requests", 0, repeat_up_path)
        self.expect(repeat_up, "get_partial_requests", 0, repeat_up_path)
        self.expect(repeat_up, "error_count", 0, repeat_up_path)

        download_path = f"{root}.download"
        download = self.mapping(data, "download", root)
        self.exit_code(download, download_path, expect_zero=True)
        # rclone fetches the 256 MiB file as four parallel range GETs, so
        # the request count is files + 3 rather than one GET per file.
        self.expect(download, "get_requests", MIXED_LARGE_FILE_COUNT + 3, download_path)
        self.expect(download, "get_partial_requests", 4, download_path)
        self.expect(download, "get_bytes", MIXED_LARGE_TOTAL_BYTES, download_path)
        self.expect(download, "put_requests", 0, download_path)
        self.expect(download, "error_count", 0, download_path)

        repeat_down_path = f"{root}.download_repeat"
        repeat_down = self.mapping(data, "download_repeat", root)
        self.exit_code(repeat_down, repeat_down_path, expect_zero=True)
        self.expect(repeat_down, "get_requests", 0, repeat_down_path)
        self.expect(repeat_down, "get_partial_requests", 0, repeat_down_path)
        self.expect(repeat_down, "get_bytes", 0, repeat_down_path)
        self.expect(repeat_down, "error_count", 0, repeat_down_path)

        for key in ("verification", "verification_against_remote"):
            self.comparison(
                data.get(key),
                f"{root}.{key}",
                expect_identical=True,
                left_files=MIXED_LARGE_FILE_COUNT,
                right_files=MIXED_LARGE_FILE_COUNT,
            )

        resume_path = f"{root}.download_with_transient_mid_stream_drop"
        resume = self.mapping(data, "download_with_transient_mid_stream_drop", root)
        self.exit_code(resume, resume_path, expect_zero=True)
        self.expect(resume, "error_count", 0, resume_path)
        self.expect(resume, "get_requests", MIXED_LARGE_FILE_COUNT + 3 + 2, resume_path)
        self.expect(resume, "get_partial_requests", 4, resume_path)
        self.expect(resume, "get_bytes", MIXED_LARGE_TOTAL_BYTES, resume_path)
        self.expect(resume, "failed_requests", 2, resume_path)
        faults = self.mapping(resume, "faults", resume_path)
        self.expect(faults, "drop_get", 2, resume_path + ".faults")
        self.comparison(
            resume.get("verification"),
            f"{resume_path}.verification",
            expect_identical=True,
            left_files=MIXED_LARGE_FILE_COUNT,
            right_files=MIXED_LARGE_FILE_COUNT,
        )

    def validate_equal_size_large_edits(self, data: dict) -> None:
        root = self.scenario
        self.expect(data, "files", 2, root)
        self.expect(data, "small_file_bytes", EQUAL_SIZE_SMALL_FILE_BYTES, root)
        self.expect(data, "large_file_bytes", EQUAL_SIZE_LARGE_FILE_BYTES, root)
        cases = self.mapping(data, "cases", root)
        expected_cases = {
            "wd_no_checksum_mtime_changed_small": ("small.bin", 0, 1),
            "wd_no_checksum_mtime_changed_large": ("large.bin", 0, 1),
            "wd_no_checksum_mtime_preserved_small": ("small.bin", 0, 1),
            "wd_no_checksum_mtime_preserved_large": ("large.bin", 0, 1),
            "wd_checksum_mtime_changed_small": ("small.bin", 0, 1),
            "wd_checksum_mtime_changed_large": ("large.bin", 0, 1),
            "wd_checksum_mtime_preserved_small": ("small.bin", 0, 1),
            "wd_checksum_mtime_preserved_large": ("large.bin", 0, 1),
            "nc_no_checksum_mtime_changed_small": ("small.bin", 1, 0),
            "nc_no_checksum_mtime_changed_large": ("large.bin", 1, 0),
            "nc_no_checksum_mtime_preserved_small": ("small.bin", 0, 1),
            "nc_no_checksum_mtime_preserved_large": ("large.bin", 0, 1),
            "nc_checksum_mtime_changed_small": ("small.bin", 1, 0),
            "nc_checksum_mtime_changed_large": ("large.bin", 1, 0),
            "nc_checksum_mtime_preserved_small": ("small.bin", 1, 0),
            "nc_checksum_mtime_preserved_large": ("large.bin", 1, 0),
        }
        if "cases" in data and set(cases) != set(expected_cases):
            self.fail(f"{root}.cases", f"expected cases {sorted(expected_cases)!r}, got {sorted(cases)!r}")
        for label, (filename, expected_put, expected_mismatches) in expected_cases.items():
            path = f"{root}.cases.{label}"
            run = self.mapping(cases, label, f"{root}.cases")
            self.expect(run, "file", filename, path)
            expected_bytes = (
                EQUAL_SIZE_SMALL_FILE_BYTES if filename == "small.bin" else EQUAL_SIZE_LARGE_FILE_BYTES
            )
            self.expect(run, "file_bytes", expected_bytes, path)
            self.exit_code(run, path, expect_zero=True)
            self.expect(run, "error_count", 0, path)
            self.expect(run, "get_requests", 0, path)
            self.expect(run, "put_requests", expected_put, path)
            self.expect(run, "put_bytes", expected_put * expected_bytes, path)
            self.expect(run, "remote_content_mismatches_after", expected_mismatches, path)

    def validate_missing_metadata(self, data: dict) -> None:
        root = self.scenario
        self.expect(data, "files", 20, root)
        self.expect(data, "file_bytes", 1024, root)
        results = self.mapping(data, "results", root)
        for label, expected_proppatch in (("nextcloud", 20), ("generic", 0)):
            path = f"{root}.results.{label}"
            section = self.mapping(results, label, f"{root}.results")
            upload_path = f"{path}.upload"
            upload = self.mapping(section, "upload", path)
            self.exit_code(upload, upload_path, expect_zero=True)
            self.expect(upload, "put_requests", 20, upload_path)
            self.expect(upload, "put_bytes", 20 * 1024, upload_path)
            self.expect(upload, "get_requests", 0, upload_path)
            self.expect(upload, "get_bytes", 0, upload_path)
            self.expect(upload, "error_count", 0, upload_path)

            repeat_up_path = f"{path}.upload_repeat"
            repeat_up = self.mapping(section, "upload_repeat", path)
            self.exit_code(repeat_up, repeat_up_path, expect_zero=True)
            self.expect(repeat_up, "put_requests", 0, repeat_up_path)
            self.expect(repeat_up, "put_bytes", 0, repeat_up_path)
            self.expect(repeat_up, "get_requests", 0, repeat_up_path)
            self.expect(repeat_up, "get_bytes", 0, repeat_up_path)
            self.expect(repeat_up, "proppatch_requests", expected_proppatch, repeat_up_path)
            self.expect(repeat_up, "error_count", 0, repeat_up_path)

            download_path = f"{path}.download"
            download = self.mapping(section, "download", path)
            self.exit_code(download, download_path, expect_zero=True)
            self.expect(download, "get_requests", 20, download_path)
            self.expect(download, "get_bytes", 20 * 1024, download_path)
            self.expect(download, "put_requests", 0, download_path)
            self.expect(download, "put_bytes", 0, download_path)
            self.expect(download, "error_count", 0, download_path)

            repeat_down_path = f"{path}.download_repeat"
            repeat_down = self.mapping(section, "download_repeat", path)
            self.exit_code(repeat_down, repeat_down_path, expect_zero=True)
            self.expect(repeat_down, "get_requests", 0, repeat_down_path)
            self.expect(repeat_down, "get_bytes", 0, repeat_down_path)
            self.expect(repeat_down, "put_requests", 0, repeat_down_path)
            self.expect(repeat_down, "put_bytes", 0, repeat_down_path)
            self.expect(repeat_down, "error_count", 0, repeat_down_path)

            for key in ("verification", "verification_against_remote"):
                self.comparison(
                    section.get(key),
                    f"{path}.{key}",
                    expect_identical=True,
                    left_files=20,
                    right_files=20,
                )

    def validate_bisync_long_lock_renewal(self, data: dict) -> None:
        root = self.scenario
        self.expect(data, "first_exit_code", 0, root)
        self.expect(data, "timed_out", False, root)

        command = self.array(data, "command", root)
        if "command" in data and "--max-lock=2m" not in command:
            self.fail(f"{root}.command", "expected bisync command with --max-lock=2m")

        parameters_path = f"{root}.parameters"
        parameters = self.mapping(data, "parameters", root)
        trigger_raw = self.value(parameters, "concurrent_invocation_at_seconds", parameters_path)
        trigger_at: float | None = None
        if trigger_raw is not _MISSING:
            if not _is_number(trigger_raw) or trigger_raw <= 0:
                self.fail(
                    f"{parameters_path}.concurrent_invocation_at_seconds",
                    f"expected positive number, got {trigger_raw!r}",
                )
            else:
                trigger_at = float(trigger_raw)

        snapshots = self.array(data, "lock_snapshots", root)
        self.expect_positive_int(data, "snapshot_count", root)
        if "snapshot_count" in data and "lock_snapshots" in data and data["snapshot_count"] != len(snapshots):
            self.fail(
                f"{root}.snapshot_count",
                f"expected {len(snapshots)} matching snapshots, got {data['snapshot_count']!r}",
            )
        if "lock_snapshots" in data and len(snapshots) < 2:
            self.fail(f"{root}.lock_snapshots", "expected at least 2 lock snapshots to observe renewal")

        snapshot_times: list[float] = []
        renewed_times: list[datetime] = []
        previous_t: float | None = None
        previous_renewed: datetime | None = None
        previous_expires: datetime | None = None
        for index, snapshot in enumerate(snapshots):
            path = f"{root}.lock_snapshots[{index}]"
            if not isinstance(snapshot, dict):
                self.fail(path, "expected object")
                continue
            t_raw = self.value(snapshot, "t", path)
            if t_raw is not _MISSING:
                if not _is_number(t_raw) or t_raw < 0:
                    self.fail(f"{path}.t", f"expected nonnegative seconds, got {t_raw!r}")
                else:
                    t_value = float(t_raw)
                    if previous_t is not None and t_value <= previous_t:
                        self.fail(
                            f"{path}.t",
                            f"expected increasing snapshot time, got {t_value!r} after {previous_t!r}",
                        )
                    previous_t = t_value
                    snapshot_times.append(t_value)

            renewed_raw = self.expect_nonempty_string(snapshot, "TimeRenewed", path)
            expires_raw = self.expect_nonempty_string(snapshot, "TimeExpires", path)
            renewed = _parse_lock_timestamp(renewed_raw)
            expires = _parse_lock_timestamp(expires_raw)
            if renewed_raw is not None and renewed is None:
                self.fail(f"{path}.TimeRenewed", f"expected ISO-8601 timestamp, got {snapshot.get('TimeRenewed')!r}")
            if expires_raw is not None and expires is None:
                self.fail(f"{path}.TimeExpires", f"expected ISO-8601 timestamp, got {snapshot.get('TimeExpires')!r}")
            if renewed is not None and expires is not None:
                delta = (expires - renewed).total_seconds()
                if not 60 <= delta <= 180:
                    self.fail(
                        f"{path}.TimeExpires",
                        f"expected lock expiry about 2 minutes ahead, got {delta:.3f}s",
                    )
                if previous_renewed is not None and renewed < previous_renewed:
                    self.fail(f"{path}.TimeRenewed", "lock renewal timestamp moved backwards")
                if previous_expires is not None and expires < previous_expires:
                    self.fail(f"{path}.TimeExpires", "lock expiry timestamp moved backwards")
                previous_renewed = renewed
                previous_expires = expires
                renewed_times.append(renewed)

        if snapshot_times and snapshot_times[0] > 10:
            self.fail(
                f"{root}.lock_snapshots[0].t",
                f"expected first lock snapshot within 10s, got {snapshot_times[0]!r}",
            )
        if len(renewed_times) >= 2:
            spread = (max(renewed_times) - min(renewed_times)).total_seconds()
            if spread <= 0:
                self.fail(f"{root}.lock_snapshots", "expected lock renewal to advance TimeRenewed across snapshots")
            elif spread < 50:
                self.fail(
                    f"{root}.lock_snapshots",
                    f"expected observed TimeRenewed progression of at least 50s, got {spread:.3f}s",
                )

        elapsed_raw = self.value(data, "first_elapsed_s", root)
        elapsed: float | None = None
        if elapsed_raw is not _MISSING:
            if not _is_number(elapsed_raw) or elapsed_raw <= 0:
                self.fail(f"{root}.first_elapsed_s", f"expected positive duration, got {elapsed_raw!r}")
            else:
                elapsed = float(elapsed_raw)
                if trigger_at is not None and elapsed < trigger_at:
                    self.fail(
                        f"{root}.first_elapsed_s",
                        f"expected run duration at least {trigger_at}s, got {elapsed}s",
                    )

        concurrent_path = f"{root}.concurrent_invocation"
        concurrent = self.mapping(data, "concurrent_invocation", root)
        if not concurrent:
            self.fail(concurrent_path, "expected non-empty concurrent invocation result during active lock")
        self.exit_code(concurrent, concurrent_path, expect_zero=False)

        started_raw = self.value(concurrent, "started_at_s", concurrent_path)
        started_at: float | None = None
        if started_raw is not _MISSING:
            if not _is_number(started_raw) or started_raw < 0:
                self.fail(f"{concurrent_path}.started_at_s", f"expected nonnegative seconds, got {started_raw!r}")
            else:
                started_at = float(started_raw)
                if trigger_at is not None and started_at < trigger_at:
                    self.fail(
                        f"{concurrent_path}.started_at_s",
                        f"expected concurrent invocation at/after {trigger_at}s, got {started_at}s",
                    )
                if elapsed is not None and started_at >= elapsed:
                    self.fail(
                        f"{concurrent_path}.started_at_s",
                        "expected concurrent invocation to start before the first run exited",
                    )
                if snapshot_times:
                    if not any(t <= started_at for t in snapshot_times):
                        self.fail(
                            concurrent_path,
                            "expected a lock snapshot while active before the concurrent invocation",
                        )
                    if not any(t >= started_at for t in snapshot_times):
                        self.fail(
                            concurrent_path,
                            "expected a lock snapshot at or after the concurrent invocation",
                        )

        lock_before_path = f"{concurrent_path}.lock_before"
        lock_before = self.mapping(concurrent, "lock_before", concurrent_path)
        if not lock_before:
            self.fail(lock_before_path, "expected non-empty active lock metadata before concurrent invocation")
        lock_renewed_raw = self.expect_nonempty_string(lock_before, "TimeRenewed", lock_before_path)
        lock_expires_raw = self.expect_nonempty_string(lock_before, "TimeExpires", lock_before_path)
        lock_renewed = _parse_lock_timestamp(lock_renewed_raw)
        lock_expires = _parse_lock_timestamp(lock_expires_raw)
        if lock_renewed_raw is not None and lock_renewed is None:
            self.fail(
                f"{lock_before_path}.TimeRenewed",
                f"expected ISO-8601 timestamp, got {lock_before.get('TimeRenewed')!r}",
            )
        if lock_expires_raw is not None and lock_expires is None:
            self.fail(
                f"{lock_before_path}.TimeExpires",
                f"expected ISO-8601 timestamp, got {lock_before.get('TimeExpires')!r}",
            )
        if lock_renewed is not None and lock_expires is not None:
            delta = (lock_expires - lock_renewed).total_seconds()
            if not 60 <= delta <= 180:
                self.fail(
                    f"{lock_before_path}.TimeExpires",
                    f"expected active lock expiry about 2 minutes ahead, got {delta:.3f}s",
                )

        stderr_tail = self.value(concurrent, "stderr_tail", concurrent_path)
        if stderr_tail is not _MISSING:
            text = stderr_tail.lower() if isinstance(stderr_tail, str) else ""
            if "prior lock file found" not in text and "valid lock file found" not in text:
                self.fail(
                    f"{concurrent_path}.stderr_tail",
                    "expected lock rejection diagnostics from concurrent invocation",
                )

        self.comparison(
            data.get("verification"),
            f"{root}.verification",
            expect_identical=True,
            left_files=105,
            right_files=105,
        )
        self.expect(data, "lock_after_first_exit", None, root)

    def validate(self, payload: object) -> list[str]:
        root = self.scenario
        if not isinstance(payload, dict):
            return [f"{root}: result must be an object, got {type(payload).__name__}"]
        if "harness_error" in payload:
            return [f"{root}.harness_error: {payload.get('harness_error')!r}"]
        scenario = payload.get("scenario")
        if not isinstance(scenario, str) or not scenario:
            self.fail(f"{root}.scenario", "missing scenario description")

        validators = {
            "unchanged_1k": lambda data: self.validate_unchanged(data, 1000),
            "unchanged_10k": lambda data: self.validate_unchanged(data, 10000),
            "incremental_1pct": self.validate_incremental,
            "checksums": self.validate_checksums,
            "timestamp_precision": self.validate_timestamp_precision,
            "interrupted": self.validate_interrupted,
            "stall_cancel": self.validate_stall_cancel,
            "cancel_restart": self.validate_cancel_restart,
            "interrupted_incremental": self.validate_interrupted_incremental,
            "unicode_nested": self.validate_unicode_nested,
            "large_files": self.validate_large_files,
            "cancel_recovery": self.validate_cancel_recovery,
            "mixed_large_payload": self.validate_mixed_large_payload,
            "equal_size_large_edits": self.validate_equal_size_large_edits,
            "missing_metadata": self.validate_missing_metadata,
            "concurrent_triggers": self.validate_concurrent_triggers,
            "bisync_long_lock_renewal": self.validate_bisync_long_lock_renewal,
        }
        validator = validators.get(root)
        if validator is None:
            self.fail(root, "no validation rules for scenario")
        else:
            validator(payload)
        return self.failures


def validate_scenario_result(name: str, payload: object) -> list[str]:
    """Return contract violations for a scenario result; empty means valid."""
    return _ScenarioValidator(name).validate(payload)


def all_scenarios() -> list[tuple[str, str]]:
    return [
        ("unchanged_1k", "scenario_unchanged_1k"),
        ("unchanged_10k", "scenario_unchanged_10k"),
        ("incremental_1pct", "scenario_incremental_1pct"),
        ("checksums", "scenario_checksums"),
        ("timestamp_precision", "scenario_timestamp_precision"),
        ("interrupted", "scenario_interrupted"),
        ("stall_cancel", "scenario_stall_cancel"),
        ("cancel_restart", "scenario_cancel_restart"),
        ("interrupted_incremental", "scenario_interrupted_incremental"),
        ("unicode_nested", "scenario_unicode_nested"),
        ("large_files", "scenario_large_files"),
        ("cancel_recovery", "scenario_cancel_recovery"),
        ("mixed_large_payload", "scenario_mixed_large_payload"),
        ("equal_size_large_edits", "scenario_equal_size_large_edits"),
        ("missing_metadata", "scenario_missing_metadata"),
        ("concurrent_triggers", "scenario_concurrent_triggers"),
    ]


def opt_in_scenarios() -> list[tuple[str, str]]:
    return [
        ("bisync_long_lock_renewal", "scenario_bisync_long_lock_renewal"),
    ]


def _rclone_version(rclone: str) -> list[str]:
    try:
        completed = subprocess.run([rclone, "version"], capture_output=True, text=True, check=False)
    except OSError as exc:
        return [f"unavailable: {type(exc).__name__}: {exc}"]
    lines = completed.stdout.splitlines()[:3]
    if not lines and completed.returncode != 0:
        lines = [f"unavailable: exit code {completed.returncode}"]
    return lines


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--rclone", default=os.environ.get("RCLONE_BIN", DEFAULT_RCLONE))
    parser.add_argument("--workdir", default=DEFAULT_WORKDIR)
    parser.add_argument(
        "--scenarios",
        default="all",
        help="comma-separated scenario names or 'all' (opt-in: bisync_long_lock_renewal)",
    )
    parser.add_argument("--output", default=None, help="JSON output path (default: <workdir>/results.json)")
    args = parser.parse_args(argv)

    workdir = Path(args.workdir)
    workdir.mkdir(parents=True, exist_ok=True)
    output = Path(args.output) if args.output else workdir / "results.json"
    runner = ScenarioRunner(args.rclone, workdir)
    default_scenarios = all_scenarios()
    mapping = dict(default_scenarios + opt_in_scenarios())
    selected = (
        [name for name, _method in default_scenarios]
        if args.scenarios == "all"
        else [s.strip() for s in args.scenarios.split(",") if s.strip()]
    )
    if not selected:
        print("no scenarios selected", file=sys.stderr)
        return 2
    results = {}
    for name in selected:
        if name not in mapping:
            print(f"unknown scenario: {name}", file=sys.stderr)
            return 2
        print(f"== {name} ==", flush=True)
        started = time.monotonic()
        try:
            payload = getattr(runner, mapping[name])()
            results[name] = payload
        except Exception as exc:  # noqa: BLE001 - record harness failures and continue
            results[name] = {"scenario": name, "harness_error": f"{type(exc).__name__}: {exc}"}
            print(f"ERROR {name}: {exc}", file=sys.stderr)
        print(f"   finished in {time.monotonic() - started:.1f}s", flush=True)
        output.write_text(json.dumps(results, indent=2, ensure_ascii=False), encoding="utf-8")

    validation_failures: dict[str, list[str]] = {}
    for name in selected:
        failures = validate_scenario_result(name, results[name])
        if failures:
            validation_failures[name] = failures
            print(f"VALIDATION FAILED {name}:", file=sys.stderr)
            for failure in failures:
                print(f"  - {failure}", file=sys.stderr)

    metadata = {
        "rclone": args.rclone,
        "rclone_version": _rclone_version(args.rclone),
        "python": sys.version.split()[0],
        "platform": sys.platform,
        "production_command_flags": [
            "--cache-chunk-path",
            "--cache-db-path",
            "--config",
            "sync|copy|bisync",
            "--transfers 1",
            "--stats=1s",
            "--stats-log-level NOTICE",
            "--use-json-log",
            "optional --checksum when task.md5sum=true",
            "optional --delete-excluded",
            "optional --filter",
        ],
        "production_environment": [
            "TMPDIR=<cache>",
            "RCLONE_LOCAL_NO_SET_MODTIME=true only when Android SDK_INT < 24 (modeled by legacy scenarios)",
        ],
    }
    output.write_text(
        json.dumps(
            {"metadata": metadata, "results": results, "validation_failures": validation_failures},
            indent=2,
            ensure_ascii=False,
        ),
        encoding="utf-8",
    )
    print(f"wrote {output}", flush=True)
    if validation_failures:
        print(
            f"validation failed for {len(validation_failures)} of {len(selected)} scenario(s)",
            file=sys.stderr,
        )
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
