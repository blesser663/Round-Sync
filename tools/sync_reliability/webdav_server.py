#!/usr/bin/env python3
"""Disposable stdlib-only WebDAV server for Round Sync sync-reliability experiments.

Not a production server: it stores files directly under --root, binds to
127.0.0.1, and supports deterministic fault injection/request logging through
a JSON control file (reloaded when its mtime changes).

Control file schema (all keys optional):
{
  "propfind": {
    "include_lastmodified": true,
    "timestamp_offset_seconds": 0,
    "checksum_mode": "correct" | "omit" | "wrong" | "none"
  },
  "put": {
    "honor_x_oc_mtime": true,
    "put_modtime": "x-oc-or-now" | "now"
  },
  "rules": [
    {"method": "GET", "path_contains": "foo", "action": "drop_get_after_bytes",
     "bytes": 1024, "limit": 1},
    {"method": "PUT", "action": "drop_put_after_bytes", "bytes": 1024, "limit": 1},
    {"method": "GET", "action": "stall_before_response", "seconds": 600, "limit": 1},
    {"method": "PUT", "action": "stall_before_body", "seconds": 600, "limit": 1},
    {"method": "PROPFIND", "action": "status", "status": 503, "limit": 1},
    {"method": "*", "action": "delay", "seconds": 0.01, "limit": -1}
  ]
}
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import shutil
import socket
import sys
import threading
import time
import urllib.parse
import xml.sax.saxutils
from email.utils import formatdate
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

TEMP_PREFIX = ".rs-harness-tmp-"


def temp_path_for(fs_path: str) -> str:
    """Hidden temporary path beside the destination, ignored by PROPFIND."""
    parent = os.path.dirname(fs_path)
    name = f"{TEMP_PREFIX}{os.getpid()}-{threading.get_ident()}-{os.path.basename(fs_path)}"
    return os.path.join(parent, name)


class State:
    def __init__(self, root: str, log_path: str, control_path: str | None):
        self.root = os.path.abspath(root)
        self.log_path = log_path
        self.control_path = control_path
        self.lock = threading.Lock()
        self.control = {}
        self.control_mtime = None
        self.rule_counts: dict[int, int] = {}
        self.rules_key = None
        self.checksum_cache: dict[tuple[str, int, int], tuple[str, str]] = {}
        os.makedirs(self.root, exist_ok=True)

    def load_control(self) -> dict:
        if not self.control_path:
            return {}
        try:
            st = os.stat(self.control_path)
        except OSError:
            return {}
        with self.lock:
            if self.control_mtime != st.st_mtime_ns:
                try:
                    with open(self.control_path, "r", encoding="utf-8") as fh:
                        control = json.load(fh)
                except (OSError, ValueError):
                    control = {}
                self.control = control
                self.control_mtime = st.st_mtime_ns
                # Re-arm fault budgets whenever the control file changes,
                # including when the same rule is re-installed for a new sub-run.
                self.rule_counts = {}
            return self.control

    def match_rule(self, method: str, rel_path: str, control: dict) -> dict | None:
        rules = control.get("rules", [])
        with self.lock:
            for index, rule in enumerate(rules):
                rule_method = str(rule.get("method", "*")).upper()
                if rule_method not in ("*", method.upper()):
                    continue
                needle = rule.get("path_contains")
                if needle and needle not in rel_path:
                    continue
                limit = int(rule.get("limit", 1))
                used = self.rule_counts.get(index, 0)
                if limit >= 0 and used >= limit:
                    continue
                self.rule_counts[index] = used + 1
                return rule
        return None

    def log(self, record: dict) -> None:
        if not self.log_path:
            return
        line = json.dumps(record, sort_keys=True, ensure_ascii=False)
        with self.lock:
            with open(self.log_path, "a", encoding="utf-8") as fh:
                fh.write(line + "\n")


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    server_version = "RoundSyncHarnessWebDAV/1.0"
    disable_nagle_algorithm = True

    @property
    def state(self) -> State:
        return self.server.state  # type: ignore[attr-defined]

    def log_message(self, fmt, *args):  # noqa: A003 - silence default stderr logging
        return

    def _rel_path(self) -> str:
        raw = urllib.parse.urlsplit(self.path).path
        raw = urllib.parse.unquote(raw)
        raw = raw.replace("\\", "/")
        parts = []
        for part in raw.split("/"):
            if part in ("", "."):
                continue
            if part == "..":
                raise ValueError("path traversal")
            parts.append(part)
        return "/".join(parts)

    def _fs_path(self, rel: str) -> str:
        path = os.path.abspath(os.path.join(self.state.root, *rel.split("/"))) if rel else self.state.root
        if path != self.state.root and not path.startswith(self.state.root + os.sep):
            raise ValueError("path traversal")
        return path

    def _href(self, rel: str, is_dir: bool) -> str:
        quoted = urllib.parse.quote(rel, safe="/")
        if is_dir:
            return "/" + quoted + ("/" if quoted else "")
        return "/" + quoted

    def _send_body(self, status: int, body: bytes = b"", headers: dict[str, str] | None = None) -> None:
        self.send_response(status)
        for key, value in (headers or {}).items():
            self.send_header(key, value)
        if "Content-Length" not in (headers or {}) and status not in (204, 304):
            self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        if body and self.command != "HEAD":
            self.wfile.write(body)

    def _send_xml(self, status: int, body: str) -> None:
        data = body.encode("utf-8")
        self._send_body(
            status,
            data,
            {"Content-Type": "application/xml; charset=utf-8"},
        )

    def _error(self, status: int, message: str) -> None:
        body = (
            '<?xml version="1.0" encoding="utf-8"?>'
            '<d:error xmlns:d="DAV:"><d:message>'
            + xml.sax.saxutils.escape(message)
            + "</d:message></d:error>"
        )
        self._send_xml(status, body)

    def _handle_rule_actions(self, rel: str, control: dict, phase: str) -> dict | None:
        rule = self.state.match_rule(self.command, rel, control)
        if not rule:
            return None
        action = rule.get("action")
        if phase == "before":
            if action in ("stall_before_response", "stall_before_body"):
                # Record the injected stall immediately; the request log itself is
                # only written after the handler finishes or is cancelled.
                self.state.log(
                    {
                        "ts": time.time(),
                        "event": "fault_applied",
                        "method": self.command,
                        "path": rel,
                        "action": action,
                        "seconds": float(rule.get("seconds", 600)),
                    }
                )
            if action == "stall_before_response":
                time.sleep(float(rule.get("seconds", 600)))
            elif action == "delay":
                time.sleep(float(rule.get("seconds", 0)))
            elif action == "status":
                self._drain_request_body()
                self._send_body(int(rule.get("status", 500)), b"fault")
                return rule
            elif action == "drop_put_after_bytes" and self.command == "PUT":
                self._drop_put(int(rule.get("bytes", 0)))
                return rule
            elif action == "stall_before_body" and self.command in ("PUT", "GET"):
                time.sleep(float(rule.get("seconds", 600)))
        return rule

    def _drain_request_body(self) -> None:
        length = int(self.headers.get("Content-Length", "0") or "0")
        remaining = length
        while remaining > 0:
            chunk = self.rfile.read(min(65536, remaining))
            if not chunk:
                break
            remaining -= len(chunk)

    def _drop_put(self, after_bytes: int) -> None:
        length = int(self.headers.get("Content-Length", "0") or "0")
        remaining = min(max(after_bytes, 0), length)
        try:
            while remaining > 0:
                chunk = self.rfile.read(min(65536, remaining))
                if not chunk:
                    break
                remaining -= len(chunk)
        except OSError:
            pass
        self.close_connection = True
        try:
            self.connection.shutdown(socket.SHUT_RDWR)
        except OSError:
            pass

    def do_OPTIONS(self):  # noqa: N802
        self._send_body(
            200,
            b"",
            {
                "DAV": "1, 2",
                "Allow": "OPTIONS, GET, HEAD, PUT, DELETE, MKCOL, PROPFIND, PROPPATCH, MOVE, COPY",
            },
        )
        self._logged(200, 0, 0)

    def do_PROPFIND(self):  # noqa: N802
        start = time.monotonic()
        try:
            rel = self._rel_path()
        except ValueError:
            self._error(400, "bad path")
            self._logged(400, 0, 0, start)
            return
        control = self.state.load_control()
        fault = self._handle_rule_actions(rel, control, "before")
        if fault is not None and fault.get("action") == "status":
            self._logged(int(fault.get("status", 500)), 0, 0, start)
            return
        self._drain_request_body()
        fs_path = self._fs_path(rel)
        if not os.path.exists(fs_path):
            self._error(404, "not found")
            self._logged(404, 0, 0, start)
            return
        depth = self.headers.get("Depth", "1")
        entries = []
        if os.path.isdir(fs_path):
            entries.append((rel, True, fs_path))
            if depth != "0":
                try:
                    names = sorted(os.listdir(fs_path))
                except OSError:
                    names = []
                for name in names:
                    if name.startswith(TEMP_PREFIX):
                        continue
                    child_rel = f"{rel}/{name}" if rel else name
                    child_path = os.path.join(fs_path, name)
                    if os.path.exists(child_path):
                        entries.append((child_rel, os.path.isdir(child_path), child_path))
        else:
            entries.append((rel, False, fs_path))
        propfind = control.get("propfind", {})
        body = self._multistatus(entries, propfind)
        self._send_xml(207, body)
        self._logged(207, len(body.encode("utf-8")), 0, start)

    def _checksums(self, path: str, mode: str) -> tuple[str, str]:
        if mode in ("omit", "none"):
            return "", ""
        if os.path.isdir(path):
            return "", ""
        try:
            st = os.stat(path)
        except OSError:
            return "", ""
        # Include inode and ctime so an atomic PUT that replaces content while
        # preserving size and mtime (for example a timestamp-preserving edit)
        # cannot reuse a checksum cached for the previous file contents.
        key = (path, st.st_ino, st.st_ctime_ns, st.st_mtime_ns, st.st_size)
        with self.state.lock:
            cached = self.state.checksum_cache.get(key)
        if cached is not None:
            sha1_hex, md5_hex = cached
        else:
            sha1 = hashlib.sha1()
            md5 = hashlib.md5()
            with open(path, "rb") as fh:
                while True:
                    chunk = fh.read(1024 * 1024)
                    if not chunk:
                        break
                    sha1.update(chunk)
                    md5.update(chunk)
            sha1_hex = sha1.hexdigest()
            md5_hex = md5.hexdigest()
            with self.state.lock:
                self.state.checksum_cache[key] = (sha1_hex, md5_hex)
        if mode == "wrong":
            sha1_hex = "0" + sha1_hex[1:]
            md5_hex = "0" + md5_hex[1:]
        elif mode == "sha1":
            return sha1_hex, ""
        elif mode == "md5":
            return "", md5_hex
        return sha1_hex, md5_hex

    def _multistatus(self, entries, propfind: dict) -> str:
        include_lastmodified = propfind.get("include_lastmodified", True)
        offset = float(propfind.get("timestamp_offset_seconds", 0))
        checksum_mode = propfind.get("checksum_mode", "correct")
        out = ['<?xml version="1.0" encoding="utf-8"?>', '<d:multistatus xmlns:d="DAV:" xmlns:oc="http://owncloud.org/ns">']
        for rel, is_dir, path in entries:
            try:
                st = os.stat(path)
            except OSError:
                continue
            href = xml.sax.saxutils.escape(self._href(rel, is_dir))
            name = os.path.basename(path) if rel else ""
            props = []
            props.append(f"<d:displayname>{xml.sax.saxutils.escape(name)}</d:displayname>")
            if include_lastmodified:
                mod = time.strftime("%a, %d %b %Y %H:%M:%S GMT", time.gmtime(st.st_mtime + offset))
                props.append(f"<d:getlastmodified>{mod}</d:getlastmodified>")
            if is_dir:
                props.append("<d:resourcetype><d:collection/></d:resourcetype>")
            else:
                props.append("<d:resourcetype/>")
                props.append(f"<d:getcontentlength>{st.st_size}</d:getcontentlength>")
                props.append("<d:getcontenttype>application/octet-stream</d:getcontenttype>")
                sha1_hex, md5_hex = self._checksums(path, checksum_mode)
                pieces = []
                if sha1_hex:
                    pieces.append(f"SHA1:{sha1_hex}")
                if md5_hex:
                    pieces.append(f"MD5:{md5_hex}")
                if pieces:
                    props.append(
                        "<oc:checksums><oc:checksum>"
                        + xml.sax.saxutils.escape(" ".join(pieces))
                        + "</oc:checksum></oc:checksums>"
                    )
            out.append(
                "<d:response><d:href>"
                + href
                + "</d:href><d:propstat><d:prop>"
                + "".join(props)
                + "</d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>"
            )
        out.append("</d:multistatus>")
        return "".join(out)

    def do_PROPPATCH(self):  # noqa: N802
        start = time.monotonic()
        try:
            rel = self._rel_path()
        except ValueError:
            self._error(400, "bad path")
            self._logged(400, 0, 0, start)
            return
        length = int(self.headers.get("Content-Length", "0") or "0")
        body = self.rfile.read(length) if length > 0 else b""
        fs_path = self._fs_path(rel)
        if not os.path.exists(fs_path):
            self._error(404, "not found")
            self._logged(404, 0, len(body), start)
            return
        text = body.decode("utf-8", errors="replace")
        match = re.search(r"<(?:\w+:)?lastmodified[^>]*>\s*(\d+)\s*<", text)
        if match:
            ts = int(match.group(1))
            try:
                os.utime(fs_path, (ts, ts))
            except OSError:
                pass
        xml_body = (
            '<?xml version="1.0" encoding="utf-8"?>'
            '<d:multistatus xmlns:d="DAV:"><d:response>'
            f"<d:href>{xml.sax.saxutils.escape(self._href(rel, os.path.isdir(fs_path)))}</d:href>"
            "<d:propstat><d:prop/><d:status>HTTP/1.1 200 OK</d:status></d:propstat>"
            "</d:response></d:multistatus>"
        )
        self._send_xml(207, xml_body)
        self._logged(207, 0, len(body), start)

    def do_MKCOL(self):  # noqa: N802
        start = time.monotonic()
        try:
            rel = self._rel_path()
        except ValueError:
            self._error(400, "bad path")
            self._logged(400, 0, 0, start)
            return
        control = self.state.load_control()
        fault = self._handle_rule_actions(rel, control, "before")
        if fault is not None and fault.get("action") == "status":
            self._logged(int(fault.get("status", 500)), 0, 0, start)
            return
        self._drain_request_body()
        fs_path = self._fs_path(rel)
        if os.path.isdir(fs_path):
            self._send_body(405, b"")
            status = 405
        else:
            try:
                os.makedirs(fs_path, exist_ok=True)
                self._send_body(201, b"")
                status = 201
            except OSError:
                self._error(500, "mkdir failed")
                status = 500
        self._logged(status, 0, 0, start)

    def do_PUT(self):  # noqa: N802
        start = time.monotonic()
        try:
            rel = self._rel_path()
        except ValueError:
            self._error(400, "bad path")
            self._logged(400, 0, 0, start)
            return
        control = self.state.load_control()
        fault = self._handle_rule_actions(rel, control, "before")
        if fault is not None:
            action = fault.get("action")
            if action == "status":
                self._logged(int(fault.get("status", 500)), 0, 0, start)
                return
            if action == "drop_put_after_bytes":
                self._logged(-1, 0, int(fault.get("bytes", 0)), start, fault="drop_put")
                return
        length = int(self.headers.get("Content-Length", "0") or "0")
        fs_path = self._fs_path(rel)
        parent = os.path.dirname(fs_path)
        os.makedirs(parent, exist_ok=True)
        tmp_path = temp_path_for(fs_path)
        written = 0
        try:
            with open(tmp_path, "wb") as fh:
                remaining = length
                while remaining > 0:
                    chunk = self.rfile.read(min(65536, remaining))
                    if not chunk:
                        break
                    fh.write(chunk)
                    written += len(chunk)
                    remaining -= len(chunk)
            if written != length:
                self.close_connection = True
                self._logged(-1, 0, written, start, fault="short_body")
                return
            put_control = control.get("put", {})
            mode = put_control.get("put_modtime", "x-oc-or-now")
            mtime = time.time()
            if mode != "now" and put_control.get("honor_x_oc_mtime", True):
                header = self.headers.get("X-OC-Mtime")
                if header:
                    try:
                        mtime = float(header)
                    except ValueError:
                        pass
            os.replace(tmp_path, fs_path)
            os.utime(fs_path, (mtime, mtime))
            self._send_body(201, b"")
            self._logged(201, 0, written, start)
        except OSError as exc:
            try:
                self._error(500, f"put failed: {exc}")
            except OSError:
                pass
            self._logged(500, 0, written, start)
        finally:
            try:
                if os.path.exists(tmp_path):
                    os.remove(tmp_path)
            except OSError:
                pass

    def do_GET(self):  # noqa: N802
        self._serve_file(head_only=False)

    def do_HEAD(self):  # noqa: N802
        self._serve_file(head_only=True)

    def _serve_file(self, head_only: bool) -> None:
        start = time.monotonic()
        try:
            rel = self._rel_path()
        except ValueError:
            self._error(400, "bad path")
            self._logged(400, 0, 0, start)
            return
        control = self.state.load_control()
        fault = self._handle_rule_actions(rel, control, "before")
        if fault is not None and fault.get("action") == "status":
            self._logged(int(fault.get("status", 500)), 0, 0, start)
            return
        fs_path = self._fs_path(rel)
        if not os.path.isfile(fs_path):
            self._error(404, "not found")
            self._logged(404, 0, 0, start)
            return
        size = os.path.getsize(fs_path)
        offset = float(control.get("propfind", {}).get("timestamp_offset_seconds", 0))
        mtime = int(os.stat(fs_path).st_mtime + offset)
        start_byte = 0
        end_byte = size - 1
        status = 200
        range_header = self.headers.get("Range", "")
        range_match = re.match(r"bytes=(\d*)-(\d*)$", range_header.strip())
        if range_match and not head_only:
            start_text, end_text = range_match.groups()
            if start_text:
                start_byte = int(start_text)
                if end_text:
                    end_byte = min(int(end_text), size - 1)
            elif end_text:
                # Suffix range: last N bytes.
                start_byte = max(0, size - int(end_text))
            if start_byte >= size or start_byte > end_byte:
                self._send_body(
                    416,
                    b"",
                    {"Content-Range": f"bytes */{size}"},
                )
                self._logged(416, 0, 0, start)
                return
            status = 206
        self.send_response(status)
        self.send_header("Content-Type", "application/octet-stream")
        self.send_header("Content-Length", str(end_byte - start_byte + 1))
        self.send_header("Accept-Ranges", "bytes")
        if status == 206:
            self.send_header("Content-Range", f"bytes {start_byte}-{end_byte}/{size}")
        self.send_header("Last-Modified", formatdate(mtime, usegmt=True))
        self.end_headers()
        sent = 0
        if head_only:
            self._logged(status, 0, 0, start)
            return
        drop_after = None
        if fault is not None and fault.get("action") == "drop_get_after_bytes":
            drop_after = int(fault.get("bytes", 0))
        try:
            with open(fs_path, "rb") as fh:
                fh.seek(start_byte)
                remaining = end_byte - start_byte + 1
                while remaining > 0:
                    chunk = fh.read(min(1024 * 1024, remaining))
                    if not chunk:
                        break
                    if drop_after is not None and sent + len(chunk) >= drop_after:
                        keep = max(0, drop_after - sent)
                        if keep:
                            self.wfile.write(chunk[:keep])
                            sent += keep
                        self.close_connection = True
                        try:
                            self.connection.shutdown(socket.SHUT_RDWR)
                        except OSError:
                            pass
                        self._logged(-1, sent, 0, start, fault="drop_get")
                        return
                    self.wfile.write(chunk)
                    sent += len(chunk)
                    remaining -= len(chunk)
            self._logged(status, sent, 0, start)
        except (BrokenPipeError, ConnectionResetError, OSError):
            self.close_connection = True
            self._logged(-1, sent, 0, start, fault="client_closed")

    def do_DELETE(self):  # noqa: N802
        start = time.monotonic()
        try:
            rel = self._rel_path()
        except ValueError:
            self._error(400, "bad path")
            self._logged(400, 0, 0, start)
            return
        control = self.state.load_control()
        fault = self._handle_rule_actions(rel, control, "before")
        if fault is not None and fault.get("action") == "status":
            self._logged(int(fault.get("status", 500)), 0, 0, start)
            return
        fs_path = self._fs_path(rel)
        if not os.path.exists(fs_path):
            self._error(404, "not found")
            self._logged(404, 0, 0, start)
            return
        try:
            if os.path.isdir(fs_path):
                shutil.rmtree(fs_path)
            else:
                os.remove(fs_path)
            self._send_body(204, b"")
            self._logged(204, 0, 0, start)
        except OSError as exc:
            self._error(500, str(exc))
            self._logged(500, 0, 0, start)

    def _copy_or_move(self, move: bool) -> None:
        start = time.monotonic()
        try:
            rel = self._rel_path()
        except ValueError:
            self._error(400, "bad path")
            self._logged(400, 0, 0, start)
            return
        control = self.state.load_control()
        fault = self._handle_rule_actions(rel, control, "before")
        if fault is not None and fault.get("action") == "status":
            self._logged(int(fault.get("status", 500)), 0, 0, start)
            return
        dest_header = self.headers.get("Destination", "")
        dest_path = urllib.parse.unquote(urllib.parse.urlsplit(dest_header).path)
        parts = []
        try:
            for part in dest_path.replace("\\", "/").split("/"):
                if part in ("", "."):
                    continue
                if part == "..":
                    raise ValueError("path traversal")
                parts.append(part)
        except ValueError:
            self._error(400, "bad destination")
            self._logged(400, 0, 0, start)
            return
        dest_rel = "/".join(parts)
        src_path = self._fs_path(rel)
        dst_path = self._fs_path(dest_rel)
        if not os.path.exists(src_path):
            self._error(404, "not found")
            self._logged(404, 0, 0, start)
            return
        os.makedirs(os.path.dirname(dst_path), exist_ok=True)
        try:
            if os.path.isdir(dst_path):
                shutil.rmtree(dst_path)
            elif os.path.exists(dst_path):
                os.remove(dst_path)
            if move:
                shutil.move(src_path, dst_path)
            elif os.path.isdir(src_path):
                shutil.copytree(src_path, dst_path, ignore=shutil.ignore_patterns(f"{TEMP_PREFIX}*"))
            else:
                shutil.copy2(src_path, dst_path)
            self._send_body(201, b"")
            self._logged(201, 0, 0, start)
        except OSError as exc:
            self._error(500, str(exc))
            self._logged(500, 0, 0, start)

    def do_MOVE(self):  # noqa: N802
        self._copy_or_move(move=True)

    def do_COPY(self):  # noqa: N802
        self._copy_or_move(move=False)

    def _logged(self, status: int, bytes_out: int, bytes_in: int, start=None, **extra) -> None:
        if start is None:
            start = time.monotonic()
        try:
            rel = self._rel_path()
        except ValueError:
            rel = "<invalid>"
        record = {
            "ts": time.time(),
            "method": self.command,
            "path": rel,
            "status": status,
            "bytes_out": extra.pop("bytes_out", bytes_out),
            "bytes_in": extra.pop("bytes_in", bytes_in),
            "duration_ms": round((time.monotonic() - start) * 1000, 3),
        }
        record.update(extra)
        self.state.log(record)


class Server(ThreadingHTTPServer):
    daemon_threads = True
    allow_reuse_address = True
    request_queue_size = 128


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--root", required=True)
    parser.add_argument("--port", type=int, required=True)
    parser.add_argument("--log", required=True)
    parser.add_argument("--control", default=None)
    args = parser.parse_args()
    server = Server(("127.0.0.1", args.port), Handler)
    server.state = State(args.root, args.log, args.control)  # type: ignore[attr-defined]
    print(f"READY {server.server_address[1]}", flush=True)
    try:
        server.serve_forever(poll_interval=0.1)
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()
    return 0


if __name__ == "__main__":
    sys.exit(main())
