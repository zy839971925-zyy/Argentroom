#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Validate and summarize complete development proofs. No grades or stock rankings."""
from __future__ import annotations

import argparse
import csv
from pathlib import Path
from statistics import median

import film_matrix as fm
from film_matrix import require
from stock_report import finite, read

DATASETS = ("Morimoto-2021-leaves", "CIE2017")
DOSE = ("100", "75", "50", "off")
VIEWS = ("exact", "fast", "preview")
# This report accompanies these exact files; never pool a new reflectance
# set under an old label just because all rolls share a similar sample count.
SOURCE = {("Morimoto-2021-leaves", "D55"): (31, 0), ("Morimoto-2021-leaves", "T"): (28, 0),
          ("CIE2017", "D55"): (14, 1), ("CIE2017", "T"): (10, 0)}
PHOTO_GREEN = 130481
PHOTOS = ("cinestill_800t", "kodak_portra_400")


def routes():
    stocks, _, pairs = fm.routes()
    ledger = {r["id"]: r for r in read(fm.ROOT / "tools/lab/catalogue.csv")}
    return {film: (paper, ledger[film]["reference"]) for film, paper, direct, _ in pairs
            if not direct and stocks[film]["channelModel"] == "color"}


def interactions(rows, expected):
    results = {}
    for r in rows:
        d, f, lamp = r["dataset"], r["film"], r["lamp"]
        key = d, f
        require(d in DATASETS and f in expected and key not in results, f"Unexpected or duplicate {key}")
        other = "fujifilm_crystal_archive_typeii" if r["medium"] == "kodak_2383" else "kodak_2383"
        require((r["medium"], lamp) == expected[f] and r["alternate"] == other, f"Route mismatch {key}")
        finite(r["self_error"], 0, 1e-6)
        n, clipped = int(r["greens"]), int(r["source_clips"])
        common, dose = int(r["common"]), int(r["dose_common"])
        require(SOURCE.get((d, lamp)) == (n, clipped) and
                0 <= clipped <= n and min(common, dose) >= 3 and max(common, dose) <= n - clipped,
                f"Inconsistent or insufficient support {key}")
        for i in range(8):
            bound = max(common, dose) if i in (0, 2) else common
            require(0 <= int(r[f"clips_{i}"]) <= n - bound, f"Clip overlap {key}")
        for col in ("base_h", "input_dir", "input_print", "dir_print", "triple"):
            finite(r[col], -180, 180)
        for factor in ("input", "dir", "print"):
            for suffix, lim in (("_h", 180), ("_delta", 180), ("_dL", 100), ("_grey_db", 300)):
                finite(r[factor + suffix], -lim, lim)
        for pct in DOSE:
            finite(r[f"dir_{pct}_h"], -180, 180)
            finite(r[f"dir_{pct}_grey_b"], -150, 150)
            for view in VIEWS[1:]:
                finite(r[f"dir_{pct}_{view}"], 0, 200)
        results[key] = r
    require(set(results) == {(d, f) for d in DATASETS for f in expected}, "Incomplete stock or dataset")
    return [results[d, f] for d in DATASETS for f in sorted(expected)]


def photographs(rows, expected):
    results, mask = {}, {}
    for r in rows:
        f, p, sharp = key = (r["film"], r["dir_percent"], r["sharpening"])
        require(f in PHOTOS and p in DOSE and sharp in ("0", "1") and key not in results, f"Unexpected or duplicate photo {key}")
        require((r["intent"], r["paper"], r["box"]) == ("balanced", expected[f][0], "8"),
                f"Photo route mismatch {key}")
        n = int(r["source_green"])
        require(n == PHOTO_GREEN, f"Unexpected source population {key}")
        for v in VIEWS:
            k = v + "_green_"
            count, clips = int(r[k + "n"]), int(r[k + "clips"])
            require(0 <= clips <= n <= 500 * 281 and 3 <= count <= n - clips and
                    mask.setdefault((f, sharp), count) == count, f"Inconsistent photo mask {key}")
            hue = finite(r[k + "h"], -180, 180)
            magnitude = finite(r[k + "abs"], 0, 180)
            require(abs(hue) <= magnitude + 1e-5, f"Inconsistent hue {key}")
            finite(r[k + "c"], 0, 40)
            finite(r[k + "l"], -100, 100)
            if v != "exact":
                peak, over = finite(r[v + "_max_de00"], 0, 200), int(r[v + "_over1"])
                require(0 <= over <= 500 * 281 and (over > 0) == (peak > 1), f"Threshold mismatch {key}")
        results[key] = r
    require(len(results) == len(PHOTOS) * len(DOSE) * 2, "Incomplete photo series")
    return [results[f, p, sharp] for f in PHOTOS for sharp in ("1", "0") for p in DOSE]


def summarize(rows, photos):
    for d in DATASETS:
        subset = [r for r in rows if r["dataset"] == d]
        print(d, len(subset), "negatives")
        print("population / matched factorial / matched dose", *(
            sum(int(r[k]) for r in subset) for k in ("greens", "common", "dose_common")))
        for k in ("input_delta", "dir_delta", "print_delta", "dir_print", "triple"):
            shifts = [float(r[k]) for r in subset]
            print(k, "median, median magnitude, |shift|>2, >0",
                  median(shifts), median(map(abs, shifts)), sum(abs(x)>2 for x in shifts), sum(x>0 for x in shifts))
        base = [float(r["dir_100_h"]) for r in subset]
        for p in DOSE:
            values = [float(r[f"dir_{p}_h"]) for r in subset]
            closer = sum(abs(a) < abs(b) for a, b in zip(values, base))
            farther = sum(abs(a) > abs(b) for a, b in zip(values, base))
            print(p, "median magnitude of signed medians, closer, farther, peak Fast / Preview",
                  median(map(abs, values)), closer, farther, *(
                      max(float(r[f"dir_{p}_{v}"]) for r in subset) for v in VIEWS[1:]))
    for r in photos:
        print(r["film"], "scan gain", r["sharpening"], "DIR", r["dir_percent"], *(r[k] for k in
              ("exact_green_n", "exact_green_h", "exact_green_c", "exact_green_l",
               "fast_max_de00", "fast_over1", "preview_max_de00", "preview_over1")))
    print("Model changes only. Closer to source hue need not be closer to film.")


def save(path, rows):
    with path.open("x", encoding="utf-8", newline="") as fp:
        out = csv.DictWriter(fp, list(rows[0]), lineterminator="\n")
        out.writeheader()
        out.writerows(rows)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--inputs", type=Path, nargs="+", default=[fm.ROOT / "docs/data/green-interactions.csv"])
    parser.add_argument("--photos", type=Path, nargs="+", default=[fm.ROOT / "docs/data/development-photo.csv"])
    parser.add_argument("--publish", type=Path, help="Output directory (never overwrites existing files)")
    args = parser.parse_args()
    catalogue = routes()
    scans = interactions((r for p in args.inputs for r in read(p)), catalogue)
    photo = photographs((r for p in args.photos for r in read(p)), catalogue)
    summarize(scans, photo)
    if args.publish:
        a, b = (args.publish / f for f in ("green-interactions.csv", "development-photo.csv"))
        require(not a.exists() and not b.exists(), "Use an output directory without earlier reports")
        save(a, scans)
        save(b, photo)
