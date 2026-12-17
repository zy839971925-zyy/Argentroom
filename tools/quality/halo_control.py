#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Do residual dark taps exist *without* halation?

Hold the outer rays, illuminant, Fast route, no-grain scan, print, exposure
and 0 EV headroom fixed. The zero-strength arm suppresses both back reflection
and extended headroom; varying strength and EV together would confound this.
Report every ray with excess rise > 5 on the standard (100%) image. A black
first sample in all three arms is not proof that the *second* tap is unaffected.
"""
import argparse
import csv
from pathlib import Path

import numpy as np

from halo_compass import CARRIERS, chart, render


def residuals(samples):
    """Input: (strength, sharpen) -> [ray, outward sample, RGB] in code values."""
    def excess(amount):
        a, b = [np.diff(samples[amount, sharp][:, :, 0], axis=1) for sharp in (1, 0)]
        return np.maximum(0., a - np.maximum(0., b)).max(axis=1)

    amounts = (0, 1, 100)
    scores = {amount: excess(amount) for amount in amounts}
    for ray in np.flatnonzero(scores[100] > 5.):
        for amount in amounts:
            rgb = samples[amount, 1][ray]
            yield (ray, amount, round(float(scores[amount][ray]), 5),
                   int(rgb[0].max() <= 1. / 255.),
                   *(round(float(x), 5) for x in rgb[:2].flat))


def control(probe, carrier, out):
    rgb, locations, names = chart(carrier)
    info = [(names[k], sector * 45, x[0], y[0]) for sector, ys, xs, ids in locations
            for x, y, k in zip(xs, ys, ids)]
    samples = {}
    for dose in (0, 1, 100):
        for sharpen in (0, 1):
            frame = render(probe, rgb, "fast", 0, sharpen, dose)
            taps = np.concatenate([frame[y, x] for _, y, x, _ in locations])
            samples[dose, sharpen] = taps.astype(float) * 255.
            del frame
    with out.open("x", newline="") as stream:
        rows = csv.writer(stream, lineterminator="\n")
        rows.writerow(("light", "bearing", "x", "y", "strength", "excess", "first_black",
                       "r0", "g0", "b0", "r1", "g1", "b1"))
        for ray, *details in residuals(samples):
            rows.writerow((*info[ray], *details))


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("out", type=Path)
    cli.add_argument("--probe", type=Path, required=True)
    cli.add_argument("--carrier", choices=CARRIERS, default="4096x512")
    opts = cli.parse_args()
    control(opts.probe.resolve(strict=True), opts.carrier, opts.out)
