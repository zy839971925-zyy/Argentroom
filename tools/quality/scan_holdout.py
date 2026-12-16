#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Do missing blue-end optical density samples explain yellow greens?

Ablate only known values in PRIVATE copies of the assets. Measure both the
held-out error and the sensitivity of stocks whose true data is absent.
No extrapolated data enter the application or this repository.
"""
from __future__ import annotations

import argparse
import csv
from dataclasses import dataclass
import json
import math
from pathlib import Path
import shutil
import tempfile

import colour
import numpy as np

import film_matrix as fm
import spectral_audit as audit


@dataclass(frozen=True)
class Gap:
    name: str
    positive: bool
    first_nm: int
    # -1 means base, 0..2 identify the dye density columns.
    columns: tuple[int, ...]

    @property
    def index(self):
        return (self.first_nm - 380) // 5


GAPS = (
    Gap("slide_dyes", True, 425, (0, 1, 2)),
    Gap("negative_base", False, 440, (-1,)),
    Gap("negative_cyan", False, 430, (0,)),
)
START = 5   # 405 nm; no claim about the 380..400 nm tail.
HOLD = ("reference", "missing", "constant", "taper")
UNKNOWN = ("reference", "constant", "taper")


def read(data, column, row):
    return data["base_density"][row] if column < 0 else data["channel_density"][row][column]


def assign(data, column, row, value):
    if column < 0:
        data["base_density"][row] = value
    else:
        data["channel_density"][row][column] = value


def status(data, gap):
    """No unmodelled second gap in the test interval or anchor points."""
    fm.require(data["wavelengths"] == list(range(380, 781, 5)), "Unexpected grid")
    visible = []
    for i in range(START, gap.index + 3):
        for j in (-1, 0, 1, 2):
            v = read(data, j, i)
            if i < gap.index and j in gap.columns:
                visible.append(v is not None)
            elif v is None:
                return None
    if all(visible):
        return "held_out"
    return None if any(visible) else "unknown"


def ablate(data, gap, kind, mode):
    """Build a sensitivity probe, NOT a corrected profile.

    All masked controls have identical support below 405 nm. The two
    continuations see no hidden samples. Keep the tested profile's
    filtration, exposure curve, speed and all other wavelengths fixed.
    """
    fm.require(status(data, gap) == kind and kind is not None, "Unsupported gap")
    fm.require(mode in (HOLD if kind == "held_out" else UNKNOWN), "Invalid leg")
    k = gap.index
    for j in gap.columns:
        if kind == "held_out":
            for i in range(START):
                assign(data, j, i, None)
        if mode == "reference":
            continue
        a, b = read(data, j, k), read(data, j, k + 2)
        for i in range(START, k):
            if mode == "missing":
                value = None
            elif mode == "constant":
                value = a
            else:
                # Bounded local continuation, slope halves over 10 nm.
                value = a + (a-b) * (1 - 2 ** (-(k-i)/2)) / math.log(2)
            assign(data, j, i, value)


def measure(ids, baseline, value):
    a, b = audit.lab(baseline), audit.lab(value)
    de = colour.delta_E(a, b, method="CIE 2000")
    g = np.array([role == "green" for _, _, role in ids])
    grey = np.array([role == "grey" for _, _, role in ids])
    green = audit.angular_shift(b[g], a[g])
    dy = b[grey, 2] - a[grey, 2]
    return dict(patches=len(ids), median_de00=np.median(de), p95_de00=np.quantile(de, .95),
                max_de00=np.max(de), grey_db_median=np.median(dy), grey_db_abs_max=np.max(abs(dy)),
                green_n=np.count_nonzero(np.isfinite(green)), green_dh_deg=audit.median(green),
                green_abs_dh_deg=audit.median(abs(green)),
                clip_disagree=np.count_nonzero(audit.clipped(baseline) ^ audit.clipped(value)))


def evaluate(work, binary, gap, kind, cases, patches, ids, root):
    controls = [k for k in cases if k[1] == kind]
    if not controls:
        return []
    requests = [(film, paper, direct, "cat16_oklch") for (film, paper, direct, _), _, _ in controls]
    legs = {}
    for mode in (HOLD if kind == "held_out" else UNKNOWN):
        trial = work / "private" / mode
        shutil.copytree(root, trial)
        try:
            for (film, _, _, _), _, blob in controls:
                document = json.loads(blob)
                ablate(document["data"], gap, kind, mode)
                dst = trial / "profiles" / (film + ".json")
                dst.write_text(json.dumps(document, allow_nan=False), encoding="utf-8")
            legs[mode] = list(audit.native(binary, patches, requests, len(ids), assets=trial))
        finally:
            shutil.rmtree(trial)
    rows = []
    for k, (film, paper, direct, _) in enumerate(requests):
        for mode in legs:
            if mode != "reference":
                rows.append(dict(study=kind, gap=gap.name, film=film, paper=paper if not direct else "",
                                 candidate=mode, **measure(ids, legs["reference"][k], legs[mode][k])))
    return rows


def originals():
    """The legacy colour_reversal UI group includes two silver slides.
    Select by actual channel model and omit every Lab-derived stock.
    """
    inventory, _, routes = fm.routes()
    return [r for r in routes if inventory[r[0]]["channelModel"] == "color"
            and not inventory[r[0]].get("experimental", False)]


def run(binary, work, output):
    ids, raw, _ = audit.fixture()
    patches = work / "patches.txt"
    audit.write_input(patches, raw)
    routes = originals()
    rows = []
    for gap in GAPS:
        cases = []
        for route in routes:
            film, _, direct, _ = route
            if direct != gap.positive:
                continue
            blob = (fm.ASSETS / "profiles" / (film + ".json")).read_bytes()
            condition = status(json.loads(blob)["data"], gap)
            if condition:
                cases.append((route, condition, blob))
        for kind in ("held_out", "unknown"):
            report = evaluate(work, binary, gap, kind, cases, patches, ids, fm.ASSETS)
            rows.extend(report)
            for leg in ("missing", "constant", "taper"):
                a = [v["p95_de00"] for v in report if v["candidate"] == leg]
                if a:
                    print(gap.name, kind, leg, len(a), "p95 ΔE00 median/max",
                          f"{np.median(a):.4f} {max(a):.4f}", flush=True)
    output.parent.mkdir(parents=True, exist_ok=True)
    with output.open("w", encoding="utf-8", newline="") as stream:
        writer = csv.DictWriter(stream, rows[0], lineterminator="\n")
        writer.writeheader()
        for row in rows:
            writer.writerow({k: f"{v:.8g}" if isinstance(v, (float, np.floating)) else v
                             for k,v in row.items()})


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("csv", type=Path)
    parser.add_argument("--probe", required=True, type=Path)
    args = parser.parse_args()
    with tempfile.TemporaryDirectory() as d:
        run(args.probe.resolve(), Path(d), args.csv)
