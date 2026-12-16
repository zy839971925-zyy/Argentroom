#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Pair Ultra and Lumen on the same negative, input, route and output mode.

This is a model-response diagnostic, not a fit to a photograph. Does not
change selection, the historical foliage book, or the source paper.
"""
from __future__ import annotations

import argparse
import csv
from pathlib import Path
import tempfile

import colour
import numpy as np

import film_matrix as fm
import proof_strip as proof
import spectral_audit as audit

PAPERS = ("kodak_ultra_endura", "lab_lumen_40")
MODES = {"exact": "", "fast": "fast_", "preview": "preview_"}
RAMP = (-12, -9, -6, -4, -3, -2, -1, 0, 1, 2, 3, 4, 5, 6, 8)


def negative_rows(probe, patch):
    films, _ = proof.catalogue()
    records, _, _ = fm.routes()
    fm.require(len(films) == 74 and all(records[p]["stage"] == "printing" and
               records[p]["channelModel"] == "color" for p in PAPERS), "Revisit paired panel")
    ids, chart, ref = audit.fixture()
    areas = np.array([x[2] for x in ids])
    n = len(chart)
    # Off-chart, equal-channel ProPhoto. Probe has no frame-dependent meter,
    # sharpening, glare, grain or spatial neighbours.
    ramp = np.repeat((.18 * np.exp2(RAMP))[:, None], 3, axis=1)
    raw = np.concatenate([chart, ramp.astype(np.float32)])
    audit.write_input(patch, raw)
    for i, film in enumerate(films):
        calls = [(film, p, 0, prefix + v) for v in proof.PATHS.values()
                 for p in PAPERS for prefix in MODES.values()]
        seq = iter(audit.native(probe, patch, calls, len(raw)))
        for path in proof.PATHS:
            out = {p: {m: next(seq) for m in MODES} for p in PAPERS}
            exact = {p: out[p]["exact"][:n] for p in PAPERS}
            metrics = proof.summarize(areas, ref, exact)
            for paper, frames in out.items():
                base = frames["exact"]
                lstar = audit.lab(base[n:])[:, 0]
                row = dict(film=film, path=path, paper=paper, **metrics[paper],
                           n=n, ramp=len(RAMP), clips=int(audit.clipped(base[:n]).sum()),
                           dark=lstar[0], mid=lstar[RAMP.index(0)], bright=lstar[-1],
                           step_min=float(np.diff(lstar).min()))
                for mode in ("fast", "preview"):
                    rgb = frames[mode]
                    errs = colour.delta_E(audit.lab(base), audit.lab(rgb), method="CIE 2000")
                    fm.require(np.isfinite(errs).all(), "Nonfinite colour errors")
                    worst = int(errs.argmax())
                    label = ":".join(ids[worst][:2]) if worst < n else f"ramp:{RAMP[worst - n]}"
                    row.update({mode + "_max": float(errs[worst]),
                                mode + "_at": label,
                                mode + "_over1": int((errs > 1).sum()),
                                mode + "_clip": int((audit.clipped(base) != audit.clipped(rgb)).sum())})
                # Quantize at the same boundary used for replaying a local
                # paired.csv so aggregation never needs hidden precision.
                yield {k: round(float(v), 7) if isinstance(v, (float, np.floating)) else v
                       for k, v in row.items()}
        if (i+1) % 8 == 0 or i+1 == len(films):
            print(f"{film}: {i + 1}/{len(films)}", flush=True)


def export(path, rows):
    with path.open("x", encoding="utf-8", newline="") as fh:
        writer = csv.DictWriter(fh, fieldnames=list(rows[0]), lineterminator="\n")
        writer.writeheader()
        for row in rows:
            writer.writerow({k: round(float(v), 7) if isinstance(v, (float, np.floating)) else v
                             for k, v in row.items()})


def summarize(rows, expected):
    fm.require(len(rows) == 74 * len(PAPERS) * len(proof.PATHS), "Wrong row count")
    films = {r["film"] for r in rows}
    fm.require(len(films) == 74 and films == set(expected), "Wrong film inventory")
    for row in rows:
        fm.require((row["n"], row["ramp"]) == (132, len(RAMP)), "Wrong plate sizes")
        for label in proof.GROUPS:
            fm.require(0 <= row[label + "_n"] <= row["n"] - row[label + "_clips"] <= row["n"],
                       "Impossible patch support")
        for mode in ("fast", "preview"):
            peak, over = row[mode+"_max"], row[mode+"_over1"]
            fm.require(0 <= over <= row["n"] + len(RAMP) and np.isfinite(peak) and 0 <= peak and
                       (peak > 1) == (over > 0), "Inconsistent render errors")
    result = []
    for path in proof.PATHS:
        pairs = {}
        for p in PAPERS:
            group = [r for r in rows if r["path"] == path and r["paper"] == p]
            fm.require(len(group) == 74 and {r["film"] for r in group} == films, "Missing film")
            pairs[p] = {r["film"]: r for r in group}
        for film in films:
            for label in proof.GROUPS:
                fm.require(len({pairs[p][film][label + "_n"] for p in PAPERS}) == 1,
                           "Unpaired channel support")
        for p in PAPERS:
            group = list(pairs[p].values())
            # Equal weight for each negative. Keep grey control separate from hue.
            summary = dict(path=path, paper=p, films=len(group),
                           points=sum(r["n"] for r in group), clips=sum(r["clips"] for r in group),
                           ramp=sum(r["ramp"] for r in group))
            for label in proof.GROUPS:
                for field in ("_n", "_clips"):
                    key = label + field
                    summary[key] = sum(r[key] for r in group)
            for field in ("green_h", "green_abs", "green_c", "green_l", "skin_abs",
                          "yellow_abs", "neutral_ab", "dark", "mid", "bright"):
                vals = [r[field] for r in group if r[field] is not None]
                fm.require(np.isfinite(vals).all(), "Nonfinite report cell")
                summary[field] = float(np.median(vals)) if vals else None
                summary[field + "_films"] = len(vals)
            summary["min_step"] = min(r["step_min"] for r in group)
            for mode in ("fast", "preview"):
                peak = max(group, key=lambda r: r[mode+"_max"])
                summary[mode+"_max"] = peak[mode+"_max"]
                summary[mode+"_at"] = peak["film"] + "/" + peak[mode+"_at"]
                for suffix in ("_over1", "_clip"):
                    summary[mode+suffix] = sum(r[mode+suffix] for r in group)
            result.append(summary)
    return result


def differences(rows):
    """Aggregate *paired* shifts, not a difference of two aggregate medians."""
    reference, study = PAPERS
    result = []
    for path in proof.PATHS:
        cells = {p: {r["film"]: r for r in rows if r["paper"] == p and r["path"] == path}
                 for p in PAPERS}
        fm.require(len(cells[reference]) == 74 and cells[reference].keys() == cells[study].keys(),
                   "Incomplete pair list")
        for metric in ("green_abs", "green_l", "green_c", "skin_abs", "yellow_abs", "neutral_ab"):
            shifts = []
            for film in sorted(cells[reference]):
                x, y = (cells[p][film][metric] for p in PAPERS)
                fm.require((x is None) == (y is None), "Asymmetric metric support")
                if x is not None:
                    shifts.append(y - x)
            result.append(dict(path=path, metric=metric, n=len(shifts),
                               lower=sum(d < 0 for d in shifts), higher=sum(d > 0 for d in shifts),
                               equal=sum(d == 0 for d in shifts),
                               median_change=float(np.median(shifts)) if shifts else None))
    return result


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("directory", type=Path)
    ap.add_argument("--probe", type=Path)
    ap.add_argument("--jobs", type=int, default=1)
    args = ap.parse_args()
    fm.require(not args.directory.exists() and args.jobs > 0, "Use new directory and positive job count")
    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp)
        probe = args.probe or fm.compile_probe(root, args.jobs, True, "spectral_probe")
        rows = list(negative_rows(probe, root / "patches"))
    compact = summarize(rows, proof.catalogue()[0])
    args.directory.mkdir(parents=True)
    export(args.directory / "paired.csv", rows)
    export(args.directory / "paper-lumen.csv", compact)
    export(args.directory / "paper-pairs.csv", differences(rows))


if __name__ == "__main__":
    main()
