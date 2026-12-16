#!/usr/bin/env python3
"""Host-only checks for the disposable WebDAV harness helpers."""
from __future__ import annotations

import contextlib
import http.client
import io
import json
import os
import subprocess
import sys
import tempfile
import time
import unittest
from pathlib import Path
from unittest.mock import patch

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


def _comparison(
    left: int = 6,
    right: int | None = None,
    *,
    only_left: int = 0,
    only_right: int = 0,
    content_differences: int = 0,
) -> dict:
    if right is None:
        right = left
    identical = only_left == 0 and only_right == 0 and content_differences == 0
    return {
        "left_files": left,
        "right_files": right,
        "only_left": only_left,
        "only_right": only_right,
        "content_differences": content_differences,
        "sample_differences": [],
        "identical": identical,
    }


def valid_scenario_payload(name: str) -> dict:
    if name in ("unchanged_1k", "unchanged_10k"):
        files = 1000 if name == "unchanged_1k" else 10000
        return {
            "scenario": name,
            "files": files,
            "upload_repeat": {
                "first": {"exit_code": 0, "put_requests": 0},
                "second": {"exit_code": 0, "put_requests": 0},
            },
            "download_repeat": {
                "first": {"exit_code": 0, "get_requests": files},
                "second": {"exit_code": 0, "get_requests": 0},
            },
            "verification": _comparison(files),
        }
    if name == "incremental_1pct":
        return {
            "scenario": "same-size edits",
            "baseline": {"exit_code": 0},
            "changed_same_size_files_per_batch": 10,
            "wd_no_checksum_same_size": {"exit_code": 0, "remote_content_mismatches_after": 10},
            "wd_checksum_same_size": {"exit_code": 0, "remote_content_mismatches_after": 10},
            "nc_no_checksum_same_size_legacy_env": {"exit_code": 0, "remote_content_mismatches_after": 10},
            "nc_no_checksum_same_size_modern_env": {"exit_code": 0, "remote_content_mismatches_after": 0},
            "nc_checksum_same_size": {"exit_code": 0, "remote_content_mismatches_after": 0},
            "wd_size_changing": {"exit_code": 0, "remote_content_mismatches_after": 0},
        }
    if name == "checksums":
        correct = {
            "first_download": {"exit_code": 0, "get_requests": 200, "error_count": 0},
            "verification_after_first": _comparison(200),
            "repeat_unchanged": {"exit_code": 0, "get_requests": 0, "error_count": 0},
            "verification_after_repeat": _comparison(200),
        }
        wrong_download = {
            "first_download": {
                "exit_code": 1,
                "get_requests": 578,
                "error_count": 577,
                "checksum_messages": ["corrupted on transfer: sha1 hashes differ"],
            },
            "verification_after_first": _comparison(200, 11, only_left=189),
            "repeat_unchanged": {
                "exit_code": 1,
                "get_requests": 567,
                "error_count": 577,
                "checksum_messages": ["corrupted on transfer: sha1 hashes differ"],
            },
            "verification_after_repeat": _comparison(200, 11, only_left=189),
        }
        wrong_upload_run = {
            "exit_code": 1,
            "error_count": 577,
            "checksum_messages": ["corrupted on transfer: sha1 hashes differ"],
        }
        return {
            "scenario": "checksums",
            "modes": {
                "correct": correct,
                "omit": {
                    "first_download": {"exit_code": 0, "get_requests": 200, "error_count": 0},
                    "verification_after_first": _comparison(200),
                    "repeat_unchanged": {"exit_code": 0, "get_requests": 0, "error_count": 0},
                    "verification_after_repeat": _comparison(200),
                },
                "wrong": wrong_download,
                "local_to_remote_wrong": {
                    "first_upload": dict(wrong_upload_run),
                    "repeat_unchanged": dict(wrong_upload_run),
                    "verification_vs_source": _comparison(200, 11, only_left=189),
                },
            },
        }
    if name == "timestamp_precision":
        return {
            "scenario": "timestamp skew",
            "results": {
                "legacy_no_set_modtime": {
                    "download_first_get_requests": 100,
                    "download_after_mtime_shift": {
                        "exit_code": 0,
                        "get_requests": 0,
                        "get_bytes": 0,
                        "error_count": 0,
                    },
                    "upload_after_mtime_shift": {
                        "exit_code": 0,
                        "put_requests": 0,
                        "put_bytes": 0,
                        "proppatch_requests": 0,
                        "error_count": 0,
                    },
                },
                "modern_modtime_enabled": {
                    "download_first_get_requests": 100,
                    "download_after_mtime_shift": {
                        "exit_code": 0,
                        "get_requests": 0,
                        "get_bytes": 0,
                        "error_count": 0,
                    },
                    "upload_after_mtime_shift": {
                        "exit_code": 0,
                        "put_requests": 0,
                        "put_bytes": 0,
                        "proppatch_requests": 100,
                        "error_count": 0,
                    },
                },
            },
        }
    if name == "interrupted":
        return {
            "scenario": "interrupted connections",
            "download_with_transient_drops": {
                "exit_code": 0,
                "error_count": 0,
                "faults": {"drop_get": 3},
                "verification": _comparison(20),
            },
            "upload_with_transient_drops": {
                "exit_code": 0,
                "error_count": 0,
                "faults": {"drop_put": 3},
                "verification": _comparison(5),
            },
            "download_retry_exhausted": {
                "exit_code": 5,
                "error_count": 13,
                "retry_messages": ["Attempt 3/3 failed"],
                "faults": {"drop_get": 300},
                "partial_files_left": [],
                "verification_against_source": _comparison(20, 19, only_left=1),
            },
        }
    if name == "stall_cancel":
        return {
            "scenario": "stalled cancellation",
            "production_stall_without_timeout": {
                "exit_code": -9,
                "timed_out_by_harness": True,
                "signal_sent": None,
            },
            "production_stall_with_sigterm_cancel": {
                "exit_code": 143,
                "timed_out_by_harness": False,
                "signal_sent": "SIGTERM",
                "exit_after_signal_s": 0.02,
                "still_alive_after_signal": False,
            },
            "stopped_process_sigterm_escalation": {
                "still_alive_1_5s_after_sigterm": True,
            },
            "diagnostic_explicit_timeout": {
                "exit_code": 0,
                "timed_out_by_harness": False,
                "signal_sent": None,
                "still_alive_after_signal": False,
            },
        }
    if name == "cancel_restart":
        return {
            "scenario": "cancel restart",
            "initial_resync_cancelled_sigterm": {
                "signal_sent": "SIGTERM",
                "exit_code": 143,
                "still_alive_after_signal": False,
                "lock_files_after": [],
            },
            "hard_killed_sigkill": {
                "signal_sent": "SIGKILL",
                "exit_code": -9,
                "still_alive_after_signal": False,
                "lock_files_after": ["/tmp/session.lck"],
                "lock_metadata_after": [
                    {"TimeRenewed": "2026-01-01T00:00:00Z", "TimeExpires": "2026-01-01T00:02:00Z", "PID": 42}
                ],
            },
            "next_incremental_with_leftover_lock": {"exit_code": 1, "lock_error": True},
            "next_resync_with_leftover_lock": {"exit_code": 1, "lock_error": True},
            "after_lock_expiry_incremental": {"exit_code": 7, "lock_error": False},
            "after_lock_expiry_resync": {"exit_code": 0},
        }
    if name == "interrupted_incremental":
        killed = {
            "exit_code": -9,
            "signal_sent": "SIGKILL",
            "locks_after": [{"TimeExpires": "2000-01-01T00:00:02Z"}],
            "verification_before_retry": _comparison(30, content_differences=3),
        }
        return {
            "scenario": "interrupted incremental",
            "without_recover_control": {
                "initial_resync": {"exit_code": 0},
                "incremental_baseline": {"exit_code": 0},
                "killed_incremental": killed,
                "next_incremental_after_lock_expiry": {
                    "exit_code": 7,
                    "lock_error": False,
                    "requires_resync": True,
                    "verification": _comparison(30, content_differences=3),
                },
                "conflict_after_recovery": None,
            },
            "production_with_recover": {
                "initial_resync": {"exit_code": 0},
                "incremental_baseline": {"exit_code": 0},
                "killed_incremental": killed,
                "next_incremental_after_lock_expiry": {
                    "exit_code": 0,
                    "lock_error": False,
                    "requires_resync": False,
                    "verification": _comparison(30),
                },
                "conflict_after_recovery": {
                    "exit_code": 0,
                    "original_present_local": False,
                    "original_present_remote": False,
                    "both_versions_preserved": True,
                },
            },
        }
    if name == "unicode_nested":
        return {
            "scenario": "unicode nested",
            "files": 6,
            "upload": {"exit_code": 0, "put_requests": 6, "put_bytes": 174, "errors": []},
            "download": {"exit_code": 0, "get_requests": 6, "get_bytes": 174, "errors": []},
            "verification": _comparison(6),
            "repeat_unchanged_upload_put_requests": 0,
            "repeat_unchanged_download_get_requests": 0,
        }
    if name == "large_files":
        return {
            "scenario": "large files",
            "upload": {"exit_code": 0, "put_requests": 2, "put_bytes": 20971520, "error_count": 0},
            "download": {"exit_code": 0, "get_requests": 2, "get_bytes": 20971520, "error_count": 0},
            "verification": _comparison(2),
            "download_with_transient_mid_stream_drop": {
                "exit_code": 0,
                "error_count": 0,
                "verification": _comparison(2),
            },
        }
    if name == "concurrent_triggers":
        return {
            "scenario": "concurrent triggers",
            "unchanged": {
                "processes": [{"exit_code": 0} for _ in range(4)],
                "verification": _comparison(200),
            },
            "overlapping_writes": {
                "processes": [{"exit_code": 0} for _ in range(4)],
                "verification": _comparison(220),
            },
        }
    if name == "bisync_long_lock_renewal":
        return {
            "scenario": "long lock renewal",
            "first_exit_code": 0,
            "timed_out": False,
            "snapshot_count": 2,
            "lock_snapshots": [{"t": 0.2}, {"t": 60.3}],
            "concurrent_invocation": {
                "exit_code": 1,
                "lock_before": {"TimeExpires": "2026-01-01T00:02:00Z"},
            },
            "verification": _comparison(105),
            "lock_after_first_exit": None,
        }
    raise AssertionError(name)


class ScenarioValidationTest(unittest.TestCase):
    def test_all_documented_scenarios_validate(self) -> None:
        for name, _method in harness.all_scenarios() + harness.opt_in_scenarios():
            with self.subTest(scenario=name):
                payload = valid_scenario_payload(name)
                self.assertEqual([], harness.validate_scenario_result(name, payload))

    def test_intentional_faults_and_negative_controls_are_accepted(self) -> None:
        # Wrong checksums fail loudly and leave a partial destination.
        checksums = valid_scenario_payload("checksums")
        self.assertNotEqual(0, checksums["modes"]["wrong"]["first_download"]["exit_code"])
        self.assertEqual([], harness.validate_scenario_result("checksums", checksums))

        # Retry exhaustion fails without corrupting or leaving partial files.
        interrupted = valid_scenario_payload("interrupted")
        self.assertEqual(5, interrupted["download_retry_exhausted"]["exit_code"])
        self.assertEqual([], harness.validate_scenario_result("interrupted", interrupted))

        # Stalls are cancelled/killed intentionally, and the no-recover control
        # is expected to fail requiring --resync.
        self.assertEqual([], harness.validate_scenario_result("stall_cancel", valid_scenario_payload("stall_cancel")))
        self.assertEqual(
            [],
            harness.validate_scenario_result(
                "interrupted_incremental", valid_scenario_payload("interrupted_incremental")
            ),
        )

        # Unguarded concurrent overlapping triggers may report process errors.
        concurrent = valid_scenario_payload("concurrent_triggers")
        concurrent["overlapping_writes"]["processes"][0]["exit_code"] = 1
        self.assertEqual([], harness.validate_scenario_result("concurrent_triggers", concurrent))

        # Same-size edits on generic/legacy backends remain documented mismatches.
        incremental = valid_scenario_payload("incremental_1pct")
        self.assertEqual(10, incremental["wd_no_checksum_same_size"]["remote_content_mismatches_after"])
        self.assertEqual([], harness.validate_scenario_result("incremental_1pct", incremental))

    def test_unexpected_nonzero_exit_is_rejected(self) -> None:
        payload = valid_scenario_payload("unicode_nested")
        payload["upload"]["exit_code"] = 2
        failures = harness.validate_scenario_result("unicode_nested", payload)
        self.assertTrue(any("unicode_nested.upload.exit_code" in failure for failure in failures), failures)

    def test_positive_scenario_timeout_is_rejected(self) -> None:
        payload = valid_scenario_payload("stall_cancel")
        payload["diagnostic_explicit_timeout"]["timed_out_by_harness"] = True
        payload["diagnostic_explicit_timeout"]["exit_code"] = -9
        failures = harness.validate_scenario_result("stall_cancel", payload)
        self.assertTrue(any("diagnostic_explicit_timeout" in failure for failure in failures), failures)

    def test_missing_result_field_or_files_is_rejected(self) -> None:
        missing_comparison = valid_scenario_payload("unicode_nested")
        del missing_comparison["verification"]
        failures = harness.validate_scenario_result("unicode_nested", missing_comparison)
        self.assertTrue(any("verification" in failure for failure in failures), failures)

        missing_files = valid_scenario_payload("unicode_nested")
        missing_files["verification"] = _comparison(5)
        failures = harness.validate_scenario_result("unicode_nested", missing_files)
        self.assertTrue(any("left_files" in failure for failure in failures), failures)

        missing_field = valid_scenario_payload("checksums")
        del missing_field["modes"]["correct"]["first_download"]["get_requests"]
        failures = harness.validate_scenario_result("checksums", missing_field)
        self.assertTrue(any("get_requests" in failure for failure in failures), failures)

    def test_incorrect_comparison_is_rejected(self) -> None:
        payload = valid_scenario_payload("unchanged_1k")
        payload["verification"]["content_differences"] = 1
        failures = harness.validate_scenario_result("unchanged_1k", payload)
        self.assertTrue(any("inconsistent with difference counts" in failure for failure in failures), failures)

        payload = valid_scenario_payload("unchanged_1k")
        payload["verification"]["identical"] = False
        payload["verification"]["only_left"] = 1
        failures = harness.validate_scenario_result("unchanged_1k", payload)
        self.assertTrue(any("expected True" in failure for failure in failures), failures)

    def test_harness_error_and_malformed_result_are_rejected(self) -> None:
        failures = harness.validate_scenario_result(
            "unicode_nested", {"scenario": "unicode_nested", "harness_error": "RuntimeError: boom"}
        )
        self.assertTrue(any("harness_error" in failure for failure in failures), failures)
        failures = harness.validate_scenario_result("unicode_nested", [])
        self.assertTrue(failures)
        failures = harness.validate_scenario_result("unknown", {"scenario": "unknown"})
        self.assertTrue(any("no validation rules" in failure for failure in failures), failures)


class HarnessCliTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory(prefix="rs-harness-cli-")
        self.addCleanup(self.tmp.cleanup)
        self.workdir = Path(self.tmp.name)

    def _run_main(self, stdout: io.StringIO, stderr: io.StringIO, scenarios: str = "unicode_nested") -> int:
        with contextlib.redirect_stdout(stdout), contextlib.redirect_stderr(stderr):
            return harness.main(
                [
                    "--rclone",
                    sys.executable,
                    "--workdir",
                    str(self.workdir),
                    "--scenarios",
                    scenarios,
                ]
            )

    def test_main_returns_zero_for_valid_scenario(self) -> None:
        payload = valid_scenario_payload("unicode_nested")
        stdout, stderr = io.StringIO(), io.StringIO()
        with patch.object(harness.ScenarioRunner, "scenario_unicode_nested", return_value=payload):
            code = self._run_main(stdout, stderr)
        self.assertEqual(0, code, stderr.getvalue())
        data = json.loads((self.workdir / "results.json").read_text(encoding="utf-8"))
        self.assertEqual({}, data["validation_failures"])
        self.assertEqual(payload, data["results"]["unicode_nested"])

    def test_main_returns_nonzero_for_invalid_scenario_result(self) -> None:
        payload = valid_scenario_payload("unicode_nested")
        payload["upload"]["exit_code"] = 7
        stdout, stderr = io.StringIO(), io.StringIO()
        with patch.object(harness.ScenarioRunner, "scenario_unicode_nested", return_value=payload):
            code = self._run_main(stdout, stderr)
        self.assertEqual(1, code)
        self.assertIn("VALIDATION FAILED unicode_nested", stderr.getvalue())
        data = json.loads((self.workdir / "results.json").read_text(encoding="utf-8"))
        self.assertIn("unicode_nested", data["validation_failures"])

    def test_main_returns_nonzero_for_harness_exception(self) -> None:
        stdout, stderr = io.StringIO(), io.StringIO()
        with patch.object(harness.ScenarioRunner, "scenario_unicode_nested", side_effect=RuntimeError("boom")):
            code = self._run_main(stdout, stderr)
        self.assertEqual(1, code)
        data = json.loads((self.workdir / "results.json").read_text(encoding="utf-8"))
        result = data["results"]["unicode_nested"]
        self.assertIn("RuntimeError: boom", result["harness_error"])
        self.assertIn("unicode_nested", data["validation_failures"])

    def test_main_returns_two_for_unknown_or_empty_scenario_selection(self) -> None:
        stdout, stderr = io.StringIO(), io.StringIO()
        self.assertEqual(2, self._run_main(stdout, stderr, "does_not_exist"))
        stdout, stderr = io.StringIO(), io.StringIO()
        self.assertEqual(2, self._run_main(stdout, stderr, ","))

    def test_cli_process_exits_nonzero_for_harness_error(self) -> None:
        output = self.workdir / "cli-results.json"
        completed = subprocess.run(
            [
                sys.executable,
                "-B",
                str(Path(harness.__file__).resolve()),
                "--rclone",
                str(self.workdir / "missing-rclone"),
                "--workdir",
                str(self.workdir),
                "--scenarios",
                "unicode_nested",
                "--output",
                str(output),
            ],
            capture_output=True,
            text=True,
            timeout=30,
            check=False,
        )
        self.assertEqual(1, completed.returncode, completed.stderr)
        self.assertIn("VALIDATION FAILED unicode_nested", completed.stderr)
        data = json.loads(output.read_text(encoding="utf-8"))
        self.assertIn("harness_error", data["results"]["unicode_nested"])
        self.assertIn("unicode_nested", data["validation_failures"])


if __name__ == "__main__":
    unittest.main()
