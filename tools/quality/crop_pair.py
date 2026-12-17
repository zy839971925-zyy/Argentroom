#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""ABBA row-window CPU probe. Uses one known CC0 source, no Android or disk timings."""

import argparse
import hashlib
import json
import os
from pathlib import Path
from statistics import mean
import subprocess
import tempfile

import colour
import numpy as np

from film_matrix import ASSETS, require
from photo_pair import decode
from spectral_audit import lab

INPUT_WIDTH, INPUT_HEIGHT = 5856, 3909
CROPS = {"rows-16x9": (5856, 3294), "rect-4x3": (4800, 3600)}


def checksum(path):
    with path.open("rb") as stream:
        h = hashlib.sha256()
        for chunk in iter(lambda: stream.read(2**20), b""):
            h.update(chunk)
        return h.hexdigest()


def leg(binary, tag, source, frame, crop):
    width, height = CROPS[crop]
    args = [binary, ASSETS, INPUT_WIDTH, INPUT_HEIGHT, 1, "cinestill_800t", "kodak_2383", 0, "classic",
            "fast", "grain", 2, 2, frame, crop]
    env = dict(os.environ, SPK_NUM_THREADS="2", OPENBLAS_NUM_THREADS="1", OMP_NUM_THREADS="1")
    result = subprocess.run(list(map(str, args)), input=source, capture_output=True, env=env)
    require(result.returncode == 0, str(result.stderr[-512:]))
    window = f"window W={width} H={height} shared={int(tag == 'after')}"
    require(result.stderr.decode().splitlines() == [window, window], "Unexpected dimensions, route or warning")
    rows = [json.loads(s) for s in result.stdout.splitlines()]
    require(len(rows) == 2 and rows[0]["hash"] == rows[1]["hash"], "Nonrepeatable passes")
    for i, sample in enumerate(rows):
        trace = sample["trace"]
        require(sample["pass"] == i and sample["bands"] > 1 and trace["status_code"] == 0 and
                trace["native_outcome"] == "ok" and trace["gpu_submissions"] == 0, "Expected banded CPU")
    require(frame.stat().st_size == width * height * 12, "Incomplete frame")
    print(tag, "cold/warm (s)", [round(s["wall_s"], 3) for s in rows], flush=True)
    return dict(leg=tag, output=checksum(frame), passes=rows)


def compare(before, after, width, height):
    old, new = (np.memmap(path, np.float32, mode="r", shape=(height, width, 3)) for path in (before, after))
    diff = dict(pixels=width * height, changed=0, changed_u8=0, max_abs=0., max_de00=0., max_u8=0,
                above_1=0, above_2=0, above_5=0)
    for y in range(0, height, 40):
        a, b = old[y:y + 40], new[y:y + 40]
        require(np.isfinite(a).all() and np.isfinite(b).all(), "Invalid sRGB")
        changed = np.any(a != b, axis=2)
        if not changed.any():
            continue
        a, b = a[changed], b[changed]
        diff["changed"] += len(a)
        diff["max_abs"] = max(diff["max_abs"], float(np.max(np.abs(a - b))))
        x, z = (np.floor(np.clip(p, 0., 1.) * 255 + .5) for p in (a, b))
        diff["changed_u8"] += int(np.any(x != z, axis=1).sum())
        diff["max_u8"] = max(diff["max_u8"], int(np.max(np.abs(x - z))))
        de = colour.delta_E(lab(a), lab(b), method="CIE 2000")
        require(np.isfinite(de).all(), "Invalid colour difference")
        diff["max_de00"] = max(diff["max_de00"], float(np.max(de)))
        for level in (1, 2, 5):
            diff[f"above_{level}"] += int((de > level).sum())
    return diff


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path)
    parser.add_argument("--crop", choices=CROPS, default="rows-16x9")
    parser.add_argument("--photo", type=Path, required=True, help="Original, unchanged Oia JPEG")
    for flag in ("--before", "--after"):
        parser.add_argument(flag, type=Path, required=True, help="CPU photo_pair built with the requested crop support")
    args = parser.parse_args()
    name, source, rgba = decode(args.photo)
    require(name == "oia", "Use the Oia reference")
    programs = dict(before=args.before.resolve(strict=True), after=args.after.resolve(strict=True))
    binaries = {tag: checksum(path) for tag, path in programs.items()}
    require(binaries["before"] != binaries["after"], "Same binary twice")
    samples, hashes = [], {}
    args.output.mkdir(parents=True)
    # The decoded helper's ordinary display reduction is NOT used here.
    source["box"] = 1
    for i, order in enumerate([("before", "after"), ("after", "before")]):
        with tempfile.TemporaryDirectory(dir=args.output) as scratch:
            frames = {k: Path(scratch) / (k + ".f32") for k in order}
            for tag in order:
                rec = leg(programs[tag], tag, rgba, frames[tag], args.crop)
                require(hashes.setdefault(tag, rec["output"]) == rec["output"], "Cold render changed")
                samples.append(rec)
            stats = compare(frames["before"], frames["after"], *CROPS[args.crop])
            if i:
                require(stats == first, "Changing pixel differences across orders")
            else:
                first = stats
    summary = {}
    for metric in ("wall_s", "cpu_s", "rss_mib"):
        for p, state in enumerate(("cold", "warm")):
            row = {}
            for tag in programs:
                vals = [leg["passes"][p][metric] for leg in samples if leg["leg"] == tag]
                row[tag] = None if None in vals else mean(vals)
            summary[state + "_" + metric] = row
    report = dict(source=source, crop=args.crop, output_size=CROPS[args.crop], binaries=binaries, summary=summary,
                  differences=stats, samples=samples)
    (args.output / "result.json").write_text(json.dumps(report, indent=2, allow_nan=False) + "\n", encoding="utf-8")
    print(summary, stats)
    require(stats["max_u8"] <= 1 and stats["max_de00"] < .01 and stats["max_abs"] < 5e-5,
            "Outside crop parity guard; inspect result.json")


if __name__ == "__main__":
    main()
