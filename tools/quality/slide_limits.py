#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Check every positive's equal-layer H&D sweep for non-passive densities.

A model check, not a test of a specific input photo. There is no EDR, colour
space, printer, adaptation matrix or scene RGB in this calculation.
"""
from __future__ import annotations
import argparse
import csv
import json
from pathlib import Path

import numpy as np

import film_matrix as fm
from scan_support import Scan


def stock_sweep(path, model):
    data = json.loads(path.read_text(encoding="utf-8"))["data"]
    exposure = np.array(data["log_exposure"], np.float32).astype(float)
    cmy = np.array(data["density_curves"], np.float32).astype(float)
    fm.require(exposure.shape == (256,) and cmy.shape == (256, 3) and
               np.isfinite(exposure).all() and np.isfinite(cmy).all() and
               np.all(np.diff(exposure) > 0), "Unexpected H&D data")
    # Same minimum subtraction as filming.cpp::develop; no DIR or grain.
    cmy = (cmy - cmy.min(axis=0)).astype(np.float32).astype(float)
    keep = model.valid
    density = cmy @ model.dye[keep].T + model.base[keep]
    flags = np.sum(density < -.0005, axis=1)
    crossing = np.flatnonzero(flags > 0)
    xyz, _ = model.xyz(cmy)
    return dict(stock=model.stock, profile_sha256=model.sha256,
                valid=int(keep.sum()), rows=len(cmy), above_rows=len(crossing),
                first_above_logH=f"{exposure[crossing[0]]:.6f}" if len(crossing) else "",
                last_logH=f"{exposure[-1]:.6f}", last_above=int(flags[-1]),
                worst_density=f"{density.min():.6f}", peak_y=f"{xyz[:, 1].max():.6f}")


def catalogue():
    rows = []
    for path in sorted((fm.ASSETS / "profiles").glob("*.json")):
        model = Scan.load(path)
        if model.info["type"] == "positive" and model.info["stage"] == "filming":
            rows.append(stock_sweep(path, model))
    fm.require(len(rows) > 0, "Missing positives")
    return rows


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("report", type=Path)
    args = parser.parse_args()
    fm.require(args.report.suffix == ".csv", "Choose a new report.csv")
    rows = catalogue()
    with args.report.open("x", encoding="utf-8", newline="") as f:
        writer = csv.DictWriter(f, fieldnames=list(rows[0]), lineterminator="\n")
        writer.writeheader()
        writer.writerows(rows)
    print(len(rows), "positive sweeps;", sum(r["last_above"] > 0 for r in rows),
          "with an endpoint warning")
