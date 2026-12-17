#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Pack the published, reproducible stock table for the offline curve inspector.

A changed emulsion, print, observer fit, or reference strip requires a new
native run and review. Never silently pair old statistics to a new profile.
"""
from __future__ import annotations

import argparse
import hashlib
import json
from pathlib import Path

import stock_plate


ROOT = stock_plate.ROOT
DATA = ROOT / "docs/data/stock-chips.csv"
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


def build(table=DATA, notes=NOTES):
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
    films = {}
    for name, row in rows.items():
        common = int(row["common"])
        samples = {}
        for k, _, _ in stock_plate.PATHS:
            samples[k] = {
                "chips": row[k + "_chips"],
                "angle": float(row[k + "_h"]) if common >= 3 else None,
                "bounds": int(row[k + "_clips"]),
            }
        films[name] = {
            "digest": digests[name], "medium": row["medium"],
            "common": common, "paths": samples,
        }
    result = {
        "schema": 1, "fixture": FIXTURE, "source": next(iter(rows.values()))["source"],
        "prints": {name: {"digest": digests[name], "name": stocks[name]["name"]} for name in prints},
        "films": films,
    }
    return compact(result) + "\n"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--write", action="store_true", help="Write the checked, pinned proof table")
    args = parser.parse_args()
    body = build()
    if args.write:
        OUT.write_bytes(body.encode("utf-8"))
    stock_plate.ensure(OUT.read_text(encoding="utf-8") == body, "Missing or stale green_proofs.json")
    print("Verified", len(json.loads(body)["films"]), "colour controls", FIXTURE)


if __name__ == "__main__":
    main()
