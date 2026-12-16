#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Independent D50 reflectance envelope test, not calibration or a film/print pair.

Requires local Kodak Q-60R2 batch references. Only summary counts leave
the calculation; do not distribute the targets with this repository.
"""
from __future__ import annotations

import argparse
import csv
import json
from pathlib import Path

import numpy as np

import film_matrix as fm
from scan_support import Scan
from transparency_envelope import checked_targets, enclosure


FILES = tuple("R2" + lot + ".Q60" for lot in (
    "200305", "200308", "200309", "200310", "200312",
    "200401", "200402", "200404", "200406", "200409", "200412",
    "200502", "200503", "200504", "200505",
))
DIGEST = "260bb1879e4acbb8333c9720c86c7d140efa3c0a18e3fb9c75f8f9330d688e07"
STOCKS = ("kodak_endura_premier", "kodak_portra_endura", "kodak_supra_endura", "kodak_ultra_endura",
          "lab_lumen_40")


def paper(path):
    model = Scan.load(path)
    info = model.info
    fm.require((info["support"], info["stage"], info["channel_model"], info["viewing_illuminant"])
               == ("paper", "printing", "color", "D50"), "This fixture needs a colour D50 print")
    curves = np.asarray(json.loads(path.read_text(encoding="utf-8"))["data"]["density_curves"],
                        np.float32).astype(float)
    fm.require(curves.shape == (256, 3) and np.isfinite(curves).all(), "Unexpected H&D shape")
    # printing.cpp::print_develop uses raw densities, unlike film development.
    # Keep the slightly negative toe. Independent channels over-admit colours.
    return model, np.stack((curves.min(axis=0), curves.max(axis=0)))


def run(folder, depth):
    values = checked_targets(folder, FILES, DIGEST, {"R2": 15}, "IT8.7/2")["R2"]
    rows = []
    for stock in STOCKS:
        model, domain = paper(fm.ASSETS / "profiles" / (stock + ".json"))
        for row in enclosure(model, domain, "R2", values, depth):
            row["paper"] = row.pop("film")
            rows.append(row)
            print(stock, row["relative"], row["margin"], "excluded:", row["all_outside"],
                  "of", row["all_n"], "greens:", row["green_outside"], "of", row["green_n"],
                  flush=True)
    return rows


if __name__ == "__main__":
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("folder", type=Path)
    ap.add_argument("report", type=Path)
    ap.add_argument("--depth", type=int, choices=range(6), default=5)
    args = ap.parse_args()
    fm.require(args.report.suffix == ".csv" and not args.report.exists(), "Use a new .csv report path")
    reports = run(args.folder, args.depth)
    with args.report.open("x", encoding="utf-8", newline="") as fh:
        out = csv.DictWriter(fh, fieldnames=["paper", *(k for k in reports[0] if k != "paper")],
                             lineterminator="\n")
        out.writeheader()
        out.writerows(reports)
