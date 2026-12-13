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
                    r"(process start|export start|export look|export timeline ms) (.*)$")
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


def records(text: str) -> dict[int, tuple[dict, dict, dict]]:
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
    start = look = None
    result = {}
    for origin, tag, tail in parsed[first + 1:]:
        if origin != pid:
            raise InvalidReport("mixed processes in latest event session")
        if tag == "export start" and start is None:
            start = fields(tail)
        elif tag == "export look" and start is not None and look is None:
            look = fields(tail)
        elif tag == "export timeline ms" and start is not None and look is not None:
            timeline = fields(tail)
            run = number(timeline.get("run", ""))
            if not run or run in result:
                raise InvalidReport("duplicate or invalid run id")
            result[run] = start, look, timeline
            start = look = None
        else:
            raise InvalidReport("incomplete or interleaved exports")
    if start is not None or not result:
        raise InvalidReport("no complete latest export; wait for completion before capturing")
    return result


def check(text: str, size: str, fmt: str, profile: str, run: int | None = None) -> dict[str, int]:
    runs = records(text)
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
    if trace.get("render") != size or look.get("longEdge") != "0":
        raise InvalidReport("different render size or scaled export")
    film, paper, boost = PROFILES[profile]
    expected = dict(film=film, print=paper, boostEv=boost, halation="true",
                    antihalation="profile", headroomEv="4.0", formatMm="35.0",
                    fastNoise="true", fastRender="true", gpuExport="true",
                    scanFilm="false", edr="true", di="false")
    if any(look.get(k) != value for k, value in expected.items()):
        raise InvalidReport("profile or requested parameters missing or different")
    timings = {k: number(trace.get(k, "")) for k in (*BEFORE, *AFTER, "toGallery", "total")}
    commit = sum(timings[k] for k in BEFORE)
    if not all(timings[k] > 0 for k in ("decode", "simulate", "encodePublish")):
        raise InvalidReport("missing decode, simulation or publication work")
    if commit != timings["toGallery"] or commit + sum(timings[k] for k in AFTER) != timings["total"]:
        raise InvalidReport("timings do not reconcile with commit and total")
    return dict(run=run, **timings)


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("report", type=Path)
    ap.add_argument("--size", required=True, help="expected rendered pixels e.g. 6000x4000")
    ap.add_argument("--look", choices=PROFILES, default="default")
    ap.add_argument("--format", choices=CONTRACT, default="PNG")
    ap.add_argument("--run", type=int, help="within the last app process (default: latest export)")
    args = ap.parse_args(argv)
    if not re.fullmatch(r"[1-9][0-9]{0,4}x[1-9][0-9]{0,4}", args.size):
        ap.error("size must be WIDTHxHEIGHT")
    try:
        with args.report.open("rb") as stream:
            data = stream.read(MAX_BYTES + 1)
        if len(data) > MAX_BYTES:
            raise InvalidReport("report larger than app limit")
        t = check(data.decode("utf-8"), args.size, args.format, args.look, args.run)
    except (OSError, UnicodeError):
        print("INVALID: cannot read local UTF-8 report", file=sys.stderr)
        return 2
    except InvalidReport as e:
        print(f"INVALID: {e}", file=sys.stderr)
        return 2
    missed = t["toGallery"] > MAX_MS
    print(("OVER" if missed else "WITHIN") + " 15000 ms (one editor observation; GPU unverified)")
    print(" ".join(f"{k}={v}" for k, v in t.items()))
    return int(missed)


if __name__ == "__main__":
    sys.exit(main())
