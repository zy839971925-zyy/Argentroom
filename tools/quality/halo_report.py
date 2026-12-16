#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Compare complete halo_edges runs, including disjoint --select partitions.

CSV channels are encoded sRGB × 255, not linear light. Changed samples refer
only to the recorded row; they are not whole-image change counts.
"""
import argparse
from collections import defaultdict
import csv
from dataclasses import asdict
import json
import math
from pathlib import Path
import re

import numpy as np

from film_matrix import require
from halo_edges import cases, measure


def unique(pairs):
    obj = dict(pairs)
    require(len(obj) == len(pairs), "Duplicate key in case definition")
    return obj


def table(path, columns):
    with path.open(newline="") as f:
        reader = csv.DictReader(f)
        require(reader.fieldnames == columns, f"Unexpected columns: {path}")
        for row in reader:
            require(None not in row and None not in row.values(), f"Ragged row: {path}")
            yield row


def digest(value):
    require(re.fullmatch("[0-9a-f]{64}", value), "Missing SHA-256")
    return value


def read(folders, suite):
    results, executable = {}, None
    for folder in folders:
        manifest = json.loads((folder / "cases.json").read_text(), object_pairs_hook=unique)
        current = digest(manifest["executable"])
        require(executable in (None, current), "Mixed probe builds in one run")
        executable = current
        specs = manifest["tests"]
        require(bool(specs), "Empty run")
        for name, spec in specs.items():
            require(name in suite and spec == asdict(suite[name]), f"Unexpected parameters: {name}")
            require(name not in results, f"Duplicate trial: {name}")
        rows = defaultdict(list)
        for point in table(folder / "profiles.csv", ["name", "distance_px", "r", "g", "b"]):
            require(point["name"] in specs, "Point outside run")
            rows[point["name"]].append([int(point["distance_px"]),
                                        *(float(point[c]) for c in "rgb")])
        keys = ["r1", "r2", "r3", "inner_rise", "peak_excess", "outer_dR", "red_only_px"]
        for summary in table(folder / "summary.csv", ["name", "first_flat", *keys, "source_sha256"]):
            name = summary["name"]
            require(name in specs and name not in results, f"Unexpected or duplicate result: {name}")
            case = suite[name]
            w = case.width
            x, _, r = case.origin
            edge = x if case.step else x + r
            expected = np.arange(max(-4, -edge), min(w - edge, w // 6 + 1))
            data = np.asarray(rows[name], dtype=float)
            require(len(data) == len(expected) and np.array_equal(data[:, 0], expected),
                    f"Bad distances or short profile: {name}")
            rgb = data[:, 1:]
            require(np.all((rgb >= 0.) & (rgb <= 255.)), f"Bad sRGB: {name}")
            foot = max(1, math.ceil(case.ramp * w / 2))
            require(int(summary["first_flat"]) == foot, f"Wrong foot: {name}")
            stats = measure(expected, rgb, foot)
            for key in keys:
                require(math.isclose(float(summary[key]), stats[key], abs_tol=1e-8, rel_tol=1e-8),
                        f"Wrong {key}: {name}")
            results[name] = digest(summary["source_sha256"]), stats, rgb, foot
        require(specs.keys() <= results.keys(), f"Missing result in {folder}")
    require(results.keys() == suite.keys(), "Incomplete suite")
    return executable, results


def compare(before, after, suite):
    for name, trial in suite.items():
        source, old, a, foot = before[name]
        new_source, new, b, _ = after[name]
        require(source == new_source, f"Different source: {name}")
        peak = np.abs(a - b).max(axis=1)
        control = trial.ev < 0 or not trial.amount or not trial.sharpen or trial.film != "cinestill_800t"
        require(not control or not np.any(peak), f"Changed control: {name}")
        row = dict(case=name, width=trial.width, first_flat=foot)
        for label, stats in [("old", old), ("new", new)]:
            for metric in ("r1", "r2", "r3", "inner_rise"):
                row[f"{label}_{metric}"] = f"{stats[metric]:.3f}"
        row["max_abs_rgb"] = f"{peak.max():.3f}"
        row["changed_samples"] = np.count_nonzero(peak)
        row["source_sha256"] = source
        yield row


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--before", type=Path, nargs="+", required=True)
    cli.add_argument("--after", type=Path, nargs="+", required=True)
    cli.add_argument("--out", type=Path, required=True)
    cli.add_argument("--extended", action="store_true")
    cli.add_argument("--large", action="store_true")
    args = cli.parse_args()
    suite = {c.name: c for c in cases(args.extended, args.large)}
    old_sha, old = read(args.before, suite)
    new_sha, new = read(args.after, suite)
    rows = list(compare(old, new, suite))
    with args.out.open("x", newline="") as out:
        writer = csv.DictWriter(out, fieldnames=list(rows[0]), lineterminator="\n")
        writer.writeheader()
        writer.writerows(rows)
    print(f"Before {old_sha}\nAfter  {new_sha}\nPaired {len(rows)} cases.")
    for name in suite:
        if new[name][1]["inner_rise"] > old[name][1]["inner_rise"] + .01:
            print(f"Inspect {name}: increased inner rise.")


if __name__ == "__main__":
    main()
