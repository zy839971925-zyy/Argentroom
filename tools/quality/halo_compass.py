#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Eight-direction challenge for the 800T scan-tail guard. No photographs or nested boosts.

This is a continuity test on known flat ground outside analytic lights, not a film
accuracy score. Measure a ray only when its first sample is completely outside
the source, the preceding sample is lit and its direction is within 22.5° of
the local outward normal. Compare the red rise against a matched unsharpened
control to separate scanner undershoot from the underlying film/print response.
"""
import argparse
import csv
import hashlib
import json
import os
from pathlib import Path
import subprocess

import numpy as np

from halo_edges import fm


DIRECTIONS = [(1, 0), (1, 1), (0, 1), (-1, 1), (-1, 0), (-1, -1), (0, -1), (1, -1)]
TILE = 128
LEVELS = (.20, .48, .78, 1., 1.1, 2.)


def target():
    """Return linear ProPhoto RGB, analytic distance to the fully flat floor and tile names."""
    rgb = np.empty((4 * TILE, len(LEVELS) * TILE, 3), np.float32)
    outside = np.empty(rgb.shape[:2], float)
    y, x = np.mgrid[:TILE, :TILE] - TILE // 2
    names = []
    for row in range(4):
        for col, peak in enumerate(LEVELS):
            sl = (slice(TILE * row, TILE * (row+1)), slice(col * TILE, (col+1) * TILE))
            ramp, white = 0., (1., 1., 1.)
            if row == 0:
                name = f"disc-{peak}"
                distance = np.hypot(x, y) - 31
            elif row == 1:
                radius = (1, 3, 6, 9, 15, 21)[col]
                name = f"point-r{radius}"
                distance, peak = np.hypot(x, y) - radius, 1.
            elif row == 2:
                deg = (0, 15, 30, 45, 60, 75)[col]
                name = f"tube-{deg}"
                angle = np.radians(deg)
                u = x * np.cos(angle) + y * np.sin(angle)
                v = y * np.cos(angle) - x * np.sin(angle)
                distance, peak = np.hypot(np.maximum(0., np.abs(u) - 32), v) - 8., .48
            else:
                tint = col % 3
                white = ((1., 1., 1.), (1., .7, .4), (.4, .8, 1.))[tint]
                ramp, peak = (2. if col < 3 else 6.), 1.
                name = f"soft-{('white', 'warm', 'cool')[tint]}-{int(ramp)}"
                distance = np.hypot(x, y) - 31
            names.append(name)
            outside[sl] = distance - .5 * ramp
            fill = (distance <= 0.) if ramp == 0. else np.clip(.5 - distance / ramp, 0., 1.)
            rgb[sl] = .003 + fill[..., None] * (np.array(white) * peak - .003)
    return rgb, outside, names


def spokes(rgb, outside):
    dy, dx = np.gradient(outside)
    norm = np.hypot(dx, dy)
    lit = np.any(rgb != np.float32(.003), -1)
    for sector, (u, v) in enumerate(DIRECTIONS):
        radial = (u*dx + v*dy) >= np.cos(np.pi/8) * np.hypot(u, v) * norm
        y, x = np.where(radial & (norm > .1) & ~lit & np.roll(lit, (v, u), axis=(0, 1)))
        ys, xs = y[:, None] + v*np.arange(5), x[:, None] + u*np.arange(5)
        fm.require(len(y) and not lit[ys, xs].any(), "Expected five flat samples outside each light")
        ids = (y // TILE)*len(LEVELS) + x // TILE
        yield sector, ys, xs, ids


def render(binary, rgb, route, ev, sharpen, strength=100):
    h, w = rgb.shape[:2]
    args = [fm.ASSETS, w, h, "cinestill_800t", "kodak_2383", route, ev, 1, 1, sharpen, 1, 0, strength]
    p = subprocess.run([binary, *map(str, args)], input=rgb.tobytes(), capture_output=True,
                       check=True, env=dict(os.environ, SPK_NUM_THREADS="2"))
    t = json.loads(p.stderr.splitlines()[-1])
    fm.require(t["native_outcome"] == "ok" and t["gpu_submissions"] == t["status_code"] == 0,
               "Probe did not use the requested CPU path")
    frame = np.frombuffer(p.stdout, np.float32).reshape(rgb.shape)
    fm.require(np.isfinite(frame).all(), "Non-finite sRGB")
    return frame


def responses(frame, locations):
    # Each difference compares consecutive outward taps, never two unrelated maxima.
    return np.concatenate([np.diff(frame[y, x, 0].astype(float) * 255., axis=1)
                           for _, y, x, _ in locations])


CARRIERS = ("768x512", "4096x512", "768x6144")


def chart(carrier):
    """Hold the test geometry fixed in pixels as film pitch follows the long side.

    A panorama changes the optical radius in pixels without changing the USM
    kernel or letting interpolation alter any source edge or sample. These are
    narrow stress charts, not full-resolution performance surrogates.
    """
    fm.require(carrier in CARRIERS, "Unexpected carrier")
    rgb, outside, names = target()
    locations = list(spokes(rgb, outside))
    w, h = map(int, carrier.split("x"))
    x, y = (w - rgb.shape[1]) // 2, (h - rgb.shape[0]) // 2
    if x or y:
        rgb = np.pad(rgb, ((y, y), (x, x), (0, 0)), constant_values=.003)
        locations = [(sector, ys + y, xs + x, ids) for sector, ys, xs, ids in locations]
    fm.require(rgb.shape == (h, w, 3), "Unexpected chart dimensions")
    return rgb, locations, names


def challenge(before, after, out, routes, carrier=CARRIERS[0]):
    rgb, locations, names = chart(carrier)
    ids = np.concatenate([ids for _, _, _, ids in locations])
    sectors = np.concatenate([np.full(len(ids), sector) for sector, _, _, ids in locations])
    data = dict(source=hashlib.sha256(rgb.tobytes()).hexdigest(),
                old=hashlib.sha256(before.read_bytes()).hexdigest(),
                new=hashlib.sha256(after.read_bytes()).hexdigest(), routes=list(routes))
    if carrier != CARRIERS[0]:
        data["carrier"] = carrier
    out.mkdir(parents=True, exist_ok=False)
    (out / "inputs.json").write_text(json.dumps(data, indent=2) + "\n")
    with (out / "results.csv").open("w", newline="") as file:
        rows = csv.writer(file, lineterminator="\n")
        rows.writerow(["route", "ev", "light", "bearing", "rays", "old_rise", "new_rise",
                       "reference_rise", "old_extra", "new_extra", "old_gt5", "new_gt5"])
        for route in routes:
            for ev in (0, 1, 4):
                ref = render(before, rgb, route, ev, 0)
                fm.require(ref.tobytes() == render(after, rgb, route, ev, 0).tobytes(),
                           "Unsharpened target changed")
                a, b, c = [responses(f, locations) for f in
                           (render(before, rgb, route, ev, 1), render(after, rgb, route, ev, 1), ref)]
                # Ignore rises already present in the film/paper response.
                old, new = [np.maximum(0., diff - np.maximum(c, 0.)).max(axis=1) for diff in (a, b)]
                for index, name in enumerate(names):
                    for sector in range(len(DIRECTIONS)):
                        m = (ids == index) & (sectors == sector)
                        if m.any():
                            metrics = [f"{max(0., f[m].max()):.3f}" for f in (a, b, c, old, new)]
                            rows.writerow([route, ev, name, sector * 45, m.sum(), *metrics,
                                           (old[m] > 5.).sum(), (new[m] > 5.).sum()])
                file.flush()
                print(route, ev, len(old), f"peak {old.max():.3f} -> {new.max():.3f}",
                      f"above five {(old>5.).sum()} -> {(new>5.).sum()}",
                      f"peak worsening {(new-old).max():.3f}", flush=True)


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("out", type=Path)
    cli.add_argument("--before", type=Path, required=True)
    cli.add_argument("--after", type=Path, required=True)
    cli.add_argument("--all-routes", action="store_true")
    cli.add_argument("--carrier", choices=CARRIERS, default=CARRIERS[0],
                     help="Pad the chart about its centre without changing a single light or ray")
    opts = cli.parse_args()
    challenge(opts.before.resolve(strict=True), opts.after.resolve(strict=True), opts.out,
              ("fast", "exact", "preview") if opts.all_routes else ("fast",), opts.carrier)
