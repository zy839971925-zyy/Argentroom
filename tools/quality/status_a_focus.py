#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Compare published Kodak E-55 characteristic curves with profile H&D shape.

Use local copies, never distributed here. See docs/SLIDE_TRANSMISSION.md.
This is a historical 10 nm diagnostic, not compliant densitometry and NOT a test
of absolute film speed. Use no scene RGB, profile CAT or display clipping.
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


PDF = "89ef8788a2a830e84e342d9f6f200336f31b0327adbc4ae5396517b3cfc0d2aa"
WEIGHTS = "87058ffda430995085280a9bb7dcfad5a34eb5d21b252086e074ec864750d309"
NAMES = ("kodak_kodachrome_25", "kodak_kodachrome_64", "kodak_kodachrome_200")


def read_weights(path):
    fm.require(path.stat().st_size < 16384, "Unexpected instrument file")
    values = np.loadtxt(path, skiprows=1, delimiter=",", encoding="utf-8")
    fm.require(values.shape == (41, 4) and (values[:, 0] == np.arange(380, 781, 10)).all()
               and (values[:, 1:] > 0).all() and np.isfinite(values).all(),
               "Use 380–780 nm × 10 nm, linear R, G, B weights")
    fm.require(hashlib.sha256(np.round(values, 11).astype(">f8").tobytes()).hexdigest() == WEIGHTS,
               "Check the local instrument worksheet: see docs/SLIDE_TRANSMISSION.md")
    return values[:, 1:]


def flatten(items):
    """Sample cubic Beziers, not just their anchors."""
    t = np.linspace(0., 1., 33)[1:, None]
    line = [np.array(items[0][1])]
    for kind, *points in items:
        fm.require(np.linalg.norm(line[-1] - points[0]) < .01, "Discontinuous curve")
        if kind == "l":
            line.append(np.array(points[1]))
        else:
            fm.require(kind == "c" and len(points) == 4, "Unexpected drawing")
            a, b, c, d = np.asarray(points)
            line.extend((1-t)**3 * a + 3*(1-t)**2*t*b + 3*(1-t)*t**2*c + t**3*d)
    x, y = np.asarray(line).T
    fm.require(np.all(np.diff(x) > 0), "Unexpected exposure direction")
    return x, y


def digitise(pdf):
    import pymupdf
    fm.require(pdf.stat().st_size == 83486 and hashlib.sha256(pdf.read_bytes()).hexdigest() == PDF,
               "Expected the pinned 2009 Kodak E-55 vector document")
    with pymupdf.open(pdf) as doc:
        for i in range(3):
            drawings = doc[i+2].get_drawings()
            frame = drawings[14 if i == 0 else 15]["rect"]
            fm.require(abs(frame.width - 184.507) < .05 and
                       abs(frame.height - 184.507) < .05, "Unexpected H&D frame")
            traces = []
            for j in (3, 4, 5):
                x, y = flatten(drawings[j]["items"])
                # The left grid labels are 2 and 3 with an overbar.
                traces.append(((x-frame.x0)*4/frame.width - (2 if i == 0 else 3),
                               (frame.y1-y)*4/frame.height))
            # All three charts label the leftmost lines R,G,B top to bottom.
            traces.sort(key=lambda xy: -xy[1][0])
            u = np.linspace(max(x[0] for x, _ in traces), min(x[-1] for x, _ in traces), 201)
            yield u, np.stack([np.interp(u, x, y) for x, y in traces], axis=1)


def response(path, sensor):
    return instrument(json.loads(path.read_text(encoding="utf-8"))["data"], sensor, paper=False)


def instrument(d, sensor, *, paper):
    """Integrate in linear light. Only filming removes the curve minimum."""
    fm.require(d["wavelengths"] == list(range(380, 781, 5)), "Unexpected wavelengths")

    def samples(field):
        return np.asarray(d[field], dtype=np.float32).astype(float)

    dye, base = samples("channel_density")[::2], samples("base_density")[::2]
    valid = np.isfinite(dye).all(axis=1) & np.isfinite(base)
    q = sensor[valid]
    coverage = q.sum(axis=0) / sensor.sum(axis=0)
    fm.require((coverage > .98).all(), "Too much spectral information missing")
    q = q / q.sum(axis=0)
    axis, cmy = samples("log_exposure"), samples("density_curves")
    fm.require(np.all(np.diff(axis) > 0) and np.isfinite(cmy).all(), "Unexpected profile data")

    if not paper:
        cmy = (cmy - cmy.min(axis=0)).astype(np.float32).astype(float)

    def reading(log_h, gains=None):
        log_h = np.asarray(log_h, dtype=float)
        fm.require(log_h.ndim == 2 and log_h.shape[1] == 3 and (log_h >= axis.min()).all()
                   and (log_h <= axis.max()).all(), "Exposure not covered")
        layers = np.stack([np.interp(x, axis, y) for x, y in zip(log_h.T, cmy.T)], axis=1)
        if gains is not None:
            fm.require(paper and np.shape(gains) == (3,) and np.isfinite(gains).all()
                       and (np.asarray(gains) > 0).all(), "Use positive paper layer gains")
            layers = layers * gains
        density = layers @ dye[valid].T + base[valid]
        return -np.log10(10. ** (-density) @ q)

    return axis, coverage, reading


def aligned(path, table, sensor):
    x, y = table
    axis, coverage, read = response(path, sensor)
    # Match only the interior. The two ends, including the manufacturer's
    # last published sample, have no influence on the offsets.
    mid = (y >= .35).all(axis=1) & (y <= 2.60).all(axis=1)
    fm.require(int(mid.sum()) >= 50, "Insufficient overlap")
    end = read(np.full((1, 3), axis[-1]))
    for shared in (True, False):
        def objective(z):
            return (read(x[mid, None] - np.broadcast_to(z, (3,))) - y[mid]).ravel()
        result = least_squares(objective, np.full(1 if shared else 3, -.5),
                               bounds=(x.max()-axis.max()+.0001, x.min()-axis.min()-.0001))
        fm.require(result.success, "Alignment did not converge")
        shift = np.broadcast_to(result.x, (3,))
        predicted = read(x[:, None] - shift)
        delta = predicted - y
        for i, channel in enumerate("RGB"):
            yield dict(stock=path.stem, alignment="shared" if shared else "layers",
                       channel=channel, integrated_weight=f"{coverage[i]:.6f}",
                       fitted_n=int(mid.sum()), total=len(x), shift=f"{shift[i]:.5f}",
                       fit_rms_D=f"{np.sqrt(np.mean(delta[mid, i]**2)):.5f}",
                       withheld_rms_D=f"{np.sqrt(np.mean(delta[~mid, i]**2)):.5f}",
                       chart_right_error_D=f"{delta[-1,i]:.5f}",
                       chart_right_logH_in_model=f"{x[-1]-shift[i]:.5f}",
                       model_end_logH=f"{axis[-1]:.5f}", model_end_D=f"{end[0,i]:.5f}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("pdf", type=Path)
    parser.add_argument("worksheet", type=Path)
    parser.add_argument("report", type=Path)
    args = parser.parse_args()
    fm.require(args.report.suffix == ".csv", "Choose a new .csv path")
    sensor = read_weights(args.worksheet)
    rows = [row for name, chart in zip(NAMES, digitise(args.pdf))
            for row in aligned(fm.ASSETS / "profiles" / (name + ".json"), chart, sensor)]
    fm.require(len(rows) == 18, "Incomplete analysis")
    with args.report.open("x", encoding="utf-8", newline="") as f:
        writer = csv.DictWriter(f, fieldnames=list(rows[0]), lineterminator="\n")
        writer.writeheader()
        writer.writerows(rows)
    print(len(rows), "curve comparisons; no chart vectors emitted")
