#!/usr/bin/env python3
"""Check a real editor command-to-Gallery interval in a local diagnostics report.

This is a single observed interval, not the signed, repeated instrumentation gate.
No ADB, uploads, app changes or third-party dependencies. Only numeric measurements
and fixed labels are printed. Never print an exception containing report text.
"""
from __future__ import annotations

import argparse
from pathlib import Path
import re
import sys

EVENTS = "--- event log (this and earlier sessions) ---"
LOGCAT = "--- logcat (this session) ---"
MAX_BYTES = 1024 * 1024
MAX_MS = 15_000
PREFIX = re.compile(r"^\d\d-\d\d \d\d:\d\d:\d\d\.\d{3} I (\d{1,10}) .{1,128}?: "
                    r"(process start|export start|export look|export engine|export timeline ms) (.*)$")
PROFILES = {
    "default": ("kodak_portra_400", "kodak_supra_endura", "0.0"),
    "800t": ("cinestill_800t", "kodak_2383", "0.6"),
}
CONTRACT = {"PNG": "sdr-png8-v1", "JPEG": "sdr-jpeg8-v1"}
BEFORE = ("setup", "gpuBefore", "identity", "encodedLookup", "flight", "payloadRead",
          "decode", "metadata", "simulate", "hdrTap", "payloadStore", "grade", "encodePublish")
AFTER = ("afterCommit", "cleanup", "gpuAfter")


class InvalidReport(Exception):
    """Only constant, privacy-safe reasons are emitted."""


def fields(line: str) -> dict[str, str]:
    result = {}
    for word in line.split():
        key, sep, val = word.partition("=")
        if not sep or not val or key in result:
            raise InvalidReport("malformed or duplicate field")
        result[key] = val
    return result


def number(value: str) -> int:
    if not re.fullmatch("[0-9]{1,19}", value):
        raise InvalidReport("missing or invalid counter")
    return int(value)


def records(text: str, stages: dict[int, str] | None = None) -> dict[int, tuple[dict, dict, dict]]:
    # A report can duplicate recent events in logcat, include older sessions,
    # and reuse process-local run numbers. Never stitch across these boundaries.
    if text.count(EVENTS) != 1 or text.count(LOGCAT) != 1:
        raise InvalidReport("missing, duplicate or truncated diagnostics sections")
    events, sep, _ = text.split(EVENTS, 1)[1].partition(LOGCAT)
    if not sep:
        raise InvalidReport("invalid diagnostics section order")
    parsed = [m.groups() for line in events.splitlines() if (m := PREFIX.match(line))]
    starts = [i for i, (_, tag, _) in enumerate(parsed) if tag == "process start"]
    if not starts:
        raise InvalidReport("no process boundary; recapture in a fresh app session")
    first = starts[-1]
    pid = parsed[first][0]
    start = look = engine = None
    result = {}
    for origin, tag, tail in parsed[first + 1:]:
        if tag == "export engine" and stages is None:
            continue  # Keep the legacy elapsed-time-only gate independent of native summaries.
        if origin != pid:
            raise InvalidReport("mixed processes in latest event session")
        if tag == "export start" and start is None:
            start = fields(tail)
        elif tag == "export look" and start is not None and look is None:
            look = fields(tail)
        elif tag == "export engine" and start is not None and look is not None and engine is None:
            engine = tail
        elif tag == "export timeline ms" and start is not None and look is not None:
            timeline = fields(tail)
            run = number(timeline.get("run", ""))
            if not run or run in result:
                raise InvalidReport("duplicate or invalid run id")
            result[run] = start, look, timeline
            if stages is not None and engine is not None:
                stages[run] = engine
            start = look = engine = None
        else:
            raise InvalidReport("incomplete or interleaved exports")
    if start is not None or not result:
        raise InvalidReport("no complete latest export; wait for completion before capturing")
    return result


def counters(summary: str) -> dict[str, int]:
    """Only report bounded counters emitted by stage_timer.h, never the line itself.

    Attempts are not engagement. Missing measurements are not zero. In
    particular an export can use several GPU and CPU stages in one frame.
    """
    # JNI uses a 1,900-byte buffer; refuse a full or truncated buffer.
    if len(summary.encode("utf-8")) >= 1899 or not re.fullmatch(r"id=[1-9][0-9]{0,18} ms .+", summary):
        raise InvalidReport("missing native render observation")
    result = {}
    for key, pattern, names in (
        ("fast_film", r"exp([0-9]+)/dev([0-9]+)/grain([0-9]+)", ("fastExpose", "fastDevelop", "fastGrain")),
        ("gpu_film", r"ok([0-9]+)/calls([0-9]+)/first:[^ ]+", ("gpuFilmOK", "gpuFilmCalls")),
        ("gpu_halation", r"[^ ]+/calls([0-9]+)/eng([0-9]+)/[^ ]+", ("gpuHaloCalls", "gpuHaloOK")),
        ("gpu_dir", r"[^ ]+/calls([0-9]+)/eng([0-9]+)/[^ ]+", ("gpuDirCalls", "gpuDirOK")),
        ("gpu_submits", r"([0-9]+)", ("gpuSubmits",)),
        ("gpu_fft", r"calls([0-9]+)/[^ ]+", ("gpuFftCalls",)),
        ("gpu_scan", r"calls([0-9]+)/[^ ]+", ("gpuScanCalls",)),
    ):
        prefix = key + "="
        entries = [word[len(prefix):] for word in summary.split() if word.startswith(prefix)]
        if not entries:
            continue
        match = re.fullmatch(pattern, entries[0])
        if len(entries) != 1 or not match:
            raise InvalidReport("malformed or duplicate native counter")
        for name, value in zip(names, match.groups(), strict=True):
            count = number(value)
            if count > 0xffffffff:
                raise InvalidReport("native counter exceeds range")
            result[name] = count
    for tag in ("gpuFilm", "gpuHalo", "gpuDir"):
        if result.get(tag + "OK", 0) > result.get(tag + "Calls", 0):
            raise InvalidReport("success count exceeds attempts")
    if not result:
        raise InvalidReport("no native backend counters recorded")
    return result


def check(text: str, size: str, fmt: str, profile: str, run: int | None = None, *,
          selected_edge: int = 0, renderer: str = "fast", noise: str = "fast",
          routes: bool = False) -> dict[str, int]:
    if selected_edge != 0 and not 256 <= selected_edge <= 16384:
        raise InvalidReport("requested edge outside app limits")
    if renderer not in ("fast", "exact") or noise not in ("fast", "exact"):
        raise InvalidReport("unknown processing request")
    stages = {} if routes else None
    runs = records(text, stages)
    if run is None:
        run = next(reversed(runs))
    if run not in runs:
        raise InvalidReport("run not present in latest session")
    start, look, trace = runs[run]
    if start.get("format") != fmt or start.get("contract") != CONTRACT[fmt]:
        raise InvalidReport("different output format")
    if trace.get("success") != "true":
        raise InvalidReport("export unsuccessful")
    if trace.get("route") != "RENDER" or trace.get("joined") != "false":
        raise InvalidReport("not a fresh independent full render")
    if trace.get("render") != size or look.get("longEdge") != str(selected_edge):
        raise InvalidReport("different actual render size or requested long edge")
    film, paper, boost = PROFILES[profile]
    expected = dict(film=film, print=paper, boostEv=boost, halation="true",
                    antihalation="profile", headroomEv="4.0", formatMm="35.0",
                    fastNoise=str(noise == "fast").lower(),
                    fastRender=str(renderer == "fast").lower(), gpuExport="true",
                    scanFilm="false", edr="true", di="false")
    if any(look.get(k) != value for k, value in expected.items()):
        raise InvalidReport("profile or requested parameters missing or different")
    timings = {k: number(trace.get(k, "")) for k in (*BEFORE, *AFTER, "toGallery", "total")}
    commit = sum(timings[k] for k in BEFORE)
    if not all(timings[k] > 0 for k in ("decode", "simulate", "encodePublish")):
        raise InvalidReport("missing decode, simulation or publication work")
    if commit != timings["toGallery"] or commit + sum(timings[k] for k in AFTER) != timings["total"]:
        raise InvalidReport("timings do not reconcile with commit and total")
    result = dict(run=run, **timings)
    if selected_edge:
        # Never infer the written dimensions from this preference.
        result["requestedEdge"] = selected_edge
    if stages is not None:
        result.update(counters(stages.get(run, "")))
    return result


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("report", type=Path)
    ap.add_argument("--size", required=True, help="expected rendered pixels e.g. 6000x4000")
    ap.add_argument("--look", choices=PROFILES, default="default")
    ap.add_argument("--format", choices=CONTRACT, default="PNG")
    ap.add_argument("--selected-edge", type=int, default=0,
                    help="match the requested post-render limit; zero means full resolution")
    ap.add_argument("--renderer", choices=("fast", "exact"), default="fast")
    ap.add_argument("--noise", choices=("fast", "exact"), default="fast")
    ap.add_argument("--routes", action="store_true",
                    help="also require native counters from this same editor command")
    ap.add_argument("--run", type=int, help="within the last app process (default: latest export)")
    args = ap.parse_args(argv)
    if not re.fullmatch(r"[1-9][0-9]{0,4}x[1-9][0-9]{0,4}", args.size):
        ap.error("size must be WIDTHxHEIGHT")
    try:
        with args.report.open("rb") as stream:
            data = stream.read(MAX_BYTES + 1)
        if len(data) > MAX_BYTES:
            raise InvalidReport("report larger than app limit")
        t = check(data.decode("utf-8"), args.size, args.format, args.look, args.run,
                  selected_edge=args.selected_edge, renderer=args.renderer, noise=args.noise,
                  routes=args.routes)
    except (OSError, UnicodeError):
        print("INVALID: cannot read local UTF-8 report", file=sys.stderr)
        return 2
    except InvalidReport as e:
        print(f"INVALID: {e}", file=sys.stderr)
        return 2
    missed = t["toGallery"] > MAX_MS
    status = "mixed-stage counters only" if args.routes else "GPU unverified"
    print(("OVER" if missed else "WITHIN") + f" 15000 ms (one editor observation; {status})")
    if args.selected_edge:
        print("Post-render limit only; inspect the written dimensions separately.")
    print(" ".join(f"{k}={v}" for k, v in t.items()))
    return int(missed)


if __name__ == "__main__":
    sys.exit(main())
