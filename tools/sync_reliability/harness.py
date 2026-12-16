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
                    "download_first_get_requests": first.server_requests.get("get_requests"),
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
                    "partial_files_left": sorted(p.name for p in dl_fail.iterdir()) if dl_fail.exists() else [],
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
        ("concurrent_triggers", "scenario_concurrent_triggers"),
    ]


def opt_in_scenarios() -> list[tuple[str, str]]:
    return [
        ("bisync_long_lock_renewal", "scenario_bisync_long_lock_renewal"),
    ]


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--rclone", default=os.environ.get("RCLONE_BIN", DEFAULT_RCLONE))
    parser.add_argument("--workdir", default=DEFAULT_WORKDIR)
    parser.add_argument(
        "--scenarios",
        default="all",
        help="comma-separated scenario names or 'all' (opt-in: bisync_long_lock_renewal)",
    )
    parser.add_argument("--output", default=None, help="JSON output path (default: <workdir>/results.json)")
    args = parser.parse_args()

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
    metadata = {
        "rclone": args.rclone,
        "rclone_version": subprocess.run(
            [args.rclone, "version"], capture_output=True, text=True, check=False
        ).stdout.splitlines()[:3],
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
    output.write_text(json.dumps({"metadata": metadata, "results": results}, indent=2, ensure_ascii=False), encoding="utf-8")
    print(f"wrote {output}", flush=True)
    return 0


if __name__ == "__main__":
    sys.exit(main())
