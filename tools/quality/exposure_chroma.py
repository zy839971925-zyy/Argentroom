#!/usr/bin/env python3
"""How much does a change in scene light move green, yellow and skin? GPL-3.0-only.

Exact synthetic exposures, no automatic metering, gamut-changing source clip,
noise or optical effects. ±1 is twice / half the incoming linear radiance,
not a change to print exposure or to a display brightness control.
"""
from __future__ import annotations

import argparse
from pathlib import Path
import tempfile

import numpy as np

import colour_intents as ci
import film_matrix as fm
import spectral_audit as a

THIRDS = (-6, -3, -2, -1, 0, 1, 2, 3, 6)
BASE = THIRDS.index(0)


def ladder(raw):
    fm.require(raw.ndim == 2 and raw.shape[1] == 3 and np.isfinite(raw).all() and
               raw.min() >= 0 and 1 <= len(raw) <= 4096 // (len(THIRDS) + 1), "Invalid stimulus")
    # Same zero-stop row once more, reversed, so an inadvertent spatial operator
    # (e.g. sharpening) or geometry-dependent stage cannot silently skew the result.
    exposures = np.stack([raw * np.exp2(x / 3) for x in THIRDS])
    return np.vstack((exposures.reshape(-1, 3), raw[::-1])).astype(np.float32)


def compare(ids, source, output):
    n = len(ids)
    fm.require(source.shape == (n, 3) and output.shape == ((len(THIRDS) + 1) * n, 3)
               and np.isfinite(source).all() and np.isfinite(output).all(), "Invalid output")
    rendered = output[:-n].reshape(len(THIRDS), n, 3)
    residual = float(np.max(np.abs(rendered[BASE] - output[-n:][::-1])))
    fm.require(residual < 1e-5, f"Stimulus depends on chart position: {residual}")
    lab = a.lab(rendered)
    gray = ids.index(("linear", "grey_0.18", "grey"))
    high = ids.index(("linear", "grey_0.90", "grey"))
    low = ids.index(("linear", "grey_0.60", "grey"))
    # Compare the same specimen with itself. Fix the mask across the entire
    # ±1 stop interval separately from a less restrictive per-step comparison.
    shift = a.angular_shift(lab, lab[BASE])
    anchor = a.angular_shift(lab[BASE], a.lab(source))
    valid = ~a.clipped(rendered) & np.isfinite(shift)
    common = valid[1:-1].all(axis=0)
    rows = []
    for index, third in enumerate(THIRDS):
        dl, da, db = lab[index, gray] - lab[BASE, gray]
        row = dict(thirds=third, position_peak=residual,
                   gray_dL=float(dl), gray_da=float(da), gray_db=float(db),
                   upper_gap=float(lab[index, high, 0] - lab[index, low, 0]))
        for group in ("green", "yellow", "skin"):
            mask = np.array([key[2] == group for key in ids], dtype=bool)
            use = mask & valid[index] & valid[BASE]
            strict = use & common
            row[group + "_total"] = int(mask.sum())
            row[group + "_limits"] = int((mask & a.clipped(rendered[index])).sum())
            row[group + "_pair"] = int(use.sum())
            row[group + "_pair_h"] = a.median(shift[index, use])
            row[group + "_common"] = int(strict.sum())
            row[group + "_h"] = a.median(shift[index, strict])
            row[group + "_absolute_h"] = a.median(np.abs(shift[index, strict]))
            baseline = strict & np.isfinite(anchor) & ~a.clipped(source)
            row[group + "_anchor_n"] = int(baseline.sum())
            row[group + "_anchor"] = a.median(anchor[baseline])
        rows.append(row)
    return rows


def run(binary, scratch, subset=None):
    ids, raw, source = a.fixture()
    chart = ladder(raw)
    path = scratch / "lighting.txt"
    a.write_input(path, chart)
    films, _, tiles = fm.routes()
    routes = [r for r in tiles if films[r[0]]["channelModel"] == "color"]
    if subset is not None:
        fm.require(set(subset) <= {r[0] for r in routes}, "Expected a known colour film")
        routes = [r for r in routes if r[0] in subset]
    rows = []
    for film, paper, direct, _ in routes:
        methods = [(name, edr, ("edr_" if edr else "") + op)
                   for name, op in ci.OPTIONS.items() for edr in ([0] if direct else [0, 1])]
        requests = [(film, paper, direct, op) for _, _, op in methods]
        outputs = a.native(binary, path, requests, len(chart))
        for (name, edr, _), output in zip(methods, outputs, strict=True):
            for result in compare(ids, source, output):
                rows.append(dict(film=film, medium="direct" if direct else paper,
                                 intent=name, edr_requested=edr, **result))
        print(film, len(rows), flush=True)
    return rows


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("csv", type=Path)
    cli.add_argument("--probe", type=Path)
    cli.add_argument("--jobs", type=int, default=1)
    cli.add_argument("--film", action="append")
    args = cli.parse_args()
    with tempfile.TemporaryDirectory() as area:
        work = Path(area)
        probe = args.probe or fm.compile_probe(work, args.jobs, True, "spectral_probe")
        ci.write_rows(args.csv, run(probe, work, args.film))
