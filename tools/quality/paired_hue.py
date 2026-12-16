#!/usr/bin/env python3
"""Do not compare selectively censored hue statistics. GPL-3.0-only.

Look at the *same* coloured patches for every path within a film. These
are source-relative colour displacements, not errors against physical film.
"""
from __future__ import annotations

import argparse
from pathlib import Path
import tempfile

import numpy as np

import colour_intents as ci
import film_matrix as fm
import spectral_audit as a


# Difference between adjacent ablations through Balanced isolates one
# control at a time. Observer and Studio each compare against Balanced.
PATHS = {**dict(classic=ci.OPTIONS["classic"], knee="oklch", xy="xy_oklch"),
         **{name: op for name, op in ci.OPTIONS.items() if name != "classic"}}


def compare(keys, reference, rendered):
    fm.require(rendered and all(x.shape == reference.shape for x in rendered.values())
               and reference.shape == (len(keys), 3), "Invalid stimulus dimensions")
    fm.require(all(np.isfinite(x).all() for x in (reference, *rendered.values())),
               "Nonfinite stimulus")
    ref = a.lab(reference)
    hues = {k: a.angular_shift(a.lab(x), ref) for k, x in rendered.items()}
    clips = {k: a.clipped(x) for k, x in rendered.items()}
    eligible = ~a.clipped(reference)
    for k in rendered:
        eligible &= ~clips[k] & np.isfinite(hues[k])
    result = []
    for group in ("green", "yellow", "skin"):
        subset = np.array([key[2] == group for key in keys], dtype=bool)
        use = subset & eligible
        row = dict(group=group, total=int(subset.sum()), common=int(use.sum()))
        for k in rendered:
            v = hues[k][use]
            row[k + "_dH"] = a.median(v)
            row[k + "_abs_dH"] = a.median(np.abs(v))
            row[k + "_output_clips"] = int((subset & clips[k]).sum())
        result.append(row)
    return result


def run(binary, scratch, *, observe=None):
    keys, raw, source = a.fixture()
    patches = scratch / "raw.txt"
    a.write_input(patches, raw)
    films, _, tiles = fm.routes()
    routes = [r for r in tiles if films[r[0]]["channelModel"] == "color"]
    data = []
    for offset in range(0, len(routes), 8):
        batch = routes[offset:offset + 8]
        requests = [(*route[:3], op) for route in batch for op in PATHS.values()]
        iterator = iter(a.native(binary, patches, requests, len(raw)))
        for film, paper, direct, _ in batch:
            outputs = {key: next(iterator) for key in PATHS}
            records = compare(keys, source, outputs)
            medium = "direct" if direct else paper
            if observe is not None:
                observe(film, medium, keys, source, outputs, records)
            for record in records:
                data.append(dict(film=film, output=medium, **record))
        print("Processed", len(data) // 3, "colour stocks", flush=True)
    return data


def describe(rows):
    for group in ("green", "yellow", "skin"):
        data = [r for r in rows if r["group"] == group]
        rated = [r for r in data if r["common"] >= 3]
        print(group, "rated films with ≥3 common patches", len(rated), "/", len(data),
              "total common", sum(r["common"] for r in data), "/", sum(r["total"] for r in data))
        if not rated:
            continue
        for path in PATHS:
            v = np.array([r[path + "_dH"] for r in rated])
            av = np.array([r[path + "_abs_dH"] for r in rated])
            clips = sum(r[path + "_output_clips"] for r in data)
            print(f"  {path}: signed median {np.median(v):.4f}°; absolute median {np.median(av):.4f}°; "
                  f"medians <−5° {int((v < -5).sum())}, >5° {int((v > 5).sum())}; output clips {clips}")


def main(args):
    with tempfile.TemporaryDirectory() as folder:
        scratch = Path(folder)
        binary = args.probe or fm.compile_probe(scratch, args.jobs, True, "spectral_probe")
        rows = run(binary, scratch)
        ci.write_rows(args.csv, rows)
        describe(rows)


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("csv", type=Path)
    cli.add_argument("--probe", type=Path)
    cli.add_argument("--jobs", type=int, default=1)
    main(cli.parse_args())
