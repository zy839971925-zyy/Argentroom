#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Pack the published, reproducible stock table for the offline curve inspector.

A changed emulsion, print, observer fit, or reference strip requires a new
native run and review. Never silently pair old statistics to a new profile.
"""
from __future__ import annotations

import argparse
import csv
import hashlib
import json
from pathlib import Path

import stock_plate


ROOT = stock_plate.ROOT
DATA = ROOT / "docs/data/stock-chips.csv"
AUDIT = ROOT / "docs/data/colour-audit.csv"
PER_PATH = "bf4741bad94b6f54a9a04b34f68d179c675e08bd3a47b2faca65a5f8badb568b"
APP = ROOT / "app/src/main/assets/silverphase"
INPUTS = ROOT / "engine/spektra-core/src/main/assets/spektra"
NOTES = APP / "curve_sources.json"
OUT = APP / "green_proofs.json"
FIXTURE = "eac8a7436443292c70c0c8efbb89201786aaa0101e1659a3658e94301b0058a0"
MODELS = "9e5e589ac201520c586193034efcca691ed108eee3693d3fb28cf7bf9a221b78"


def file_hash(path):
    return hashlib.sha256(path.read_bytes().replace(b"\r\n", b"\n")).hexdigest()


def compact(obj):
    return json.dumps(obj, sort_keys=True, ensure_ascii=False, allow_nan=False, separators=(",", ":"))


def populations(path, paired):
    """Join the EDR-off audit by film AND print, not by catalogue order."""
    stock_plate.ensure(file_hash(path) == PER_PATH, "Review per-path green statistics")
    with path.open(encoding="utf-8", newline="") as src:
        reader = csv.DictReader(src)
        names = reader.fieldnames
        stock_plate.ensure(names and len(names) == len(set(names)), "Bad audit headings")
        rows, seen = {}, set()
        for r in reader:
            stock_plate.ensure(None not in r and None not in r.values(), "Bad audit row")
            film = r["film"]
            stock_plate.ensure(film not in seen and r["channels"] in ("color", "bw"), "Bad audit film")
            seen.add(film)
            if r["channels"] == "color":
                stock_plate.ensure(film in paired and r["output"] == paired[film]["medium"],
                                   "Mismatched green route: " + film)
                rows[film] = r
    stock_plate.ensure(rows.keys() == paired.keys(), "Missing green route")
    return rows


def path_stats(row, audit, key):
    common, clipped = int(row["common"]), int(row[key + "_clips"])
    prefix = key + "_green_"
    n = int(audit[prefix + "valid"])
    stock_plate.ensure(common <= n <= 19 - clipped and clipped == int(audit[prefix + "clips"]),
                       "Inconsistent green masks: " + row["film"])
    h = float(row[key + "_h"]) if common >= 3 else None
    raw = audit[prefix + "dH"]
    stock_plate.ensure(bool(raw) == (n > 0) and (not raw or -180 <= float(raw) <= 180),
                       "Bad per-path angle: " + row["film"])
    own = float(raw) if n >= 3 else None
    if common == n and h is not None:
        # This path retained no *extra* patches. The paired table has five
        # decimal places versus three in the audit. Do not show a fictitious
        # movement near a rounding boundary when switching between them.
        stock_plate.ensure(abs(h - own) <= .00051, "Identical masks disagree: " + row["film"])
        own = h
    return {"chips": row[key + "_chips"], "angle": h, "bounds": clipped,
            "available": n, "ownAngle": own}


def build(table=DATA, notes=NOTES, audit=AUDIT):
    rows, stocks = stock_plate.read(table)
    stock_plate.ensure(file_hash(table) == FIXTURE, "Recheck the reference CSV with the native probe")
    meta = json.loads(notes.read_text(encoding="utf-8"))["profiles"]
    prints = sorted({r["medium"] for r in rows.values()} - {"direct"})
    digests = {}
    for key in sorted(set(rows) | set(prints)):
        actual = file_hash(INPUTS / "profiles" / (key + ".json"))
        stock_plate.ensure(meta[key]["sha256"] == actual, "Run tools/lab/catalogue.py: " + key)
        digests[key] = actual
    model = INPUTS.parents[1] / "cpp/model"
    checked = {
        name: file_hash(model / (name + ".h"))
        for name in ("stock_observer", "stock_observer_leaves", "stock_observer_samples")
    }
    checked["filters"] = file_hash(INPUTS / "filters/neutral_print_filters.json")
    lut = INPUTS / "luts/spectral_upsampling/irradiance_xy_tc.npy"
    checked["upsampling"] = hashlib.sha256(lut.read_bytes()).hexdigest()
    models = hashlib.sha256(compact([digests, checked]).encode("utf-8")).hexdigest()
    stock_plate.ensure(models == MODELS, "Review the new film/print set and rerender: " + models)
    own = populations(audit, rows)
    films = {}
    for name, row in rows.items():
        common = int(row["common"])
        samples = {k: path_stats(row, own[name], k) for k, _, _ in stock_plate.PATHS}
        films[name] = {
            "digest": digests[name], "medium": row["medium"],
            "common": common, "paths": samples,
        }
    result = {
        "schema": 2, "fixture": FIXTURE, "audit": PER_PATH,
        "source": next(iter(rows.values()))["source"],
        "prints": {name: {"digest": digests[name], "name": stocks[name]["name"]} for name in prints},
        "films": films,
    }
    return compact(result) + "\n"


def compare_route(sample, actual, stats):
    """Check both populations on the same EDR-off renders."""
    ensure = stock_plate.ensure
    film = actual["film"]
    ensure(sample["medium"] == actual["medium"] and sample["common"] == actual["common"],
           "Wrong medium or shared count: " + film)
    for k, _, _ in stock_plate.PATHS:
        row = sample["paths"][k]
        original = actual[k + "_h"]
        values = stats[k]
        where = film + " / " + k
        ensure(actual[k + "_chips"] == row["chips"], "Different swatches: " + where)
        ensure(row["angle"] == (float(original) if original else None), "Shared angle: " + where)
        ensure(actual[k + "_clips"] == row["bounds"] == values["green_clips"],
               "Different channel limits: " + where)
        ensure(values["green_n"] == 19 and values["green_valid"] == row["available"],
               "Different eligible set size: " + where)
        if row["available"] >= 3:
            ensure(abs(values["green_dH"] - row["ownAngle"]) <= .00051,
                   "Different per-path angle: " + where)


def verify_native(book, probe=None):
    """Optional scientific dependencies; keep ordinary packaging stdlib only."""
    import tempfile
    import colour_intents
    import film_matrix
    import paired_hue
    import stock_chips

    checked = set()

    def observe(film, medium, keys, source, outputs, records):
        stock_plate.ensure(film in book["films"] and film not in checked, "Unexpected route: " + film)
        actual = stock_chips.swatches(film, medium, keys, source, outputs, records)
        stock_plate.ensure(book["source"] == actual["source"], "Different input swatches: " + film)
        stats = {k: colour_intents.table(keys, source, outputs[k], "") for k in stock_chips.DISPLAY}
        compare_route(book["films"][film], actual, stats)
        checked.add(film)

    with tempfile.TemporaryDirectory() as d:
        root = Path(d)
        target = probe or film_matrix.compile_probe(root, 1, True, "spectral_probe")
        paired_hue.run(target, root, observe=observe)
    stock_plate.ensure(book["films"].keys() == checked, "Incomplete native rerender")
    print("Rerendered", len(checked), "colour controls across", len(paired_hue.PATHS), "paths")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--write", action="store_true", help="Write the checked, pinned proof table")
    parser.add_argument("--verify-native", action="store_true",
                        help="Rerender both populations from the same EDR-off probe outputs")
    parser.add_argument("--probe", type=Path, help="Use this trusted spectral_probe for --verify-native")
    args = parser.parse_args()
    if args.probe is not None and not args.verify_native:
        parser.error("--probe requires --verify-native")
    body = build()
    if args.verify_native:
        verify_native(json.loads(body), args.probe)
    if args.write:
        OUT.write_bytes(body.encode("utf-8"))
    stock_plate.ensure(OUT.read_text(encoding="utf-8") == body, "Missing or stale green_proofs.json")
    print("Verified", len(json.loads(body)["films"]), "colour controls", FIXTURE, PER_PATH)


if __name__ == "__main__":
    main()
