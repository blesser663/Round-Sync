#!/usr/bin/env python3
"""Host-only checks for the disposable WebDAV harness helpers."""
from __future__ import annotations

import http.client
import os
import sys
import tempfile
import time
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import harness  # noqa: E402
import webdav_server  # noqa: E402


class BisyncSessionNameTest(unittest.TestCase):
    def test_session_names_distinguish_variant_paths(self) -> None:
        base = Path("/var/tmp/rs-harness/interrupted_incremental")
        recover = harness.bisync_session_name("nc:recover", str(base / "recover" / "local"))
        no_recover = harness.bisync_session_name("nc:no_recover", str(base / "no_recover" / "local"))
        self.assertEqual(
            "nc_recover.." + str(base / "recover" / "local").lstrip("/").replace("/", "_"),
            recover,
        )
        self.assertTrue(no_recover.endswith("_interrupted_incremental_no_recover_local"))
        self.assertNotEqual(recover, no_recover)
        self.assertNotIn(recover, no_recover)


class WebDavTempFileTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory(prefix="rs-harness-test-")
        base = Path(self.tmp.name)
        self.root = base / "remote"
        self.server = harness.Server(
            root=self.root,
            log_path=base / "server.log",
            control_path=base / "control.json",
        )
        self.server.start()
        self.server.set_control({})

    def tearDown(self) -> None:
        self.server.stop()
        self.tmp.cleanup()

    def _request(self, method: str, path: str, body: bytes = b"", headers=None) -> tuple[int, bytes]:
        conn = http.client.HTTPConnection("127.0.0.1", self.server.port, timeout=5)
        try:
            conn.request(method, path, body=body, headers=headers or {})
            response = conn.getresponse()
            return response.status, response.read()
        finally:
            conn.close()

    def test_temp_path_is_hidden_in_destination_directory(self) -> None:
        path = webdav_server.temp_path_for("/root/dir/file.bin")
        self.assertEqual(os.path.dirname(path), "/root/dir")
        self.assertTrue(os.path.basename(path).startswith(webdav_server.TEMP_PREFIX))

    def test_in_progress_put_is_not_listed_and_completes_atomically(self) -> None:
        conn = http.client.HTTPConnection("127.0.0.1", self.server.port, timeout=5)
        try:
            conn.putrequest("PUT", "/dir/file.bin")
            conn.putheader("Content-Length", "10")
            conn.endheaders()
            conn.send(b"hello")

            temp_files = []
            deadline = time.monotonic() + 3
            while time.monotonic() < deadline:
                if (self.root / "dir").is_dir():
                    temp_files = [
                        p.name
                        for p in (self.root / "dir").iterdir()
                        if p.name.startswith(webdav_server.TEMP_PREFIX)
                    ]
                    if temp_files:
                        break
                time.sleep(0.01)
            self.assertEqual(1, len(temp_files))

            status, body = self._request("PROPFIND", "/dir/", headers={"Depth": "1"})
            self.assertEqual(207, status)
            self.assertNotIn(b"rs-harness-tmp", body)

            conn.send(b"world")
            response = conn.getresponse()
            self.assertEqual(201, response.status)
            response.read()
        finally:
            conn.close()

        status, body = self._request("GET", "/dir/file.bin")
        self.assertEqual(200, status)
        self.assertEqual(b"helloworld", body)
        names = sorted(p.name for p in (self.root / "dir").iterdir())
        self.assertEqual(["file.bin"], names)

    def test_aborted_put_removes_temp_file(self) -> None:
        dir_path = self.root / "dir"
        conn = http.client.HTTPConnection("127.0.0.1", self.server.port, timeout=5)
        try:
            conn.putrequest("PUT", "/dir/aborted.bin")
            conn.putheader("Content-Length", "10")
            conn.endheaders()
            conn.send(b"hello")

            deadline = time.monotonic() + 2
            temp_names = []
            while time.monotonic() < deadline:
                if dir_path.is_dir():
                    temp_names = [
                        p.name
                        for p in dir_path.iterdir()
                        if p.name.startswith(webdav_server.TEMP_PREFIX)
                    ]
                    if temp_names:
                        break
                time.sleep(0.01)
            self.assertEqual(1, len(temp_names), "expected an in-progress temp file before abort")
            self.assertFalse((dir_path / "aborted.bin").exists())
        finally:
            conn.close()

        deadline = time.monotonic() + 2
        leftovers = [
            p.name
            for p in dir_path.iterdir()
            if p.name.startswith(webdav_server.TEMP_PREFIX)
        ]
        while time.monotonic() < deadline and leftovers:
            time.sleep(0.01)
            leftovers = [
                p.name
                for p in dir_path.iterdir()
                if p.name.startswith(webdav_server.TEMP_PREFIX)
            ]
        self.assertEqual([], leftovers)
        self.assertFalse((dir_path / "aborted.bin").exists())


if __name__ == "__main__":
    unittest.main()
