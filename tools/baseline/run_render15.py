#!/usr/bin/env python3
"""Time the R6 app-default full render, never the existing cache-hit SLO.

Usage: python3 tools/baseline/run_render15.py installed-signed.apk [--serial SERIAL]
All 40 timed exports: append --matrix NEW_REPORT_DIR (32 min idle + work and cooldown).
A physical test phone with the matching release and instrumentation APKs is required.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile

import bench_report
from corpus.make_source import png_bytes

HERE = Path(__file__).resolve().parent
SIZES = ((4080, 3060), (6000, 4000))
LIMIT_MS = 15_000
RUNS = 5
LOOKS = {
    "default": ("STRESS_EDITOR_DEFAULTS", "kodak_portra_400", "kodak_supra_endura"),
    "800t": ("STRESS_CINESTILL_800T", "cinestill_800t", "kodak_2383"),
}


def cell_for(look: str, fmt: str) -> dict:
    cell = dict(id=LOOKS[look][0], formats=[fmt])
    if look == "default":
        cell.update(editor_defaults=True)
    else:
        cell.update(preset="CineStill 800T", route="print",
                    effects=["grain", "halation", "dir_couplers"])
    return cell


def check(capture: dict, size: tuple[int, int], fmt: str, look: str = "default",
          *, enforce_limit: bool = True) -> list[str]:
    """One process per size. Do not throw out the first render or average away misses."""
    expected_cell, film, paper = LOOKS[look]
    protocol = capture["protocol"]
    samples = capture["samples"]
    errors = []
    if (protocol.get("smoke") is not False or protocol.get("cache_bypassed") is not True
            or protocol.get("requested_runs") != RUNS or len(samples) != RUNS):
        errors.append("incomplete, cached or smoke capture")
    device = capture["device"]
    if not device.get("model") or capture["app"].get("debuggable") is not False:
        errors.append("release/device identity unavailable")
    if not (device.get("abis") or [""])[0].startswith("arm64") or any(
        token in str(device.get("build_fingerprint", "")).lower()
        for token in ("emulator", "generic/", "sdk_gphone", "goldfish", "ranchu")
    ):
        errors.append("expected an arm64 physical phone")
    for i, s in enumerate(samples):
        prefix = f"{size[0]}x{size[1]} run {i}"
        if (s["cell"] != expected_cell or s["format"] != fmt or s["run_index"] != i
                or s["state"] != ("cold" if i == 0 else "warm")
                or s["served_from_cache"] is not False or not s.get("render_id")
                or not s.get("engine_sample_sha256") or s["phases_ms"].get("simulate", 0) <= 0):
            errors.append(f"{prefix}: expected a fresh render")
        required = ("gpu_export", "fast_render", "fast_noise", "edr", "grain", "halation", "dir_couplers")
        if (not all(s.get(k) is True for k in required) or s.get("scan_film") is not False
                or s.get("film") != film or s.get("paper") != paper):
            errors.append(f"{prefix}: {look} Fast export not exercised")
        if look == "800t" and (s.get("headroom_ev") != 4
                               or not abs(s.get("boost_ev", 0) - .6) <= .0001):
            errors.append(f"{prefix}: CineStill headroom or highlight boost changed")
        for step in ("render", "published"):
            if (s.get(step + "_width"), s.get(step + "_height")) != size:
                errors.append(f"{prefix}: wrong {step} dimensions")
        if (s.get("thermal_wait", {}).get("start_status") != 0
                or s.get("thermal_wait", {}).get("timed_out") is not False):
            errors.append(f"{prefix}: thermal precondition unavailable or missed")
        if (type(s["total_ms"]) is not int or s["total_ms"] <= 0
                or (enforce_limit and s["total_ms"] > LIMIT_MS)):
            errors.append(f"{prefix}: {s['total_ms']} ms (limit {LIMIT_MS})")
    if len({s.get("render_id") for s in samples}) != len(samples):
        errors.append("duplicate native render ID")
    return errors


class InvalidEvidence(Exception):
    """The instrumentation or host rejected mismatched evidence."""


class CaptureFailure(Exception):
    """A fixed, safe reason; never copy adb output, paths or serials into summaries."""


def collect(args: argparse.Namespace, out: Path, size: tuple[int, int], *, strict: bool = False):
    """One benchmark process for one size/format/look. The matrix opts into stricter starts."""
    width, height = size
    target = out / f"{width}x{height}"
    target.mkdir()
    source = target / "source.png"
    config = target / "corpus.json"
    png = png_bytes(width, height)
    source.write_bytes(png)
    corpus = json.loads((HERE / "corpus.json").read_text(encoding="utf-8"))
    corpus["source"].update(width=width, height=height, bytes=len(png),
                            sha256=hashlib.sha256(png).hexdigest())
    cell = cell_for(args.look, args.format)
    corpus["cells"] = [cell]
    if strict:
        corpus["protocol"]["strict_render15"] = True
    config.write_text(json.dumps(corpus, indent=2), encoding="utf-8")
    del png
    env = dict(os.environ, SPK_BENCH_SOURCE=str(source), SPK_BENCH_CORPUS=str(config),
               SPK_BENCH_OUT=str(target), SPK_BENCH_BYPASS_CACHE="1", SPK_BENCH_GPU_EXPORT="1",
               SPK_BENCH_FAST_RENDER="1", SPK_BENCH_FAST_NOISE="1", SPK_BENCH_DETACH="0",
               SPK_BENCH_PARALLEL_POOL="-1", SPK_BENCH_CHUNKS_PER_WORKER="0")
    # The base runner verifies the installed APK, source bytes, repeated digests,
    # stage totals and lifecycle. The extra checks apply only to this time budget.
    command = ["bash", str(HERE / "run_bench.sh"), str(args.apk.resolve()), str(RUNS), cell["id"],
               args.serial]
    if strict:
        proc = subprocess.run(command, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                              env=env, timeout=3600)
        if proc.returncode:
            if b"RENDER15_THERMAL_BLOCKED" in proc.stdout:
                raise CaptureFailure("thermal precondition failed before measurement")
            if (b"stale APK:" in proc.stdout or b"benchmark refuses a debuggable" in proc.stdout
                    or (target / "capture" / "capture.json").is_file()):
                raise InvalidEvidence("mismatched artifact, timing, lifecycle or output")
            raise CaptureFailure("device or instrumentation failed")
    else:
        subprocess.run(command, check=True, env=env)
    capture = bench_report.load(target / "capture" / "capture.json")
    stages = (target / "stage-timings.log").read_text(errors="replace")
    routes: dict[str, str] = {}
    for render_id, line in re.findall(r"stage timings ms \[export id=(\d+)\]: (.*)", stages):
        # Logcat can also contain earlier processes with repeated native IDs.
        # Ambiguous matches do not establish a route for the current process.
        routes[render_id] = "" if strict and render_id in routes else line
    return corpus, capture, routes


def run(args: argparse.Namespace, out: Path, size: tuple[int, int]) -> list[str]:
    corpus, capture, routes = collect(args, out, size)
    width, height = size
    for s in capture["samples"]:
        line = routes.get(str(s.get("render_id")), "")
        route = re.search(r"fast_film=\S+ gpu_film=\S+", line)
        # A requested GPU route is not evidence of a Vulkan dispatch.
        print(f"{width}x{height} {s['state']} {s['run_index']}: {s['total_ms']} ms; "
              f"{route.group() if route else 'backend unknown; check stage-timings.log'}")
    return check(capture, size, args.format, args.look)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--serial", default="")
    parser.add_argument("--look", choices=sorted(LOOKS), help="single run, default: default")
    parser.add_argument("--format", choices=["PNG8", "JPEG_Q95"], help="single run, default: PNG8")
    parser.add_argument("--matrix", type=Path, metavar="NEW_REPORT_DIR", help=(
        "opt in to 40 timed exports on one physical Android 10+ ARM64 phone; "
        "32 min idle plus work and thermal waits; write local redacted JSON + Markdown"))
    args = parser.parse_args()
    if not args.apk.is_file() or not shutil.which("adb"):
        parser.error("signed APK file and adb with a physical device are required")
    if args.matrix is not None:
        if args.look or args.format:
            parser.error("--matrix already covers both looks and formats")
        if args.matrix.exists() or not args.matrix.parent.is_dir():
            parser.error("--matrix requires a new directory under an existing parent")
        from render15_matrix import run_matrix
        return run_matrix(args)
    args.look = args.look or "default"
    args.format = args.format or "PNG8"
    base = HERE.parents[1] / "build"
    base.mkdir(exist_ok=True)
    out = Path(tempfile.mkdtemp(prefix="render15-", dir=base))
    print(f"Evidence: {out}", flush=True)
    errors = []
    for size in SIZES:
        errors += run(args, out, size)
    for error in errors:
        print(error, file=sys.stderr)
    print(("FAIL" if errors else "PASS") + f": {args.look} {args.format} decode to publication, "
          f"first + {RUNS-1} warm full renders per size, max {LIMIT_MS} ms; not UI tap latency")
    return int(bool(errors))


if __name__ == "__main__":
    sys.exit(main())
