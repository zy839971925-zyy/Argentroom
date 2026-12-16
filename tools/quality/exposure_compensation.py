#!/usr/bin/env python3
"""Camera exposure dial ≠ scene light: test print coupling on an invariant chart.

GPL-3.0-only. Product Exact CPU, metering and spatial stages disabled. Negative
stocks use their ordinary medium; positive stocks take the direct scan path.
"""
from __future__ import annotations

import argparse
from pathlib import Path
import tempfile

import numpy as np

import colour_intents as ci
import film_matrix as fm
import spectral_audit as a

BRACKET = (-3, -2, -1, 0, 1, 2, 3)
ZERO = BRACKET.index(0)


def measure(ids, rgb, direct):
    """Preselect the same samples for both print-link settings at all seven stops."""
    fm.require(rgb.shape == (2, len(BRACKET), len(ids), 3) and np.isfinite(rgb).all(),
               "Expected finite RGB at every camera step")
    # A linked mid-grey and unlinked mid-grey must coincide at zero EV. A
    # bypassed print stage should ignore its link flag everywhere, not just at 0.
    peak = np.max(np.abs(rgb[1] - rgb[0]), axis=(1, 2))
    fm.require(peak[ZERO] < 1e-5, f"Link changes zero-stop chart: {peak[ZERO]}")
    fm.require(not direct or peak.max() < 1e-5, f"Print leaked into slide scan: {peak.max()}")
    lab = a.lab(rgb)
    gray = ids.index(("linear", "grey_0.18", "grey"))
    high = ids.index(("linear", "grey_0.90", "grey"))
    low = ids.index(("linear", "grey_0.60", "grey"))
    delta = a.angular_shift(lab, lab[:, ZERO:ZERO + 1])
    limits = a.clipped(rgb)
    common = (~limits & np.isfinite(delta)).all(axis=(0, 1))
    rows = []
    for link in (0, 1):
        for i, thirds in enumerate(BRACKET):
            dl, da, db = lab[link, i, gray] - lab[link, ZERO, gray]
            row = dict(link=link, thirds=thirds, link_peak=float(peak[i]),
                       gray_dL=float(dl), gray_da=float(da), gray_db=float(db),
                       upper_gap=float(lab[link, i, high, 0] - lab[link, i, low, 0]))
            for group in ("green", "yellow", "skin"):
                mask = np.array([key[2] == group for key in ids], dtype=bool)
                use = mask & common
                row[group + "_total"] = int(mask.sum())
                row[group + "_limits"] = int((mask & limits[link, i]).sum())
                row[group + "_common"] = int(use.sum())
                row[group + "_h"] = a.median(delta[link, i, use])
                row[group + "_absolute_h"] = a.median(np.abs(delta[link, i, use]))
            rows.append(row)
    return rows


def print_rows(ids, outputs):
    """Same source, camera at zero, same neutral filtration and compensation.

    Require a strict brightness response on the 18% card, not merely a change
    somewhere in the chart. Print brightness uses the reverse sign from dose.
    """
    lab = a.lab(outputs)
    gray = ids.index(("linear", "grey_0.18", "grey"))
    fm.require(outputs.shape == (5, len(ids), 3) and np.isfinite(outputs).all(),
               "Expected five finite print charts")
    fm.require(np.all(np.diff(lab[:, gray, 0]) > 0), "Non-increasing 18% print lightness")
    anchor = lab[2]
    delta = a.angular_shift(lab, anchor)
    limits = a.clipped(outputs)
    use = np.array([key[2] == "green" for key in ids]) & (~limits & np.isfinite(delta)).all(axis=0)
    for i, quarters in enumerate((-4, -1, 0, 1, 4)):
        yield dict(quarters=quarters, print_dose=2 ** (-quarters / 4),
                   gray_L=float(lab[i, gray, 0]), gray_dL=float(lab[i, gray, 0] - anchor[gray, 0]),
                   green_common=int(use.sum()), green_h=a.median(delta[i, use]))


def run(binary, scratch, intent="balanced", subset=None, paper_dial=False):
    ids, raw, _ = a.fixture()
    path = scratch / "camera.txt"
    a.write_input(path, raw)
    films, _, tiles = fm.routes()
    routes = [r for r in tiles if films[r[0]]["channelModel"] == "color"]
    if subset is not None:
        fm.require(set(subset) <= {r[0] for r in routes}, "Expected a known colour film")
        routes = [r for r in routes if r[0] in subset]
    if paper_dial:
        routes = [r for r in routes if not r[2]]
        fm.require(routes and (subset is None or set(subset) == {r[0] for r in routes}),
                   "Select a colour film with a print path")
    rows = []
    for film, paper, direct, _ in routes:
        for edr in ([0] if direct else [0, 1]):
            if paper_dial:
                op = ("edr_" if edr else "") + "paperstep_" + ci.OPTIONS[intent]
                requests = [(film, paper, direct, op, q) for q in (-4, -1, 0, 1, 4)]
                outputs = np.stack(list(a.native(binary, path, requests, len(ids))))
                for result in print_rows(ids, outputs):
                    rows.append(dict(film=film, medium=paper, intent=intent, edr_requested=edr, **result))
                continue
            op = ("edr_" if edr else "") + "camera_" + ci.OPTIONS[intent]
            requests = [(film, paper, direct, op, third, link)
                        for link in (0, 1) for third in BRACKET]
            images = np.stack(list(a.native(binary, path, requests, len(ids))))
            for result in measure(ids, images.reshape(2, len(BRACKET), len(ids), 3), direct):
                rows.append(dict(film=film, medium="direct" if direct else paper,
                                 intent=intent, edr_requested=edr, **result))
        print(film, len(rows), flush=True)
    return rows


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("csv", type=Path)
    cli.add_argument("--probe", type=Path)
    cli.add_argument("--jobs", type=int, default=1)
    cli.add_argument("--film", action="append")
    cli.add_argument("--intent", choices=ci.OPTIONS, default="balanced")
    cli.add_argument("--paper-dial", action="store_true", help="Test print brightness instead of film EV")
    args = cli.parse_args()
    with tempfile.TemporaryDirectory() as area:
        work = Path(area)
        probe = args.probe or fm.compile_probe(work, args.jobs, True, "spectral_probe")
        ci.write_rows(args.csv, run(probe, work, args.intent, args.film, args.paper_dial))
