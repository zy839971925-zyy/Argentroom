#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Separate print and negative H&D reversals using a fixed native probe.

Temporary copies only. Does NOT fix assets in place or propose changing
the legacy stock. Applies only to ordinary, un-morphed print curves.
"""
from __future__ import annotations

import argparse
import json
from pathlib import Path
import shutil
import tempfile

import numpy as np
from scipy.optimize import isotonic_regression

import film_matrix as fm
import paper_lumen as panel
import spectral_audit as audit


FILMS = ("fujifilm_xtra_400", "kodak_portra_800_push2", "cinestill_800t", "kodak_portra_400")
PROTOCOL = ("original", "paper", "negative", "both")
# Defaults and semantics deliberately local to the historical trial. The
# independent optimiser must reproduce what is installed, not vice versa.
GAINS = np.asarray((1., 1.08, .96))


def project(x):
    fm.require(x.shape == (256, 3) and np.isfinite(x).all(), "Expected three complete layers")
    return np.column_stack([isotonic_regression(c).x for c in x.T])


def curve(source, stock, arm):
    fm.require(arm in PROTOCOL and stock in (*FILMS, *panel.PAPERS), "Unexpected paper intervention")
    parent, study = panel.PAPERS
    if stock == study:
        # Recreate the counterfactual from the unchanged donor. Keep the
        # experimental base, filter pack and EDR map IDENTICAL in all arms.
        rows = source[parent] * GAINS
        trial = project(rows)
        fm.require(np.max(np.abs(trial - source[study])) < 1e-12, "Not the tested print hypothesis")
    else:
        rows = source[stock]
    fit = arm == "both" or arm == ("paper" if stock in panel.PAPERS else "negative")
    return project(rows) if fit else rows


def describe(arm, req, rgb):
    stock, paper, direct, variant = req
    steps = panel.RAMP
    fm.require(len(rgb) == len(steps) and direct == 0, "Printing only")
    light = audit.lab(rgb)[:, 0]
    ix = int(np.diff(light).argmin())
    return dict(film=stock, paper=paper, projection=arm, path=variant,
                min_step=light[ix+1] - light[ix], ev_start=steps[ix], ev_end=steps[ix+1],
                mid=light[steps.index(0)], h5=light[steps.index(5)], h6=light[steps.index(6)],
                step56=light[steps.index(6)] - light[steps.index(5)])


def evaluate(probe, temp):
    source = fm.ASSETS
    assets = temp / "scratch"
    shutil.copytree(source, assets)
    files = {s: assets / f"profiles/{s}.json" for s in (*FILMS, *panel.PAPERS)}
    docs = {s: json.loads(p.read_bytes()) for s, p in files.items()}
    tables = {s: np.asarray(doc["data"]["density_curves"]) for s, doc in docs.items()}
    patch = temp / "grey"
    values = np.repeat((.18 * np.exp2(panel.RAMP))[:, None], 3, axis=1)
    audit.write_input(patch, values)
    calls = [(film, paper, 0, no + path)
             for film in FILMS for paper in panel.PAPERS
             for path in ("cat16_oklch", "edr_cat16_oklch") for no in ("", "nodir_")]
    results = []
    for arm in PROTOCOL:
        for key, path in files.items():
            doc = docs[key]
            doc["data"]["density_curves"] = curve(tables, key, arm).tolist()
            path.write_text(json.dumps(doc, allow_nan=False), encoding="utf-8")
        # One process per arm: no dependence on cached tables on disk or in memory.
        frames = list(audit.native(probe, patch, calls, len(values), assets=assets))
        fm.require(len(frames) == len(calls), "Incomplete series")
        block = [describe(arm, req, image) for req, image in zip(calls, frames)]
        print(arm, len(block), "minimum lightness step", min(r["min_step"] for r in block), flush=True)
        results.extend(block)
    return results


if __name__ == "__main__":
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("csv", type=Path)
    ap.add_argument("--probe", type=Path)
    args = ap.parse_args()
    fm.require(args.csv.suffix == ".csv" and not args.csv.exists(), "Use a new CSV file")
    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp)
        binary = args.probe or fm.compile_probe(root, 1, True, "spectral_probe")
        panel.export(args.csv, evaluate(binary, root))
