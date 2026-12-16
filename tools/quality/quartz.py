#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Fit the Quartz passive constraint independently and probe installed native stocks.

Usage: python tools/quality/quartz.py output.csv --probe /path/to/spectral_probe
See docs/SLIDE_TRANSMISSION.md. No reference data are fetched or required.
"""
from __future__ import annotations

import argparse
import csv
import json
from pathlib import Path
import tempfile

import colour
import numpy as np
from scipy.optimize import minimize

import film_matrix as fm
import spectral_audit as audit
from scan_support import Scan

ORIGINAL = "kodak_kodachrome_25"
TRIAL = "lab_quartz_25"


def profile(name):
    return fm.ASSETS / "profiles" / (name + ".json")


def fit():
    """The fit uses only the original profile, never a Q-60 target.

    Set aside a modest .005 D margin. Minimise the normalized residual
    concentration while limiting the relative change in both D50 X/Y
    and Z/Y ratios to 1% from the protected endpoint. These two limits
    are explicit artistic constraints, not Kodak measurements.
    """
    doc = json.loads(profile(ORIGINAL).read_text(encoding="utf-8"))
    data = doc["data"]
    model = Scan.load(profile(ORIGINAL))
    keep = model.valid
    dye, base, light = model.dye[keep], model.base[keep], model.table[keep]
    k = int(np.searchsorted(data["log_exposure"], .86))
    samples = np.array(data["density_curves"])
    anchor = samples[k] - samples.min(axis=0)
    fm.require(np.all(dye >= 0) and np.all(dye @ anchor > 0), "Signed or empty dye")
    margin, tolerance = .005, .01

    def chroma(q):
        xyz = 10. ** (-(base + dye @ q)) @ light
        return xyz[[0, 2]] / xyz[1]

    origin = chroma(anchor)

    def constraints(q):
        return np.r_[base + dye @ q - margin, tolerance - np.abs(1. - chroma(q) / origin)]

    seed = anchor * np.max(np.maximum(margin - base, 0) / (dye @ anchor))
    result = minimize(lambda q: np.sum((q / anchor)**2), seed,
                      bounds=list(zip(np.zeros(3), anchor)), method="SLSQP",
                      constraints=[dict(type="ineq", fun=constraints)],
                      options=dict(ftol=1e-12, maxiter=200))
    fm.require(result.success and constraints(result.x).min() > -1e-7, "No feasible local fit")
    return k, result.x, constraints


def verify():
    k, q, constraints = fit()
    options = json.loads(profile(TRIAL).read_text(encoding="utf-8"))["metadata"]["film_lab"]["constraints"]
    saved = np.array(options["floor_cmy"])
    fm.require(k == options["knot_index"] and options["floor_D"] == .005 and
               options["ratio_tolerance"] == .01 and np.max(abs(saved - q)) < 3e-6 and
               constraints(saved).min() >= -1e-7, "Review saved shoulder coefficients")
    print("Protected index:", k, "local fit:", np.round(q, 7))
    return q


def difference(y, x):
    return colour.delta_E(audit.lab(y), audit.lab(x), method="CIE 2000")


def probe(binary):
    ids, raw, _ = audit.fixture()
    # 1/32-stop neutral. Use true camera controls on the ordinary reflectance
    # set and a separately scaled grey ramp, not a tone-mapped screenshot.
    evs = list(range(-2, 5))
    ramp = np.arange(-8., 8.001, 1/32.)
    grey = np.repeat((.18 * 2.**ramp)[:, None], 3, axis=1)
    ops = ("cat16_film_log_raw", "cat16_film_density_cmy", "cat16_oklch",
           "fast_cat16_oklch", "edr_cat16_oklch", "fast_edr_cat16_oklch")
    with tempfile.TemporaryDirectory() as tmp:
        chart = Path(tmp) / "chart.txt"
        audit.write_input(chart, raw)
        for stock in (ORIGINAL, TRIAL):
            req = []
            for e in evs:
                for variant in ops:
                    keys = variant.split("_")
                    keys.insert(keys.index("cat16"), "camera")
                    req.append((stock, fm.DEFAULT_PAPER, 1, "_".join(keys), e*3, 0))
            samples = np.array(list(audit.native(binary, chart, req, len(raw))))
            samples = samples.reshape(len(evs), len(ops), len(raw), 3)
            neutral = Path(tmp) / "neutral.txt"
            audit.write_input(neutral, grey)
            commands = [(stock, fm.DEFAULT_PAPER, 1, v) for v in ops]
            sweep = np.array(list(audit.native(binary, neutral, commands, len(grey))))
            take = [*samples, sweep]
            model = Scan.load(profile(stock))
            if stock == ORIGINAL:
                baseline = take
            for label, render, control in zip([*map(str, evs), "grey"], take, baseline):
                fm.require(np.array_equal(render[0], control[0]), "Input response changed")
                # The native tap already includes normalization and development.
                d = render[1] @ model.dye[model.valid].T + model.base[model.valid]
                hm = (render[0] <= .85).all(axis=1)
                delta = difference(render[2], control[2])
                fast = difference(render[3], render[2])
                headroom = difference(render[5], render[4])
                row = dict(stock=stock, ev=label, n=len(delta), min_D=float(d.min()),
                           above=int(np.sum((d < -.0005).any(axis=1))),
                           protected=int(hm.sum()), peak_interior=float(delta[hm].max()) if hm.any() else "",
                           median_de=float(np.median(delta)), p95_de=float(np.quantile(delta, .95)),
                           max_de=float(delta.max()), clip=int(audit.clipped(render[2]).sum()),
                           fast_peak_de=float(fast.max()), edr_fast_peak_de=float(headroom.max()),
                           peak_chroma="", top_codes="", min_lightness_step="")
                if label == "grey":
                    top = render[2, ramp >= 4.]
                    lab = audit.lab(top)
                    row.update(peak_chroma=float(np.linalg.norm(lab[:, 1:], axis=1).max()),
                               top_codes=len(np.unique(np.rint(255*np.clip(top, 0, 1)), axis=0)),
                               min_lightness_step=float(np.diff(lab[:, 0]).min()))
                yield {k: f"{v:.7f}" if isinstance(v, float) else v for k, v in row.items()}


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("report", type=Path)
    cli.add_argument("--probe", required=True, type=Path)
    args = cli.parse_args()
    fm.require(args.report.suffix == ".csv", "Choose a fresh CSV")
    verify()
    records = list(probe(args.probe.resolve()))
    fm.require(len(records) == 16, "Incomplete optical run")
    with args.report.open("x", encoding="utf-8", newline="") as handle:
        writer = csv.DictWriter(handle, fieldnames=list(records[0]), lineterminator="\n")
        writer.writeheader()
        writer.writerows(records)
    print("Controls and trial:", len(records), "groups.")
