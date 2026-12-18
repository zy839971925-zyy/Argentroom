#!/usr/bin/env python3
"""Join real per-stock native wedge, colour-intent and source audits. No fitted stock values.

Input wedges: film_matrix.run_probe(..., film_matrix.routes()[2]) on this checkout.
Intent/lights: colour_intents.py --headroom --lights. Reject incomplete, duplicated,
cross-stock or non-finite rows rather than turning absent evidence into measurements.
SPDX-License-Identifier: GPL-3.0-only
"""
import argparse
import collections
import csv
import math
from pathlib import Path

import stock_report as review


def main(wedges, intents, lights, out):
    stocks = {r["id"]: r for r in review.read(review.fm.ROOT / "tools/lab/catalogue.csv")
              if r["stage"] == "filming"}
    colours = {r["film"]: r for r in review.compact(review.read(intents), review.read(lights), review.expected())}
    paired = collections.defaultdict(dict)
    for r in review.read(wedges):
        key = r["film"]
        fast = int(r["fast"])
        review.require(key in stocks and fast in (0, 1) and fast not in paired[key],
                       f"Invalid or duplicate {key} wedge")
        paired[key][fast] = r
    review.require(set(paired) == set(stocks) == set(colours), "Incomplete stock inventory")
    rows = []
    for key, evidence in sorted(stocks.items()):
        pair = paired[key]
        review.require(set(pair) == {0, 1}, f"Missing Fast/Exact comparison: {key}")
        ref, fast = pair[0], pair[1]
        review.require(all(ref[k] == fast[k] for k in ("film", "direct", "paper", "group")),
                       "Cannot compare different media")
        s = colours[key]
        output = "direct" if ref["direct"] == "1" else ref["paper"]
        review.require(output == s["output"], "Two audits did not use the same output")
        dv = [abs(float(ref[k]) - float(fast[k])) for k in ("low", "mid", "high")]
        review.require(all(math.isfinite(v) and 0 <= v <= 1 for v in dv), "Invalid wedge")
        rows.append(dict(film=key, process=evidence["process"], output=output,
                         reference=evidence["reference"], provenance=evidence["lineage"],
                         group=evidence["grade"], colour_paths=s["routes"],
                         wedge_max_abs_Y=f"{max(dv):.9f}",
                         exact_fast_max_DE00=f"{s['fast_max_de00']:.6f}",
                         fast_preview_max_DE00=f"{s['preview_max_de00']:.6f}",
                         usable_classic_greens=s.get("classic_green_valid",""),
                         classic_green_hue_deg=s.get("classic_green_dH",""),
                         stock_spectral_data_decision="unchanged"))
    with out.open("w", encoding="utf-8", newline="") as file:
        writer = csv.DictWriter(file, fieldnames=rows[0], lineterminator="\n")
        writer.writeheader()
        writer.writerows(rows)


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    for name in ("wedges", "intents", "lights", "out"):
        cli.add_argument(name, type=Path)
    main(**vars(cli.parse_args()))
