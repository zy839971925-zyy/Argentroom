#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Matched interventions on the actual negative, development and print paths.

This is an attribution experiment, NOT an automatic grade. Input, DIR and
print can interact. No sensitivity curve, exposure recipe or hue is edited.
"""
from __future__ import annotations

import argparse
import csv
import json
from pathlib import Path
import tempfile

import colour
import numpy as np

import film_matrix as fm
import observer_audit as obs
import spectral_audit as a

# A zero bit always means the unaltered Balanced render. "input" replaces
# film exposure with a direct integral, "dir" disables pointwise inhibition,
# "print" changes medium with its own registered neutral filter pack.
BITS = {"input": 1, "dir": 2, "print": 4}
CINEMA = "kodak_2383"
PAPER = "fujifilm_crystal_archive_typeii"


def wrap(x):
    return (x + 180.) % 360. - 180.


def metrics(source, greens, frames, grey):
    """Every contrast gets the same eligible patches, including interactions."""
    fm.require(set(frames) == set(range(8)) and len(greens), "Incomplete factorial")
    fm.require(source.ndim == 2 and source.shape[1] == 3 and
               all(x.shape == source.shape and np.isfinite(x).all()
                   for x in (source, *frames.values())), "Invalid output")
    target = a.lab(source[greens])
    keep = ~a.clipped(source[greens])
    values = {}
    row = dict(greens=len(greens), source_clips=int((~keep).sum()))
    for i in range(8):
        rgb = frames[i][greens]
        lab = a.lab(rgb)
        h = a.angular_shift(lab, target)
        clipped = a.clipped(rgb)
        row[f"clips_{i}"] = int(clipped.sum())
        keep &= ~clipped & np.isfinite(h)
        values[i] = h, lab
    row["common"] = int(keep.sum())

    def report(x):
        return round(float(np.median(x[keep])), 5) if keep.sum() >= 3 else None

    # Finite differences on each matched specimen *before* taking medians.
    # Do not subtract group medians or sum contrasts on different masks.
    h0, lab0 = values[0]
    row["base_h"] = report(h0)
    for name, bit in BITS.items():
        h1, lab1 = values[bit]
        row[name + "_h"] = report(h1)
        row[name + "_delta"] = report(wrap(h1 - h0))
        row[name + "_dL"] = report(lab1[:, 0] - lab0[:, 0])
        neutral = np.stack([frames[i][grey] for i in (0, bit)])
        row[name + "_grey_db"] = (None if a.clipped(neutral).any() else
                                  round(float(np.diff(a.lab(neutral)[:, 2])[0]), 5))
    for name, first, second in (("input_dir", 1, 2), ("input_print", 1, 4), ("dir_print", 2, 4)):
        interaction = wrap(values[first | second][0] - values[first][0] - values[second][0] + h0)
        row[name] = report(interaction)
    row["triple"] = report(wrap(sum(values[i][0] * (1 if i in (1, 2, 4, 7) else -1)
                                    for i in range(8))))
    return row


def reference(illuminant, spectral):
    radiance, prophoto, greens = obs.specimens(illuminant, spectral)
    cmf = obs.read_constant(fm.CPP / "model/spectral.cpp", "kCieCmf1931", (81, 3))
    xyz = radiance @ cmf
    white = colour.XYZ_to_xy(xyz[0])
    source = colour.XYZ_to_RGB(xyz / xyz[0, 1], a.SRGB, white,
                               "CAT16", apply_cctf_encoding=True)
    grey = len(source) - len(a.NEUTRALS) + a.NEUTRALS.index(.18)
    return radiance, prophoto, greens, source, grey


def setting(i, film, paper, other, target):
    op = ("integral_" if i & 1 else "") + ("nodir_" if i & 2 else "") + "cat16_oklch"
    return film, (other if i & 4 else paper), 0, op, *(target if i & 1 else ())


LEVELS = ("off", "50", "75", "100")


def dose_paths(film, paper):
    for amount in LEVELS:
        for mode in ("", "fast_", "preview_"):
            suffix = mode + "cat16_oklch"
            if amount == "off":
                yield (film, paper, 0, "nodir_" + suffix)
            else:
                yield (film, paper, 0, "dirpct_" + suffix, int(amount))


def doses(source, greens, frames, grey):
    # Separate support from the 2×2×2 experiment: only one paper, but all
    # four exact development settings must remain visible. Fast and preview
    # are assessed against Exact across the entire plate, *including* clips.
    fm.require(len(frames) == 12 and
               all(x.shape == source.shape and np.isfinite(x).all() for x in frames),
               "Invalid development series")
    keep = ~a.clipped(source[greens])
    base = a.lab(source[greens])
    h = []
    exacts = frames[::3]
    for x in exacts:
        angle = a.angular_shift(a.lab(x[greens]), base)
        keep &= ~a.clipped(x[greens]) & np.isfinite(angle)
        h.append(angle)
    neutral = np.stack([x[grey] for x in exacts])
    b = a.lab(neutral)[:, 2]
    row = dict(dose_common=int(keep.sum()))
    for i, name in enumerate(LEVELS):
        exact, fast, preview = frames[3*i:3*i+3]
        field = "dir_" + name
        row[field + "_h"] = round(float(np.median(h[i][keep])), 5) if keep.sum() >= 3 else None
        row[field + "_grey_b"] = None if a.clipped(neutral)[i] else round(float(b[i]), 5)
        for mode, other in (("fast", fast), ("preview", preview)):
            delta = colour.delta_E(a.lab(exact), a.lab(other), method="CIE 2000")
            row[field + "_" + mode] = round(float(delta.max()), 6)
    return row


def run(binary, scratch, routes, label, spectral):
    samples = {}
    result = []
    for film, paper, direct, _ in routes:
        fm.require(not direct and paper, "Needs a printed colour negative")
        other = PAPER if paper == CINEMA else CINEMA
        profile = json.loads((fm.ASSETS / "profiles" / (film + ".json")).read_text())
        lamp = profile["info"]["reference_illuminant"]
        if lamp not in samples:
            samples[lamp] = reference(lamp, spectral)
            a.write_input(scratch / lamp, samples[lamp][1])
        radiance, rgb, greens, source, grey = samples[lamp]
        tap = (film, paper, 0, "cat16_film_log_raw")
        exposure, = a.native(binary, scratch / lamp, [tap], len(rgb))
        integral = obs.integral(radiance, profile["data"], exposure[0])
        def fmt(x):
            return tuple("%.9g" % t for t in x.flat)
        target = fmt(integral)
        # Both media and the opposite DIR branch must reproduce their own
        # full native result when our hook supplies the native exposure.
        req = [setting(i, film, paper, other, target) for i in range(8)]
        req += [setting(i, film, paper, other, fmt(exposure)) for i in (1, 7)]
        req.extend(dose_paths(film, paper))
        out = list(a.native(binary, scratch / lamp, req, len(rgb)))
        error = max(np.max(np.abs(out[i] - out[j])) for i, j in ((0, 8), (6, 9)))
        fm.require(error <= 1e-6, f"Hook or exposure semantics changed: {film} {error}")
        data = metrics(source, greens, dict(enumerate(out[:8])), grey)
        dose = out[10:]
        fm.require(np.array_equal(dose[0], out[2]) and np.array_equal(dose[-3], out[0]),
                   "A repeated development changed, or 100% no longer means nominal")
        data.update(doses(source, greens, dose, grey))
        result.append(dict(dataset=label, film=film, lamp=lamp, medium=paper, alternate=other,
                           self_error=float(error), **data))
        if len(result) % 8 == 0:
            print(f"{label}: {len(result)}/{len(routes)}", flush=True)
    return result


def main(args):
    label, spectral = obs.calibration_check(args.reflectances, "leaves" if args.leaves else "validation")
    stocks, _, tiles = fm.routes()
    routes = [r for r in tiles if not r[2] and stocks[r[0]]["channelModel"] == "color"
              and (not args.film or r[0] in args.film)]
    fm.require(routes and (not args.film or {r[0] for r in routes} == set(args.film)),
               "Unknown, silver or reversal film")
    with tempfile.TemporaryDirectory() as folder:
        d = Path(folder)
        binary = args.probe or fm.compile_probe(d, args.jobs, True, "spectral_probe")
        data = run(binary, d, routes, label, spectral)
    with args.csv.open("x", encoding="utf-8", newline="") as fp:
        writer = csv.DictWriter(fp, list(data[0]), lineterminator="\n")
        writer.writeheader()
        writer.writerows(sorted(data, key=lambda r: r["film"]))
    print(f"{label}: {len(data)} films; {sum(r['common'] for r in data)} / "
          f"{sum(r['greens'] for r in data)} common; max self error {max(r['self_error'] for r in data)}")
    print("Model contrasts. No physical film reference. Positive deltas near green point to cyan.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("csv", type=Path)
    parser.add_argument("--probe", type=Path)
    parser.add_argument("--jobs", type=int, default=1)
    parser.add_argument("--film", action="append")
    parser.add_argument("--reflectances", type=Path)
    parser.add_argument("--leaves", action="store_true")
    main(parser.parse_args())
