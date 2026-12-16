#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Conditional scan-space exclusion test against local Kodak 35 mm Q-60 references.

Not an inverse image pipeline. No Q-60 patch records or proprietary reference
files are emitted. See docs/SLIDE_TRANSMISSION.md for assumptions and limits.
"""
from __future__ import annotations

import argparse
import csv
from dataclasses import dataclass
import hashlib
from itertools import product
import json
from pathlib import Path
import re

import colour
import numpy as np

import film_matrix as fm
from scan_support import Scan, weights

# All 35 mm transmission files, no reflection targets and no large formats.
# Only filenames and a combined hash; source measurements remain with Kodak.
FILES = tuple(x + ".Q60" for x in (
    "E3199403", "E3199511", "E3199608", "E3199808", "E3199907",
    "E3199912", "E3200004", "E3200005", "E3200112", "E3200205",
    "E3200304", "E3200404", "E3200510", "E3200606", "E3200704",
    "K3199909", "K3199910",
))
ORIGIN = "640daa51e6f6bf0a119527b8daeae04c79cb138b"
DIGEST = "834c55bb42f2db21e0957e46b1a0c5cec5463b328156fc3be945c1d783d90c4a"
SIGNS = np.array(list(product((-1., 1.), repeat=3)))
AXES = np.array(((1, 0, 0), (0, 1, 0), (0, 0, 1),
                 (1, -1, 0), (0, 1, -1), (1, 0, -1)), dtype=float)


def lab50(xyz):
    t = xyz / weights("D50").sum(axis=0)
    q = 6 / 29
    f = np.where(t > q**3, np.cbrt(t), t / (3 * q*q) + 4/29)
    x, y, z = f.T
    return np.column_stack((116*y - 16, 500*(x-y), 200*(y-z)))


def read_targets(folder):
    return checked_targets(folder, FILES, DIGEST, {"E3": 13, "K3": 1}, "IT8.7/1")


def checked_targets(folder, files, expected_digest, expected, specification):
    """The archive has separate measurement families. Never pool slides and prints."""
    digest, items = hashlib.sha256(), []
    for name in files:
        path = folder / name
        fm.require(path.is_file() and path.stat().st_size < 64_000,
                   f"Supply the Q-60 references at {ORIGIN}; expected {name}")
        data = path.read_bytes().replace(b"\r\n", b"\n").replace(b"\r", b"\n")
        digest.update(name.encode("ascii") + hashlib.sha256(data).digest())
        items.append((name, data))
    fm.require(digest.hexdigest() == expected_digest, f"Expected unmodified reference set at {ORIGIN}")
    seen, kept = set(), {key: [] for key in expected}
    for name, data in items:
        fmt = name[:2]
        lines = data.decode("ascii").splitlines()
        fm.require(fmt in expected and lines[0].strip() == specification
                   and any("Q60" + fmt in line for line in lines[:5]), f"Wrong target family: {name}")
        if fmt == "R2":
            fm.require('MATERIAL "Endura Product Family"' in lines[:12], f"Wrong paper: {name}")
        start, end = lines.index("BEGIN_DATA"), lines.index("END_DATA")
        rows = [line.split() for line in lines[start+1:end] if line.strip() and not line.startswith("#")]
        ids = [row[0] for row in rows]
        fm.require(len(set(ids)) == len(ids) == 264 and ids[240] == "Dmin" and
                   all(re.fullmatch("[A-L][0-9][0-9]", k) for k in ids[:240]), "Unexpected chart")
        values = np.array([row[1:] for row in rows], float)
        fm.require(values.shape == (264, 11) and np.isfinite(values).all() and
                   (values[:, :3] > 0).all() and (values[:, 6:9] >= 0).all(), "Bad reference values")
        vals = values[:240]
        if values.tobytes() in seen:
            print("Duplicate numeric record:", name)
            continue
        seen.add(values.tobytes())
        # Consistency check only, not a test of the simulated stocks. Old
        # tables can disagree with their own published Lab by several units.
        peak = np.abs(lab50(vals[:, :3] / 100) - vals[:, 3:6]).max()
        if peak > 1:
            print("Omitted: internal XYZ/Lab inconsistency:", name, round(peak, 3))
            continue
        kept[fmt].append(values)
    fm.require({k: len(v) for k, v in kept.items()} == expected, "Revisit target eligibility")
    return {k: np.stack(v) for k, v in kept.items()}


def observation(values, relative, wide=True):
    # XYZ and its reported spread are in units of percent with 0.01 rounding.
    # Two SD is a stress margin, not a 95% confidence interval.
    xyz = values[:, :, :3] * .01
    gap = (2 * values[:, :, 6:9] + .015) * .01 if wide else .005 * .01
    lo, hi = np.maximum(0, xyz - gap), xyz + gap
    if relative:
        fm.require((lo[:, 240] > 0).all(), "Cannot normalise Dmin")
        lo, hi = lo / hi[:, 240:241], hi / lo[:, 240:241]
    lab = lab50(xyz[:, :240].reshape(-1, 3))
    h = np.degrees(np.arctan2(lab[:, 2], lab[:, 1])) % 360
    green = ((h >= 108) & (h < 173) & (np.linalg.norm(lab[:, 1:], axis=1) > 9) &
             (lab[:, 0] >= 15) & (lab[:, 0] <= 95))
    return lo[:, :240].reshape(-1, 3), hi[:, :240].reshape(-1, 3), green


@dataclass(frozen=True)
class Bounds:
    lower: np.ndarray
    upper: np.ndarray
    centre: np.ndarray


def support(model, middle, half, divisor):
    """Conservative interval enclosure per fixed projection, plus slack.

    Bound the *density* first. Signed dye samples and signed projections of
    the XYZ axes must be handled separately. In particular a cell whose centre
    misses the target may still contain a valid transmission.
    """
    use = model.valid
    dye, base = model.dye[use], model.base[use]
    table = model.table[use] / divisor
    centre = np.power(10., -(middle @ dye.T + base))
    radius = np.abs(dye) @ half
    p = table @ AXES.T
    pos, neg = np.maximum(p, 0), np.minimum(p, 0)
    low, high = 10.**(-radius[:, None]), 10.**radius[:, None]
    minimum = centre @ (low * pos + high * neg)
    maximum = centre @ (high * pos + low * neg)
    # Signed projections can cancel substantially across wavelengths. Keep
    # that correlation through the first derivative; bound only the Taylor
    # remainder with the per-band interval. For |u| <= r,
    # 0 <= exp(u) - 1 - u <= exp(r) - 1 - r.
    r = (np.log(10) * radius)[:, None]
    excess = np.expm1(r) - r
    tangent = centre @ p
    spread = np.zeros_like(tangent)
    for channel in range(3):
        jac = centre @ (-np.log(10) * dye[:, channel, None] * p)
        spread += np.abs(jac) * half[channel]
    minimum = np.maximum(minimum, tangent - spread + centre @ (excess * neg))
    maximum = np.minimum(maximum, tangent + spread + centre @ (excess * pos))
    fm.require(np.isfinite(minimum).all() and np.isfinite(maximum).all()
               and (minimum <= maximum + 1e-9).all(), "Out of range")
    return Bounds(minimum - 1e-8, maximum + 1e-8, centre @ table)


def partition(model, domain, relative, depth=5):
    fm.require(0 <= depth <= 5 and domain.shape == (2, 3) and np.isfinite(domain).all()
               and (domain[1] > domain[0]).all(), "Invalid search range")
    divisor = model.xyz(domain[:1])[0][0] if relative else np.ones(3)
    fm.require((divisor > 0).all(), "Nonpositive clear reference")
    middle, half = domain.mean(axis=0)[None], (domain[1] - domain[0]) / 2
    levels = [support(model, middle, half, divisor)]
    for _ in range(depth):
        half = half / 2
        middle = (middle[:, None] + SIGNS[None] * half).reshape(-1, 3)
        levels.append(support(model, middle, half, divisor))
    return levels


def classify(levels, lo, hi):
    """-1 excluded by an interval; 1 centre found; 0 not resolved at this depth."""
    fm.require(lo.shape == hi.shape and lo.ndim == 2 and lo.shape[1] == 3 and
               np.isfinite(lo).all() and np.isfinite(hi).all() and (lo <= hi).all() and
               (lo >= 0).all(), "Invalid observation box")
    lower = lo @ np.maximum(AXES.T, 0) + hi @ np.minimum(AXES.T, 0)
    upper = hi @ np.maximum(AXES.T, 0) + lo @ np.minimum(AXES.T, 0)
    state = np.full(len(lo), -1, dtype=np.int8)
    targets = np.arange(len(lo))
    cells = np.zeros(len(lo), dtype=int)
    fm.require(len(levels) > 0, "Missing domain")
    for d, level in enumerate(levels):
        overlap = np.ones(len(cells), dtype=bool)
        for j in range(len(AXES)):
            overlap &= level.upper[cells, j] >= lower[targets, j]
            overlap &= level.lower[cells, j] <= upper[targets, j]
        cells, targets = cells[overlap], targets[overlap]
        xyz = level.centre[cells]
        found = ((xyz >= lo[targets]) & (xyz <= hi[targets])).all(axis=1)
        state[targets[found]] = 1
        active = state[targets] != 1
        if not active.any():
            break
        if d + 1 == len(levels):
            state[targets[active]] = 0
            break
        targets = np.repeat(targets[active], 8)
        cells = (8 * cells[active, None] + np.arange(8)).ravel()
    return state


def witness(model, domain, relative, lo, hi):
    """Search locally. Only an in-box direct forward evaluation counts.

    Neither failure to converge nor reaching a constraint excludes a
    colour. Use log coordinates to condition the dark patches. No inverse
    samples, corrections, gain changes or fit parameters leave this test.
    """
    use = model.valid
    dye, base = model.dye[use], model.base[use]
    divisor = model.xyz(domain[:1])[0][0] if relative else np.ones(3)
    table = model.table[use] / divisor
    nearest = (lo + hi) / 2
    fm.require((nearest > 0).all(), "Invalid colour")
    active = np.arange(len(lo))
    success = np.zeros(len(lo), bool)
    trial = np.repeat(domain.mean(axis=0)[None], len(lo), axis=0)
    for step in range(12):
        if not active.size:
            break
        value = model.xyz(trial)[0] / divisor
        ok = ((lo[active] <= value) & (value <= hi[active])).all(axis=1)
        success[active[ok]] = True
        trial, active, value = trial[~ok], active[~ok], value[~ok]
        if not active.size or step == 11:
            break
        # Aim first for the box centre; then for the nearest inner face if
        # the centre is unattainable but marginal colours might work.
        target = nearest[active]
        if step >= 5:
            gap = .01 * (hi[active] - lo[active])
            target = np.clip(value, lo[active] + gap, hi[active] - gap)
        transmission = 10. ** (-(trial @ dye.T + base))
        jac = np.stack([transmission @ (-np.log(10) * dye[:, i, None] * table)
                        for i in range(3)], axis=2) / value[:, :, None]
        jt = jac.swapaxes(1, 2)
        rhs = jt @ (np.log(target) - np.log(value))[..., None]
        move = np.linalg.solve(jt @ jac + 1e-8 * np.eye(3), rhs)[..., 0]
        trial = np.clip(trial + move, domain[0], domain[1])
    return success


def evaluate(path, family, values, depth):
    model = Scan.load(path)
    fm.require(model.info["type"] == "positive" and model.info["viewing_illuminant"] == "D50",
               "This fixture needs a positive D50 scan")
    curves = np.asarray(json.loads(path.read_text(encoding="utf-8"))["data"]["density_curves"],
                        np.float32).astype(float)
    fm.require(curves.shape == (256, 3) and np.isfinite(curves).all(), "Unexpected H&D shape")
    # Independent three-layer concentrations deliberately over-admit colours.
    # A colour reached within this box need not be obtainable in the app.
    # filming.cpp::develop removes the minimum from each H&D channel.
    curves = (curves - curves.min(axis=0)).astype(np.float32).astype(float)
    domain = np.stack((curves.min(axis=0), curves.max(axis=0)))
    yield from enclosure(model, domain, family, values, depth)


def enclosure(model, domain, family, values, depth):
    """Evaluate a fixed density domain. No film-specific normalization here."""
    clear, above = model.xyz(domain[:1])
    target = lab50(values[:, 240, :3] / 100)
    predicted = lab50(clear)
    dl, da, db = np.median(predicted - target, axis=0)
    de = np.median(colour.delta_E(target, predicted, method="CIE 2000"))
    for relative in (False, True):
        tree = partition(model, domain, relative, depth)
        for wide in (False, True):
            lo, hi, greens = observation(values, relative, wide)
            # Limit live candidate cells even for broad tolerance boxes.
            result = np.concatenate([classify(tree, lo[i:i+64], hi[i:i+64])
                                     for i in range(0, len(lo), 64)])
            found = witness(model, domain, relative, lo, hi)
            fm.require(not np.any((result == -1) & found), "Contradictory exclusion")
            result[found] = 1
            row = dict(family=family, film=model.stock, lots=len(values), relative=int(relative),
                       margin="stress" if wide else "rounding", depth=depth,
                       valid_bands=int(model.valid.sum()), clear_y=f"{clear[0, 1]:.6f}",
                       clear_above_1=int(above[0]), clear_dL=f"{dl:.4f}", clear_da=f"{da:.4f}",
                       clear_db=f"{db:.4f}", clear_de00=f"{de:.4f}")
            for label, selected in (("all", result), ("green", result[greens])):
                row[label + "_n"] = len(selected)
                row[label + "_outside"] = int(np.sum(selected == -1))
                row[label + "_witness"] = int(np.sum(selected == 1))
                row[label + "_unresolved"] = int(np.sum(selected == 0))
            yield row


def run(folder, depth, filters):
    refs = read_targets(folder)
    films = sorted((fm.ASSETS / "profiles").glob("*.json"))
    rows = []
    for path in films:
        if path.stem.startswith("kodak_ektachrome_"):
            family = "E3"
        elif path.stem.startswith("kodak_kodachrome_") or path.stem in ("lab_prism_64", "lab_quartz_25"):
            family = "K3"
        else:
            continue
        if filters and path.stem not in filters:
            continue
        rows.extend(evaluate(path, family, refs[family], depth))
        print(path.stem, rows[-1]["all_outside"], rows[-1]["green_outside"], flush=True)
    fm.require(rows and (not filters or {r["film"] for r in rows} == set(filters)), "Unknown stock")
    return rows


if __name__ == "__main__":
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("folder", type=Path)
    ap.add_argument("report", type=Path)
    ap.add_argument("--film", action="append")
    ap.add_argument("--depth", type=int, choices=range(6), default=5)
    args = ap.parse_args()
    fm.require(args.report.suffix == ".csv", "Use a new .csv report path")
    reports = run(args.folder, args.depth, args.film)
    with args.report.open("x", encoding="utf-8", newline="") as fh:
        w = csv.DictWriter(fh, fieldnames=list(reports[0]), lineterminator="\n")
        w.writeheader()
        w.writerows(reports)
