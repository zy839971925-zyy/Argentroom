#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Do the two print profiles still differ on a spatial green photograph?"""
from __future__ import annotations

import argparse
import hashlib
import os
from pathlib import Path
import tempfile

import numpy as np

import film_matrix as fm
import foliage_photo as leaf
import paper_lumen as panel
import photo_pair as photo


FILMS = ("cinestill_800t", "kodak_portra_400")


def matched(probe, folder, rgba, ref, film, *, resume=False):
    fm.require(film in FILMS, "Use the registered green-photo pair")
    common = dict(width=4000, height=2248, box=8, film=film, direct=0, intent="balanced",
                  texture="clean", passes=1, halo=1, probe=photo.digest(probe),
                  source=leaf.LEAF_SHA256, threads=1, decoded=hashlib.sha256(rgba).hexdigest(),
                  catalogue=photo.digest(fm.ROOT / "tools/lab/catalogue.csv"),
                  filters=photo.digest(fm.ASSETS / "filters/neutral_print_filters.json"))
    images = {}
    for paper in panel.PAPERS:
        dest = folder / (film + "-" + paper)
        dest.mkdir(exist_ok=True)
        for mode in panel.MODES:
            rgb, _, _ = photo.render(probe, dest, rgba, dict(common, paper=paper), mode, cache=resume)
            fm.require(rgb.shape == ref.shape and np.isfinite(rgb).all(), "Bad plate")
            images[paper, mode] = rgb
    count, stats = leaf.summarize(ref, images)
    for paper in panel.PAPERS:
        row = dict(film=film, paper=paper, source_green=count)
        exact = images[paper, "exact"]
        for mode in panel.MODES:
            row.update({mode + "_" + k: v for k, v in stats[paper, mode].items()})
            if mode != "exact":
                diff = photo.excursions(exact, images[paper, mode], True)
                for key in ("max_de00", "gt1", "gt2", "gt5"):
                    row[mode + "_" + key] = diff["full_" + key]
        yield row


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("csv", type=Path)
    ap.add_argument("--photo", required=True, type=Path)
    ap.add_argument("--probe", type=Path)
    ap.add_argument("--keep", type=Path, help="Store the local photo renders and checksums")
    args = ap.parse_args()
    fm.require(args.csv.suffix == ".csv" and not args.csv.exists(), "Use a new report path")
    os.environ["SPK_NUM_THREADS"] = "1"
    rgba, ref = leaf.reference(args.photo, 8)
    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp)
        folder = args.keep or root
        folder.mkdir(parents=True, exist_ok=True)
        probe = args.probe or fm.compile_probe(root, 1, True, "photo_pair")
        rows = []
        for film in FILMS:
            for row in matched(probe, folder, rgba, ref, film, resume=args.keep is not None):
                print(film, row["paper"], row["exact_green_n"], row["exact_green_h"], flush=True)
                rows.append(row)
        panel.export(args.csv, rows)


if __name__ == "__main__":
    main()
