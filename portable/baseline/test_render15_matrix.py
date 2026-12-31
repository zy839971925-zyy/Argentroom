# SPDX-License-Identifier: GPL-3.0-only
"""Host-only controls; never select a real device, run adb or claim phone evidence."""
from product_checkout import PRODUCT_ROOT
import argparse
from contextlib import redirect_stderr, redirect_stdout
import hashlib
import io
import itertools
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

sys.path.insert(0, str((PRODUCT_ROOT / 'tools' / 'baseline')))
import render15_matrix as matrix  # noqa: E402
import run_render15 as gate  # noqa: E402
from corpus import make_source  # noqa: E402

SECRET = "serial-never-export-123456"
APK = b"unit-test-only"
SHA = hashlib.sha256(APK).hexdigest()


def valid(group):
    look, fmt, (width, height) = group
    cell, film, paper = gate.LOOKS[look]
    seed = "a" * 64 if width == 4080 else "b" * 64
    corpus = dict(source=dict(width=width, height=height, sha256=seed, bytes=99))
    capture = {
        "protocol": dict(smoke=False, cache_bypassed=True, requested_runs=5, gate_runs=5,
                         strict_render15=True, idle_between_runs_ms=60000, max_thermal_wait_ms=300000,
                         gpu_export=True, fast_render=True, fast_noise=True),
        "device": dict(model="Phone 2", sdk_int=35, abis=["arm64-v8a"], build_fingerprint=SECRET),
        "app": dict(package="com.argentroom.app", version_name="1.3.0", version_code=24,
                    debuggable=False, apk_sha256=SHA),
        "journeys": dict(cancellation="cancelled:CancellationException",
                         foreground_during_export=True, reopen_published="pass"),
        "corpus": dict(source_sha256=seed, source_bytes=99, width=width, height=height,
                       raw_uri="content://private/photo"),
        "samples": [dict(
            cell=cell, format=fmt, run_index=i, state="cold" if i == 0 else "warm",
            served_from_cache=False, render_id=i + 1,
            engine_sample_sha256="ab" * 32, decoded_sample_sha256="cd" * 32,
            normalized_metadata_sha256="dc" * 32, container_sha256="1e" * 32,
            container_bytes=240, gpu_export=True, fast_render=True, fast_noise=True,
            edr=True, film=film, paper=paper, grain=True, halation=True, dir_couplers=True,
            scan_film=False, headroom_ev=4, boost_ev=.6 if look == "800t" else 0,
            render_width=width, render_height=height, published_width=width, published_height=height,
            thermal_wait=dict(required=0, start_status=0, timer_start_status=0, timed_out=False,
                              waited_ms=0),
            environment=dict(thermal_status=1, raw_trace="trace-hidden"),
            used_native_bitmap_ingress=True,
            decode_breakdown_ms=dict(bitmap_decode=1120, get_pixels=0, convert=380),
            total_ms=15000 - i, phases_sum_ms=15000 - i,
            phases_ms=dict(decode=1500, simulate=11000 - i, grade=0, encode=2500, marker="private"),
        ) for i in range(5)],
    }
    return corpus, capture, {"1": "gpu_film=ok3/calls4/first:test " + SECRET}


class MatrixControls(unittest.TestCase):
    group = matrix.ORDER[1]

    def test_plan_covers_each_cell_once_and_keeps_cold(self):
        self.assertEqual(len(matrix.ORDER), 8)
        self.assertEqual(set(matrix.ORDER), set(itertools.product(
            ("default", "800t"), ("JPEG_Q95", "PNG8"), ((4080, 3060), (6000, 4000)))))
        for group in matrix.ORDER:
            _, row = matrix.evaluate(group, *valid(group), SHA)
            self.assertEqual(("PASS", 15000, 14999, 11000), (
                row["status"], row["cold_ms"], row["max_warm_ms"], row["max_simulate_ms"]))
            self.assertEqual(3, row["samples"][0]["film_gpu_engaged"])
            self.assertEqual(4, row["samples"][0]["film_gpu_calls"])
            self.assertIsNone(row["samples"][1]["film_gpu_engaged"])

    def test_cold_or_warm_miss_fails_but_ambiguity_is_not_a_timing(self):
        for index in (0, 2, 4):
            corpus, capture, routes = valid(self.group)
            sample = capture["samples"][index]
            sample["total_ms"] = 15001
            _, row = matrix.evaluate(self.group, corpus, capture, routes, SHA)
            self.assertEqual(("OVER_BUDGET", [index]), (row["status"], row["over_budget_indices"]))
            sample["render_width"] = 640
            with self.assertRaises(matrix.Mismatch):
                matrix.evaluate(self.group, corpus, capture, routes, SHA)

    def test_stale_artifact_wrong_look_or_corrupt_evidence_never_pass(self):
        for section, changes in (
            ("app", dict(apk_sha256="0" * 64)), ("app", dict(debuggable=True)),
            ("device", dict(sdk_int=28)), ("device", dict(abis=["x86_64"])),
            ("device", dict(build_fingerprint="sdk_gphone64")),
            ("corpus", dict(source_bytes=10)), ("corpus", dict(source_sha256="f" * 64)),
            ("protocol", dict(strict_render15=False)), ("protocol", dict(idle_between_runs_ms=0)),
            ("protocol", dict(cache_bypassed=False)), ("protocol", dict(fast_noise=False)),
            ("journeys", dict(cancellation="cancelled:OutOfMemoryError")),
            ("journeys", dict(reopen_published="fail")),
            ("sample", dict(state="cold")), ("sample", dict(render_id=1)),
            ("sample", dict(published_width=1024)), ("sample", dict(fast_render=False)),
            ("sample", dict(engine_sample_sha256="1" * 64)), ("sample", dict(boost_ev=float("nan"))),
            ("sample", dict(decoded_sample_sha256="")), ("sample", dict(container_sha256="bad")),
            ("sample", dict(total_ms=float("nan"))), ("sample", dict(phases_sum_ms=14998)),
            ("sample", dict(used_native_bitmap_ingress=1)),
            ("sample", dict(total_ms=16000)), ("sample", dict(render_id=True)),
            ("thermal_wait", dict(start_status=1)), ("thermal_wait", dict(timed_out=True)),
            ("thermal_wait", dict(timer_start_status=None)), ("thermal_wait", dict(required=False)),
            ("environment", dict(thermal_status=-1)),
        ):
            with self.subTest(section=section, changes=changes), self.assertRaises(matrix.Mismatch):
                corpus, capture, routes = valid(self.group)
                sample = capture["samples"][1]
                if section == "sample":
                    sample.update(changes)
                elif section in sample:
                    sample[section].update(changes)
                else:
                    capture[section].update(changes)
                matrix.evaluate(self.group, corpus, capture, routes, SHA)

    def test_ambiguous_or_impossible_optional_log_counters_do_not_establish_dispatch(self):
        for line in ("bad", "gpu_film=ok6/calls3", "gpu_film=ok1/calls1 gpu_film=ok0/calls1"):
            corpus, capture, routes = valid(self.group)
            routes["1"] = line
            _, row = matrix.evaluate(self.group, corpus, capture, routes, SHA)
            self.assertIsNone(row["samples"][0]["film_gpu_engaged"])

    def simulate(self, edit):
        with tempfile.TemporaryDirectory() as scratch:
            base = Path(scratch)
            args = argparse.Namespace(matrix=base / "reports", apk=base / "hidden-file.apk", serial=SECRET)
            args.apk.write_bytes(APK)
            dirs = []

            def collect(job, private, size, strict=False):
                self.assertTrue(strict)
                self.assertEqual(SECRET, job.serial)
                self.assertEqual(matrix.ORDER[len(dirs)], (job.look, job.format, size))
                dirs.append(private)
                (private / "raw-stage-trace.txt").write_text(SECRET)
                result = valid(matrix.ORDER[len(dirs) - 1])
                edit(len(dirs), *result)
                return result

            output = io.StringIO()
            with patch.object(matrix, "target", return_value=SECRET) as target, \
                    patch.object(gate, "collect", side_effect=collect), \
                    redirect_stdout(output), redirect_stderr(output):
                status = matrix.run_matrix(args)
            target.assert_called_once_with(SECRET)
            self.assertTrue(all(not d.exists() for d in dirs))
            self.assertEqual({"report.md", "report.json"}, {p.name for p in args.matrix.iterdir()})
            raw = "".join(p.read_text(encoding="utf-8") for p in args.matrix.iterdir()) + output.getvalue()
            for marker in (SECRET, "hidden-file.apk", "raw-stage-trace", "content://", "trace-hidden",
                           "build_fingerprint", "private/photo", "marker", "OSError"):
                self.assertNotIn(marker, raw)
            return status, len(dirs), json.loads((args.matrix / "report.json").read_text(encoding="utf-8"))

    def test_full_matrix_redacts_logs_and_requires_all_forty(self):
        def hide_label(_, corpus, capture, routes):
            capture["device"]["model"] = "Test " + SECRET
        status, count, result = self.simulate(hide_label)
        self.assertEqual((0, 8, "PASS", "withheld"),
                         (status, count, result["status"], result["phone"]["model"]))
        result["groups"][0]["samples"].pop()
        self.assertEqual("INCOMPLETE", matrix.report_status(result["groups"]))
        result["groups"][0] = result["groups"][1]
        self.assertEqual("INCOMPLETE", matrix.report_status(result["groups"]))

    def test_over_budget_measures_remaining_groups(self):
        def miss(index, corpus, capture, routes):
            if index == 1:
                capture["samples"][0]["total_ms"] = 15001
        status, count, result = self.simulate(miss)
        self.assertEqual((1, 8, "OVER_BUDGET"), (status, count, result["status"]))

    def test_capture_failure_is_distinct_and_stops_without_laundering(self):
        for kind in ("hot", "phone", "source", "adb", "interrupted", "timeout", "malformed"):
            def corrupt(index, corpus, capture, routes):
                if index != 3:
                    return
                if kind == "hot":
                    raise gate.CaptureFailure("thermal precondition failed before measurement")
                if kind == "phone":
                    capture["device"]["build_fingerprint"] = "different"
                if kind == "source":
                    corpus["source"]["sha256"] = capture["corpus"]["source_sha256"] = "c" * 64
                if kind == "adb":
                    raise OSError(SECRET)
                if kind == "interrupted":
                    raise KeyboardInterrupt
                if kind == "timeout":
                    raise subprocess.TimeoutExpired([SECRET], timeout=5)
                if kind == "malformed":
                    del capture["samples"][2]["phases_ms"]
            with self.subTest(kind=kind):
                status, count, result = self.simulate(corrupt)
                self.assertEqual((2, 3, "INCOMPLETE"), (status, count, result["status"]))
                self.assertEqual("NOT_RUN", result["groups"][3]["status"])
                self.assertEqual("BLOCKED" if kind in {"hot", "interrupted", "timeout"} else "INVALID",
                                 result["groups"][2]["status"])

    def test_cli_defaults_and_conflicts_are_local(self):
        with tempfile.TemporaryDirectory() as directory:
            apk = Path(directory) / "input.apk"
            apk.write_bytes(APK)
            with patch.object(gate.shutil, "which", return_value="adb"), \
                    patch.object(gate, "HERE", Path(directory) / "tools/baseline"), \
                    patch.object(gate, "run", return_value=[]) as run, \
                    patch.object(sys, "argv", ["gate", str(apk)]), redirect_stdout(io.StringIO()):
                self.assertEqual(0, gate.main())
                self.assertEqual([("default", "PNG8", size) for size in gate.SIZES],
                                 [(n.args[0].look, n.args[0].format, n.args[2]) for n in run.call_args_list])
            for opts in (["--matrix", directory],
                         ["--matrix", directory + "/new", "--look", "800t"],
                         ["--matrix", directory + "/new", "--format", "PNG8"]):
                with patch.object(gate.shutil, "which", return_value="adb"), \
                        patch.object(sys, "argv", ["gate", str(apk), *opts]), \
                        redirect_stderr(io.StringIO()), self.assertRaises(SystemExit) as result:
                    gate.main()
                self.assertEqual(2, result.exception.code)

    def test_pinned_transport_excludes_emulated_or_unsuitable_devices(self):
        for values, success in ((["35", "arm64-v8a", "", ""], True), (["28", "arm64-v8a"], False),
                                (["35", "x86_64"], False), (["35", "arm64-v8a", "1"], False),
                                (["35", "arm64-v8a", "", "1"], False)):
            def respond(command, **kwargs):
                if command == ["adb", "get-serialno"]:
                    return subprocess.CompletedProcess(command, 0, SECRET.encode())
                self.assertEqual(["adb", "-s", SECRET], command[:3])
                return subprocess.CompletedProcess(command, 0, values.pop(0).encode())
            with patch.object(matrix.subprocess, "run", side_effect=respond, create=False):
                if success:
                    self.assertEqual(SECRET, matrix.target(""))
                else:
                    with self.assertRaises(gate.CaptureFailure):
                        matrix.target("")

    def test_staged_request_is_pinned_cool_uncached_and_process_failures_do_not_leak(self):
        source = b"synthetic miniature"
        outcomes = (
            (b"RENDER15_THERMAL_BLOCKED", gate.CaptureFailure),
            (b"stale APK:", gate.InvalidEvidence),
            (b"debug instrumentation failed", gate.CaptureFailure),
            (b"host report rejected a capture", gate.InvalidEvidence),
            (b"success", None),
        )
        for reason, failure in outcomes:
            with self.subTest(reason=reason), tempfile.TemporaryDirectory() as scratch:
                base = Path(scratch)
                look, fmt, size = self.group
                job = argparse.Namespace(apk=base / "hidden-file.apk", serial=SECRET, look=look, format=fmt)

                def process(command, env, **kwargs):
                    self.assertEqual(str(job.apk), command[2])
                    self.assertEqual(["5", gate.LOOKS[look][0], SECRET], command[-3:])
                    self.assertEqual("0", env["SPK_BENCH_DETACH"])
                    for key in ("BYPASS_CACHE", "GPU_EXPORT", "FAST_RENDER", "FAST_NOISE"):
                        self.assertEqual("1", env["SPK_BENCH_" + key])
                    self.assertEqual(subprocess.PIPE, kwargs["stdout"])
                    self.assertEqual(subprocess.STDOUT, kwargs["stderr"])
                    self.assertGreater(kwargs["timeout"], 5 * 300 + 4 * 60)
                    cfg = json.loads(Path(env["SPK_BENCH_CORPUS"]).read_text())
                    self.assertTrue(cfg["protocol"]["strict_render15"])
                    self.assertEqual([gate.cell_for(look, fmt)], cfg["cells"])
                    self.assertEqual(hashlib.sha256(source).hexdigest(), cfg["source"]["sha256"])
                    self.assertEqual(source, Path(env["SPK_BENCH_SOURCE"]).read_bytes())
                    output = Path(env["SPK_BENCH_OUT"])
                    if reason == b"host report rejected a capture":
                        (output / "capture").mkdir()
                        (output / "capture/capture.json").write_text("{}")
                    if reason == b"success":
                        (output / "stage-timings.log").write_text(
                            "stage timings ms [export id=1]: gpu_film=ok1/calls1\n"
                            "stage timings ms [export id=1]: gpu_film=ok2/calls2\n"
                            "stage timings ms [export id=2]: gpu_film=ok1/calls2\n")
                    return subprocess.CompletedProcess(command, int(failure is not None), reason + SECRET.encode())

                with patch.object(gate, "png_bytes", return_value=source), \
                        patch.object(gate.subprocess, "run", side_effect=process), \
                        patch.object(gate.bench_report, "load", return_value={}):
                    if failure is not None:
                        with self.assertRaises(failure) as error:
                            gate.collect(job, base, size, strict=True)
                        self.assertNotIn(SECRET, str(error.exception))
                    else:
                        _, _, routes = gate.collect(job, base, size, strict=True)
                        self.assertEqual({"1": "", "2": "gpu_film=ok1/calls2"}, routes)

    def test_scanline_memo_matches_scalar_pattern_at_band_and_checker_edges(self):
        for w, h in ((2, 1), (7, 9), (19, 35), (33, 67), (88, 128)):
            scalar = bytearray()
            for y in range(h):
                scalar.append(0)
                for x in range(w):
                    scalar.extend(make_source.pixel(x, y, w, h))
            self.assertEqual(bytes(scalar), make_source.raw_scanlines(w, h))


if __name__ == "__main__":
    unittest.main()
