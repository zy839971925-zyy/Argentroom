#!/usr/bin/env python3
"""Sample a daylight 800T edge and a dark control across continuous headroom values.

Linux CPU only (NumPy, public halo_profile C++ surface). This is a linear ProPhoto
synthetic input, not a physical CineStill scan or a phone performance estimate.
SPDX-License-Identifier: GPL-3.0-only
"""
import argparse
import hashlib
import json
import os
import subprocess
from pathlib import Path

import numpy as np


ASSETS = Path(__file__).resolve().parents[2] / "engine/spektra-core/src/main/assets/spektra"
WIDTH, HEIGHT = 768, 512
BACKGROUNDS = (.003, .03, .09, .18, .32, .48, .60, .72)
LIGHTS = (.8, 1., 1.5, 2.)
EVS = (0., 1., 3.1311, 3.1379, 4., 8.)


def frame():
    rows = np.empty((HEIGHT, WIDTH, 3), dtype="<f4")
    locations = {}
    for ri, background in enumerate(BACKGROUNDS):
        top, bottom = ri * HEIGHT // 8, (ri + 1) * HEIGHT // 8
        for ci, light in enumerate(LIGHTS):
            left, right = ci * WIDTH // 4, (ci + 1) * WIDTH // 4
            cy, cx = (top + bottom) // 2, (left + right) // 2
            rows[top:bottom, left:right, :] = background
            half = (right - left) // 8
            inset = (bottom - top) // 10
            edge = cx + half
            rows[top + inset:bottom - inset, cx - half:edge + 1, :] = light
            locations[(background, light)] = (cy, cx, edge + 1, edge + 48)
    return rows, locations


def render(binary, source, route, ev):
    run = subprocess.run(
        list(map(str, [binary, ASSETS, WIDTH, HEIGHT, "cinestill_800t", "kodak_2383", route,
                       ev, 0, 1, 1, 1, 0, 100])),
        input=source.tobytes(), capture_output=True, check=True,
        env=dict(os.environ, SPK_NUM_THREADS="2", OPENBLAS_NUM_THREADS="1"),
    )
    trace = json.loads(run.stderr.splitlines()[-1])
    if trace["gpu_submissions"] != 0:
        raise ValueError("Use a CPU-only probe")
    output = np.frombuffer(run.stdout, dtype="<f4").reshape(source.shape)
    if not np.isfinite(output).all() or output.min() < 0 or output.max() > 1:
        raise ValueError("Invalid encoded sRGB")
    return output


def digest(a):
    return hashlib.sha256(a.tobytes()).hexdigest()


def inspect(binary):
    source, loc = frame()
    rows = []
    for route in ("fast", "exact", "preview"):
        for ev in EVS:
            rgb = render(binary, source, route, ev)
            entry = dict(route=route, ev=ev, sha256=digest(rgb))
            for name, patch in (("daylight", (.48, 2.)), ("dark", (.003, 2.))):
                y, *xs = loc[patch]
                edge = np.round(rgb[y, xs, :] * 255., 4).tolist()
                entry[name] = dict(zip(("source", "outside_1px", "outside_48px"), edge))
            rows.append(entry)
        if rows[-4]["sha256"] == rows[-3]["sha256"]:
            raise ValueError(f"{route} snapped two distinct fractional settings")
    return dict(input_sha256=digest(source), encoding="SDR sRGB x 255",
                width=WIDTH, height=HEIGHT, measurements=rows)


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("probe", type=Path)
    args = cli.parse_args()
    print(json.dumps(inspect(args.probe.resolve()), indent=2))
