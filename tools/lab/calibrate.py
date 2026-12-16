#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Solve Film Lab negative filter packs using the production print engine.

Fit a neutral output at the input 18% grey anchor, with C held at zero.
The print's density, shoulder, shadow crossover and paper white remain its own.
This models an enlarger adjustment, not a display hue rotation.
"""
from __future__ import annotations

import argparse
import json
import math
from pathlib import Path
import shutil
import subprocess
import tempfile

import build_profiles as lab
import lumen
from sensitometry import ASSETS, require


NEGATIVES = ("lab_altitude_d", "lab_nocturne_t")
FILE = lab.HERE / "neutral_packs.json"
FILTER = Path("filters/neutral_print_filters.json")
TOL = 2e-5  # absolute maximum sRGB channel difference for the 18% patch


class Engine:
    def __init__(self, probe: Path, assets: Path, scratch: Path):
        self.assets = assets
        patches = scratch / "neutrals.txt"
        patches.write_text("3\n0.09 0.09 0.09\n0.18 0.18 0.18\n0.36 0.36 0.36\n")
        self.command = [str(probe.resolve()), str(assets.resolve()), str(patches)]

    def render(self, requests):
        """The JSON is C/M/Y. The probe takes Y/M/C in enlarger-control order."""
        lines = [
            f"{film} {paper} 0 " + ("exact" if pack is None else
                ("grade " if len(pack) == 4 else "pack ") +
                " ".join("%.9g" % v for v in (*reversed(pack[:3]), *pack[3:]))) + "\n"
            for film, paper, pack in requests
        ]
        result = subprocess.run(self.command, text=True, check=True, input="".join(lines),
                                stdout=subprocess.PIPE, timeout=600)
        rows = result.stdout.splitlines()
        require(len(requests) == len(rows), "Truncated engine result")
        out = []
        for line, request in zip(rows, requests):
            fields = line.split()
            require(fields[:2] == list(request[:2]) and len(fields) == 14, "Probe out of sync")
            values = [float(x) for x in fields[5:]]
            require(all(math.isfinite(x) for x in values), "Non-finite channel")
            out.append(values)
        return out


def residual(values):
    r, g, b = values[3:6]
    require(.03 < min(r, g, b) and max(r, g, b) < .97, "Gray anchor clipped")
    return r - g, b - g


def step(base, magenta, yellow, h):
    r, b = residual(base)
    rm, bm = residual(magenta)
    ry, by = residual(yellow)
    a, c = (rm - r) / h, (bm - b) / h
    u, v = (ry - r) / h, (by - b) / h
    det = a * v - c * u
    require(abs(det) > 1.e-9, "Insufficient filter response")
    dm, dy = (u * b - v * r) / det, (c * r - a * b) / det
    # Avoid stepping out of a paper's local response surface.
    scale = min(1., 20. / max(1., abs(dm), abs(dy)))
    return scale * dm, scale * dy


def spread(values):
    return max(values[3:6]) - min(values[3:6])


def solve(engine, *, print_study=False):
    db = lab.read(engine.assets / FILTER)
    if print_study:
        packs = {(f, lumen.KEY): db[lumen.KEY]["TH-KG3"][f] for f in sorted(lumen.negatives(engine.assets))}
    else:
        packs = {(f, p): db[p]["TH-KG3"][f] for p in db
                 if p not in (lab.LAB_SILVER, lab.SILVER, "lab_carbon_print", lumen.KEY)
                 for f in NEGATIVES}
    live = list(packs)
    for iteration in range(10):
        rows = []
        h = .15 if iteration < 3 else .035
        for pair in live:
            _, m, y = packs[pair]
            rows.extend([(*pair, [0., m, y]), (*pair, [0., m+h, y]), (*pair, [0., m, y+h])])
        out = iter(engine.render(rows))
        pending, errors = [], []
        for pair in live:
            base, magenta, yellow = next(out), next(out), next(out)
            errors.append(spread(base))
            if errors[-1] < TOL / 5:
                continue
            dm, dy = step(base, magenta, yellow, h)
            _, m, y = packs[pair]
            packs[pair] = [0, round(m + dm, 5), round(y + dy, 5)]
            require(all(0. <= x <= 170. for x in packs[pair]), f"Filter range exceeded: {pair}")
            pending.append(pair)
        print(f"pass {iteration}: max spread {max(errors):.7g}, {len(pending)} pending", flush=True)
        if not pending:
            break
        live = pending
    require(not pending, f"Neutral solution did not converge: {pending}")
    result = {}
    for (f, p), values in packs.items():
        result.setdefault(p, {})[f] = values
    return result


def check(engine, packs, compare_database=True):
    requests = [(f, p, values) for p, films in packs.items() for f, values in films.items()]
    rows = engine.render(requests)
    for (f, p, _), row in zip(requests, rows):
        require(spread(row) <= TOL, f"Neutral drift: {f}/{p}")
        require(all(.05 < x < .95 for x in row[3:6]), f"Gray clipping: {f}/{p}")
        require(all(a < b for a, b in zip(row, row[3:])), f"Tone inversion: {f}/{p}")
    if compare_database:
        replay = engine.render([(f, p, None) for f, p, _ in requests])
        require(max(abs(a-b) for x, y in zip(rows, replay) for a, b in zip(x, y)) <= TOL,
                "Database replay mismatch")
    print(f"{len(requests)} pairs, peak spread {max(map(spread, rows)):.7g} sRGB")


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--probe", type=Path, required=True, help="Host build of spectral_probe")
    ap.add_argument("--lumen", action="store_true", help="All printed colour negatives on Lumen only")
    group = ap.add_mutually_exclusive_group(required=True)
    group.add_argument("--check", action="store_true", help="Read installed assets; do not write.")
    group.add_argument("--solve", action="store_true", help="Update the selected printer calibration table only.")
    args = ap.parse_args()
    table = lumen.FILE if args.lumen else FILE
    with tempfile.TemporaryDirectory() as run:
        scratch = Path(run)
        if args.check:
            check(Engine(args.probe, ASSETS, scratch), lab.read(table)["packs"])
        else:
            folder = scratch / "assets"
            shutil.copytree(ASSETS, folder)
            for path, blob in lab.build(seeds=True).items():
                if path != lab.PHONE:
                    (folder / path.relative_to(ASSETS)).write_bytes(blob)
            engine = Engine(args.probe, folder, scratch)
            packs = solve(engine, print_study=args.lumen)
            check(engine, packs, compare_database=False)
            table.write_bytes(lab.encode(dict(
                calibration="Neutral sRGB output at linear ProPhoto D50 grey 0.18; classic, no spatial effects",
                unit="CC", order=["C", "M", "Y"], packs=packs), indent=2))


if __name__ == "__main__":
    main()
