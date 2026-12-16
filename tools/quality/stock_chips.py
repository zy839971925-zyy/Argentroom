#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Export synthetic sRGB swatches and paired green statistics from one native pass.

No target reflectance tables are exported. The five display samples come
from the synthetic linear controls, not the 19-patch statistical population.
"""
from __future__ import annotations

import argparse
import csv
from pathlib import Path
import tempfile

import numpy as np

import film_matrix as fm
import paired_hue as ph

PATCHES = ("grey_0.18", "pine", "leaf", "emerald", "yellow_green")
DISPLAY = ("classic", "balanced", "studio", "observer")


def triplets(keys, rgb):
    """Round to display sRGB8 once, AFTER computing hue and clipping at full precision."""
    selection = [i for i, (light, name, _) in enumerate(keys)
                 if light == "linear" and name in PATCHES]
    fm.require(len(selection) == len(PATCHES) and
               {keys[i][1] for i in selection} == set(PATCHES), "Missing or duplicate control")
    indexes = {keys[i][1]: i for i in selection}
    data = np.asarray(rgb, dtype=float)
    fm.require(data.shape == (len(keys), 3) and np.isfinite(data).all(), "Malformed colours")
    values = np.clip(data[[indexes[n] for n in PATCHES]], 0, 1)
    return " ".join(bytes(row).hex() for row in np.floor(values * 255 + .5).astype(np.uint8))


def swatches(film, medium, keys, source, outputs, records):
    green, = (row for row in records if row["group"] == "green")
    fm.require(green["total"] == 19 and 0 <= green["common"] <= green["total"], "Unknown fixture")
    row = dict(film=film, medium=medium, common=green["common"], source=triplets(keys, source))
    for name in DISPLAY:
        distance = green[name + "_dH"]
        if green["common"] >= 3:
            fm.require(np.isfinite(distance) and abs(distance) <= 180, "Invalid paired hue")
        row[name + "_chips"] = triplets(keys, outputs[name])
        row[name + "_h"] = f"{distance:.5f}" if green["common"] >= 3 else ""
        row[name + "_clips"] = green[name + "_output_clips"]
    return row


def main(args):
    with tempfile.TemporaryDirectory() as folder:
        scratch = Path(folder)
        binary = args.probe or fm.compile_probe(scratch, args.jobs, True, "spectral_probe")
        samples = []
        rows = ph.run(binary, scratch, observe=lambda *a: samples.append(swatches(*a)))
        fm.require(len(samples) * 3 == len(rows) and len(samples) > 0, "Incomplete run")
        ph.describe(rows)
        with args.csv.open("x", encoding="utf-8", newline="") as handle:
            writer = csv.DictWriter(handle, list(samples[0]), lineterminator="\n")
            writer.writeheader()
            writer.writerows(sorted(samples, key=lambda row: row["film"]))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("csv", type=Path)
    parser.add_argument("--probe", type=Path)
    parser.add_argument("--jobs", type=int, default=1)
    main(parser.parse_args())
