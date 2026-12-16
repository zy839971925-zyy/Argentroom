#!/usr/bin/env python3
"""Summarise four direct-integral probes; never pool overlapping reflectances.

One vote per stock. Absolute hue errors use the same patch mask for all
four input transforms; counts and signed medians remain visible. No
physical film was measured. GPL-3.0-only.
"""
from __future__ import annotations

import argparse
import csv
from pathlib import Path
from statistics import median

import film_matrix as fm
from film_matrix import require
from stock_report import finite, read

# Accepted reflectances, then source green counts under D55 and T, respectively.
SPLITS = {
    "Morimoto-2021-validation": (307, 34, 28),
    "Morimoto-2021-leaves": (70, 31, 28),
    "CIE2017": (99, 14, 10),
    "Griffith-2023-tuning": (117, 108, 99),
}
PATHS = ("legacy", "xy", "cat16", "fit")


def expected():
    catalogue, _, routes = fm.routes()
    ledger = list(read(fm.ROOT / "tools/lab/catalogue.csv"))
    refs = {r["id"]: r["reference"] for r in ledger}
    require(len(refs) == len(ledger) and set(refs) == set(catalogue), "Stale provenance ledger")
    return {f: (p, str(d), refs[f]) for f, p, d, _ in routes if catalogue[f]["channelModel"] == "color"}


def count(row, key, maximum):
    n = int(row[key])
    require(0 <= n <= maximum, f"{row['film']}: invalid {key} count")
    return n


def checked(row, route):
    f = row["film"]
    ref = row["reference"]
    require((row["paper"], row["direct"], ref) == route and ref in ("T", "D55"),
            f"{f}: mismatched print, direct scan or illuminant")
    require(row["scanner"] == "oklch" and row["dataset"] in SPLITS, f"{f}: unknown comparison")
    total, daylight, tungsten = SPLITS[row["dataset"]]
    green = tungsten if ref == "T" else daylight
    require((int(row["samples"]), int(row["green_samples"])) == (total, green),
            f"{f}: wrong source patch count")
    reference_clips = count(row, "reference_green_clips", green)
    common = count(row, "common_green_n", green - reference_clips)
    r = dict(dataset=row["dataset"], film=f, paper=row["paper"], direct=row["direct"],
             reference=ref, samples=total, greens=green, common=common, ref_clips=reference_clips)
    for tag in PATHS:
        k = tag + "_"
        valid = count(row, k + "green_valid", green)
        clips = count(row, k + "green_clipped", green)
        require(common <= min(valid, green - clips), f"{f}: invalid {k}hue mask")
        r[k + "clips"] = clips
        for name in ("green_rms_ev", "mean_de00", "p95_de00"):
            r[k + name] = finite(row[k + name], 0, 200)
        for name in ("bias", "abs"):
            value = row[k + "common_green_" + name]
            if not common:
                require(value == "", f"{f}: hue on empty mask")
            r[k + name] = finite(value, -180 if name == "bias" else 0, 180) if common else None
        if common:
            require(abs(r[k + "bias"]) <= r[k + "abs"] + 1e-8, f"{f}: inconsistent hue magnitude")
    for name, limit in (("peak_change_ev", .405), ("neutral_delta_ev", .00002),
                        ("fast_max_layer_ev", 1), ("fast_fit_max_de00", 200)):
        r[name] = finite(row[name], 0, limit)
    return r


def collect(groups, routes):
    data = {}
    for rows in groups:
        films = {}
        label = None
        for row in rows:
            if label is None:
                label = row["dataset"]
            require(label == row["dataset"], "Mixed datasets")
            key = row["film"]
            require(key in routes and key not in films, f"Unknown or duplicate stock: {key}")
            films[key] = checked(row, routes[key])
        require(films.keys() == routes.keys(), f"{label}: incomplete stock set")
        require(label not in data, f"Duplicate dataset: {label}")
        data[label] = [films[f] for f in sorted(films)]
    require(data.keys() == SPLITS.keys(), "Provide exactly the four registered datasets")
    return data


def describe(label, rows):
    use = [r for r in rows if r["common"] >= 3]
    print(label, "stocks", len(rows), "with >=3 matched greens", len(use),
          "matched observations", sum(r["common"] for r in use), "/", sum(r["greens"] for r in rows))
    for name in ("mean_de00", "green_rms_ev", "abs", "bias"):
        group = use if name in ("abs", "bias") else rows
        if not group:
            continue
        medians = [median(r[t + "_" + name] for r in group) for t in PATHS]
        wins = sum(r["fit_" + name] < r["xy_" + name] for r in group)
        print(name, "legacy/xy/cat16/fit", *(f"{v:.4f}" for v in medians),
              "" if name == "bias" else f"fit lower than xy: {wins}/{len(group)}")
    for f in ("D55", "T"):
        exc = [r["film"] for r in use if r["reference"] == f and r["fit_abs"] >= r["xy_abs"]]
        print(f, "fit not lower by matched absolute hue:", ", ".join(exc) or "none")


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("sources", nargs=4, type=Path)
    cli.add_argument("out", type=Path)
    args = cli.parse_args()
    data = collect((read(p) for p in args.sources), expected())
    args.out.parent.mkdir(exist_ok=True, parents=True)
    with args.out.open("w", encoding="utf-8", newline="") as out:
        writer = csv.DictWriter(out, next(iter(data.values()))[0].keys(), lineterminator="\n")
        writer.writeheader()
        for label in SPLITS:
            describe(label, data[label])
            for row in data[label]:
                writer.writerow({k: f"{v:.7g}" if isinstance(v, float) else v for k, v in row.items()})


if __name__ == "__main__":
    main()
