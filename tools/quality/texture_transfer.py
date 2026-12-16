#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Compare the change due to enabling texture within Fast and Exact.

Reads four local, checksummed photo_pair.py legs. No filenames from the
inputs, image pixels or EXIF enter the report. This is a deterministic
within-image comparison, not a claim about independent grain samples.
"""
from __future__ import annotations

import argparse
import csv
from dataclasses import dataclass
import json
import math
from pathlib import Path

import numpy as np

from film_matrix import require
from photo_pair import digest


@dataclass
class Joint:
    """First and second joint moments without retaining a pixel list."""
    n: int = 0
    x: float = 0.
    y: float = 0.
    xx: float = 0.
    yy: float = 0.
    xy: float = 0.

    def add(self, a, b):
        require(a.shape == b.shape, "Mismatched samples")
        self.n += a.size
        self.x += float(np.sum(a, dtype=np.float64))
        self.y += float(np.sum(b, dtype=np.float64))
        self.xx += float(np.sum(a*a, dtype=np.float64))
        self.yy += float(np.sum(b*b, dtype=np.float64))
        self.xy += float(np.sum(a*b, dtype=np.float64))

    def sigma(self):
        require(self.n > 0, "No samples")
        return tuple(math.sqrt(max(0., square/self.n - (total/self.n)**2))
                     for total, square in ((self.x, self.xx), (self.y, self.yy)))

    def correlation(self):
        if not self.n:
            return None
        sx, sy = self.sigma()
        if min(sx, sy) < 1.e-9:
            return None
        return min(1., max(-1., (self.xy/self.n - self.x*self.y/(self.n**2)) / (sx*sy)))

    def difference_rms(self):
        return math.sqrt(max(0., (self.xx + self.yy - 2*self.xy) / self.n))


def load(root, leg, protocol, expected):
    entry = json.loads((root / (leg+".json")).read_text())
    meta = entry["protocol"]
    require(meta["schema"] == 1 and entry["leg"] == leg and meta["texture"] == expected,
            "Wrong render or texture mode")
    require(meta["colour_space"] == "sRGB IEC61966-2.1", "Unexpected input conversion")
    fields = {k: v for k, v in meta.items() if k != "texture"}
    if protocol:
        require(fields == protocol, "The two runs differ in more than texture")
    require(1 <= meta["box"] <= 64 and 0 < meta["passes"] <= 12, "Bad run dimensions")
    traces = entry["traces"]
    require([r["pass"] for r in traces] == list(range(meta["passes"])) and
            all(r["trace"]["native_outcome"] == "ok" for r in traces) and
            len({r["hash"] for r in traces}) == 1, "Incomplete or unstable runs")
    shape = (meta["height"]//meta["box"], meta["width"]//meta["box"], 3)
    require(32 <= min(shape[:2]) and max(shape[:2]) <= 8192 and math.prod(shape[:2]) <= 32 << 20,
            "Out-of-bound image")
    path = root / (leg+".f32")
    require(path.stat().st_size == 4*math.prod(shape) and digest(path) == entry["sha256"],
            "Truncated or modified frame")
    return fields, np.memmap(path, mode="r", dtype=np.float32, shape=shape)


AXES = {
    "y_prime": (.2126, .7152, .0722),
    "yellow_vs_blue": (.5, .5, -1.),
    "green_vs_magenta": (-.5, 1., -.5),
}


def project(frame, axis):
    """Encoded sRGB projections, not physical luminance or perceptual units."""
    require(np.all(np.isfinite(frame)) and frame.min() >= 0 and frame.max() <= 1,
            "Frame outside nominal sRGB")
    r, g, b = np.moveaxis(frame.astype(np.float64), -1, 0)
    x, y, z = AXES[axis]
    return x*r + y*g + z*b


def cell(frame, size):
    """Row strips start on all four cell grids; exclude only incomplete cells."""
    if size == 1:
        return frame
    h, w = frame.shape[0]//size, frame.shape[1]//size
    return frame[:h*size, :w*size].reshape(h, size, w, size).mean(axis=(1, 3))


def describe(ec, fc, et, ft, *, axis="y_prime"):
    """Temporal claims need multiple seeds; here inspect spatial moments only."""
    require(ec.shape == fc.shape == et.shape == ft.shape and ec.ndim == 3 and ec.shape[2] == 3,
            "Expected four aligned RGB frames")
    h, w, _ = ec.shape
    groups = {}
    adjacent = [Joint(), Joint()]
    orthogonal = [Joint(), Joint()]
    previous = [None, None]

    def collect(key, a, b, c, d):
        if not a.size:
            return
        clean, active, residual = groups.setdefault(key, (Joint(), Joint(), Joint()))
        clean.add(a, b)
        active.add(c, d)
        residual.add(c-a, d-b)

    for y in range(0, h, 64):
        stripe = [project(frame[y:y+64], axis) for frame in (ec, fc, et, ft)]
        for size in (1, 4, 16, 64):
            if min(h, w) >= size:
                collect((size, "all"), *(cell(a, size) for a in stripe))
        # Classify by the *same* clean Exact brightness on every axis.
        ref = stripe[0] if axis == "y_prime" else project(ec[y:y+64], "y_prime")
        for key, select in (("dark", ref < .25), ("mid", (.25 <= ref) & (ref < .75)),
                            ("bright", ref >= .75)):
            collect((1, key), *(a[select] for a in stripe))
        for i in range(2):
            x = stripe[2+i] - stripe[i]
            adjacent[i].add(x[:, :-1], x[:, 1:])
            if previous[i] is not None:
                orthogonal[i].add(previous[i], x[0])
            orthogonal[i].add(x[:-1], x[1:])
            previous[i] = x[-1].copy()

    require(sum(v[2].n for (_, k), v in groups.items() if k != "all") == h*w, "Class mask lost samples")
    out = []
    for (size, group), (clean, active, residual) in groups.items():
        if group == "all":
            require(residual.n == (h//size)*(w//size), "Cell mask lost samples")
        se, sf = residual.sigma()
        row = dict(
            axis=axis, cell=size, group=group, n=residual.n,
            clean_fast_minus_exact=(clean.y-clean.x)/residual.n,
            active_fast_minus_exact=(active.y-active.x)/residual.n,
            exact_mean_shift=residual.x/residual.n, fast_mean_shift=residual.y/residual.n,
            exact_sigma=se, fast_sigma=sf, sigma_ratio=sf/se if se >= 1.e-9 else None,
            residual_correlation=residual.correlation(),
            clean_pair_rms=clean.difference_rms(), active_pair_rms=active.difference_rms(),
            residual_pair_rms=residual.difference_rms(),
        )
        for label, moments, pairs in (("x", adjacent, h*(w-1)), ("y", orthogonal, w*(h-1))):
            for index, leg in enumerate(("exact", "fast")):
                require(moments[index].n == pairs, "Adjacent-pair mask lost samples")
                row[f"{leg}_lag1_{label}"] = moments[index].correlation() if size == 1 and group == "all" else None
        out.append(row)
    return out


def measure(clean, textured, *, opponents=False):
    frames, protocol = [], {}
    try:
        for root, expected in ((clean, "clean"), (textured, "grain")):
            for leg in ("exact", "fast"):
                protocol, frame = load(root, leg, protocol, expected)
                frames.append(frame)
        axes = AXES if opponents else ("y_prime",)
        return [row for axis in axes for row in describe(*frames, axis=axis)]
    finally:
        for frame in frames:
            frame._mmap.close()


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("out", type=Path)
    p.add_argument("--clean", type=Path, required=True, help="Directory with both clean legs")
    p.add_argument("--textured", type=Path, required=True, help="Directory with both grain + glare legs")
    p.add_argument("--opponents", action="store_true",
                   help="Also report (R+G)/2−B and G−(R+B)/2; group by clean Exact Y′")
    a = p.parse_args()
    rows = measure(a.clean, a.textured, opponents=a.opponents)
    a.out.parent.mkdir(parents=True, exist_ok=True)
    with a.out.open("w", newline="", encoding="utf-8") as stream:
        writer = csv.DictWriter(stream, rows[0].keys(), lineterminator="\n")
        writer.writeheader()
        for row in rows:
            writer.writerow({k: f"{v:.9g}" if isinstance(v, float) else v for k,v in row.items()})
    print("Encoded sRGB residual statistics only; grain, glare and interactions, not isolated particle noise.")


if __name__ == "__main__":
    main()
