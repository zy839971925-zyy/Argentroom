#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Test paper-base and peak-density hypotheses on a local Kodak E-4020 document.

No source vectors, densitometer worksheet or edited profiles are output.
This is not an instrument certification or a paper white correction.
"""
from __future__ import annotations

import argparse
import csv
import hashlib
import json
from pathlib import Path

import numpy as np
from scipy.optimize import least_squares

import film_matrix as fm
from status_a_focus import flatten, instrument, read_weights

PUBLICATION = "413a7b3ab59bc58b9ec77c4838f8fcb897c4f3e0e666d532338bec1f70c4ff25"
SOURCE = "kodak_ultra_endura"
SCALE = .5
GAINS = np.array([1., 1.08, .96])


def digitise(path):
    fm.require(path.stat().st_size == 171638 and hashlib.sha256(path.read_bytes()).hexdigest() == PUBLICATION,
               "Expected Kodak E-4020, September 2008, vector PDF")
    import pymupdf
    with pymupdf.open(path) as doc:
        lines = doc[6].get_drawings()
        left, right = (lines[k]["items"][0][1].x for k in (6, 9))
        top, bottom = (lines[k]["items"][0][1].y for k in (2, 5))
        fm.require(abs((right-left) - 185.206) < .05 and abs((bottom-top) - 183.913) < .05, "Wrong frame")
        # Page 7: label order at the right edge is G, R, B from the top.
        traces = [flatten(lines[k]["items"]) for k in (10, 11, 12)]
        x = np.linspace(max(r[0][0] for r in traces), min(r[0][-1] for r in traces), 201)
        y = np.column_stack([np.interp(x, *r) for r in traces])
        fm.require(y[-1, 1] < y[-1, 0] < y[-1, 2], "Wrong channel order")
        return (x - right) * 3 / (right - left), (bottom - y) * 3 / (bottom - top)


def staircase(x):
    # Non-overlapping exposure bands. Neither adjacent samples nor alternating
    # bands of the same manufacturer's curve are independent validation rolls.
    return np.floor((x+3.) * 10).astype(int) % 2 == 0


def fit(x, y, read, optimise_gains):
    fm.require(x.ndim == 1 and y.shape == (len(x), 3) and np.isfinite(y).all()
               and np.all(np.diff(x) > 0), "Invalid observations")
    train = staircase(x)
    fm.require(min(train.sum(), (~train).sum()) >= 30, "Insufficient split")

    def objective(z):
        g = z[1:] if optimise_gains else np.ones(3)
        return (read(x[train], z[0], g) - y[train]).ravel()

    dim = 3 if optimise_gains else 0
    result = least_squares(objective, np.r_[-1.35, np.ones(dim)],
                           bounds=(np.r_[-1.5, np.full(dim, .75)], np.r_[-1.15, np.full(dim, 1.25)]))
    fm.require(result.success and not result.active_mask.any(), "Unresolved fit or reached constraint")
    return result.x


def audit(curve, weights):
    x, y = curve
    profile = json.loads((fm.ASSETS / "profiles" / (SOURCE + ".json")).read_text(encoding="utf-8"))
    fm.require(profile["info"]["support"] == "paper" and profile["info"]["densitometer"] == "status_A",
               "Not a Status A paper")
    d = profile["data"]
    train = staircase(x)
    for case in ("source", "lower-base", "peak-fit", "rounded", "lumen"):
        base = 1. if case == "source" else SCALE
        view = dict(d, base_density=[None if v is None else v * base for v in d["base_density"]])
        if case == "rounded":
            view["density_curves"] = (np.asarray(d["density_curves"]) * GAINS).tolist()
        if case == "lumen":
            # Evaluate the actual installed paper, not an optimistic refit
            # to the plotted samples or to the original unprojected curve.
            filename = fm.ASSETS / "profiles/lab_lumen_40.json"
            actual = json.loads(filename.read_text(encoding="utf-8"))
            trial = actual["data"]
            fm.require(actual["info"]["stock"] == "lab_lumen_40" and
                       trial["channel_density"] == d["channel_density"] and
                       trial["log_exposure"] == d["log_exposure"] and
                       trial["base_density"] == view["base_density"] and
                       np.min(np.diff(np.asarray(trial["density_curves"]), axis=0)) >= 0.,
                       "Revisit installed paper model")
            view = trial
        axis, coverage, read = instrument(view, weights, paper=True)

        def sample(exposure, origin, gains):
            # Scale concentration, not incident light or a scanned RGB value.
            t = exposure - origin
            fm.require(min(t) >= min(axis) and max(t) <= max(axis), "Uncovered exposure")
            return read(np.repeat(t[:, None], 3, axis=1), gains)

        coeff = fit(x, y, sample, case == "peak-fit")
        gain = coeff[1:] if len(coeff) > 1 else np.ones(3)
        pred = sample(x, coeff[0], gain)
        residual = pred - y

        def rms(mask):
            return round(float(np.sqrt(np.mean(residual[mask]**2))), 6)

        row = dict(model=case, base=base, train_n=int(train.sum()), held_n=int((~train).sum()),
                   origin=round(float(coeff[0]), 6), min_coverage=round(float(min(coverage)), 7),
                   train_rms=rms(train), held_rms=rms(~train), rms=rms(slice(None)),
                   peak=round(float(np.abs(residual).max()), 6))
        for i, component in enumerate("CMY"):
            row[component] = round(float(GAINS[i] if case in ("rounded", "lumen") else gain[i]), 6)
        for label, mask in (("toe", x < -2.5), ("end", x > -.35)):
            for i, channel in enumerate("RGB"):
                row[label + "_delta_" + channel] = round(float(np.median(residual[mask, i])), 6)
        yield row


if __name__ == "__main__":
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("pdf", type=Path)
    ap.add_argument("instrument", type=Path)
    ap.add_argument("out", type=Path)
    args = ap.parse_args()
    rows = list(audit(digitise(args.pdf), read_weights(args.instrument)))
    with args.out.open("x", encoding="utf-8", newline="") as stream:
        dw = csv.DictWriter(stream, fieldnames=list(rows[0]), lineterminator="\n")
        dw.writeheader()
        dw.writerows(rows)
    print("Paper only. Historical instrument approximation, not a matched print.")
