#!/usr/bin/env python3
"""Condense three complete, same-revision illumination sweeps. GPL-3.0-only.

This joins experiments, not samples. Common masks are selected independently
for scene, camera and print series. Never subtract their median hues.
"""
from __future__ import annotations

import argparse
import csv
from math import isfinite
from pathlib import Path

from film_matrix import require, routes


def read(path, *, intents, steps, link=False, paper=False):
    data = {}
    with path.open(encoding="utf-8", newline="") as fp:
        for row in csv.DictReader(fp):
            key = row["film"], row["medium"], row["intent"], int(row["edr_requested"])
            control = int(row["link"]) if link else None
            x = int(row["quarters" if paper else "thirds"])
            ix = key + (control, x)
            require(ix not in data, f"Duplicate {ix}")
            require(row["intent"] in intents and x in steps, f"Invalid series {ix}")
            n = int(row["green_common"])
            require(0 <= n <= 19 and (n != 0) == bool(row["green_h"]), f"Invalid green mask {ix}")
            for channel in ("gray_dL", "green_h", "gray_da", "gray_db", "gray_L", "position_peak", "link_peak"):
                value = row.get(channel)
                if value:
                    require(isfinite(float(value)), f"Nonfinite {channel}: {ix}")
            if not x:
                require(abs(float(row["gray_dL"])) < 1e-6 and
                        abs(float(row["green_h"] or 0)) < 1e-6, f"Invalid zero {ix}")
            if link and (not x or row["medium"] == "direct"):
                require(float(row["link_peak"]) < 1e-5, f"Print leakage {ix}")
            if "position_peak" in row:
                require(float(row["position_peak"]) < 1e-5, f"Geometry dependence {ix}")
            data[ix] = row
    return data


def build(scene_csv, camera_csv, print_csv):
    stocks, _, defaults = routes()
    keys = [(film, "direct" if direct else paper, edr)
            for film, paper, direct, _ in defaults if stocks[film]["channelModel"] == "color"
            for edr in ([0] if direct else [0, 1])]
    sweeps = []
    for path, intents, steps, link, paper in (
        (scene_csv, ("classic", "balanced", "studio", "observer"), (-6, *range(-3, 4), 6), False, False),
        (camera_csv, ("balanced",), range(-3, 4), True, False),
        (print_csv, ("balanced",), (-4, -1, 0, 1, 4), False, True),
    ):
        rows = read(path, intents=intents, steps=steps, link=link, paper=paper)
        expected = {(f, p, i, e, c, x) for f, p, e in keys if not paper or p != "direct"
                    for i in intents for c in ((0, 1) if link else (None,)) for x in steps}
        require(set(rows) == expected, f"Incomplete or extra routes: {path.name}")
        sweeps.append(rows)
    scene, camera, print_dial = sweeps
    output = []
    for film, medium, edr in sorted(keys):
        base = film, medium, "balanced", edr
        summary = dict(film=film, medium=medium, edr_requested=edr)
        # Negative, neutral and positive controls, same two-link anchor mask.
        counts = {camera[base + (flag, x)]["green_common"] for flag in (0, 1) for x in range(-3, 4)}
        require(len(counts) == 1, f"Camera masks disagree: {base}")
        no_paper = medium == "direct"
        if not no_paper:
            levels = [float(print_dial[base + (None, q)]["gray_L"]) for q in (-4, -1, 0, 1, 4)]
            require(all(a < b for a, b in zip(levels, levels[1:])), f"Paper lightness reversed: {base}")
        for name, trial in (
            ("scene", scene[base + (None, 3)]),
            ("film", camera[base + (0, 3)]),
            ("linked", camera[base + (1, 3)]),
            ("paper", None if no_paper else print_dial[base + (None, 1)]),
        ):
            for col in ("green_common", "green_h", "gray_dL"):
                value = trial[col] if trial else ""
                if value and col != "green_common":
                    value = f"{float(value):.3f}"
                summary[name + "_" + col] = value
        output.append(summary)
    return output


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    for item in ("scene", "camera", "print", "output"):
        cli.add_argument(item, type=Path)
    args = cli.parse_args()
    require(len({path.resolve() for path in vars(args).values()}) == 4, "Expected four distinct files")
    result = build(args.scene, args.camera, args.print)
    with args.output.open("w", encoding="utf-8", newline="") as out:
        writer = csv.DictWriter(out, fieldnames=list(result[0]), lineterminator="\n")
        writer.writeheader()
        writer.writerows(result)
    print(f"{len(result)} route summaries")
