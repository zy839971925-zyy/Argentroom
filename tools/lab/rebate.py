#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Compare unexposed negative bases, never developed images or display RGB.

Only the model table is written. Optional external narrowband readings stay
local and produce aggregate diagnostics on stdout; no photos, identifiers or
per-roll readings enter the repository. This program never tunes a profile.
"""
from __future__ import annotations

import argparse
import csv
import hashlib
import json
import math
from pathlib import Path
import statistics

from sensitometry import ASSETS, BANDS, require

HERE = Path(__file__).resolve().parent
WAVES = (665, 525, 455)
WIDTHS = (0, 10, 20)
HEADER = ["id", *[f"D{w}" for w in WAVES]]


def density(spectrum, centre, width):
    """Average transmitted light, then compute density. Zero width is a sample."""
    require(centre in BANDS and width in WIDTHS, "Unregistered band")
    require(len(spectrum) == len(BANDS), "Spectrum does not cover the model grid")
    sigma = width / math.sqrt(8 * math.log(2))
    weights, light = [], []
    for wavelength, value in zip(BANDS, spectrum, strict=True):
        diff = wavelength - centre
        if abs(diff) > 3 * sigma:
            continue
        if value is None:
            return None  # no filling or extrapolation past the published curve
        require(isinstance(value, (int, float)) and 0 <= value <= 6,
                "Invalid or missing base density within band")
        if not width:
            return float(value)
        w = math.exp(-.5*(diff/sigma)**2)
        weights.append(w)
        light.append(w * 10**(-value))
    return -math.log10(math.fsum(light) / math.fsum(weights))


def catalogue():
    out = {}
    with (HERE / "catalogue.csv").open(encoding="utf-8", newline="") as table:
        for row in csv.DictReader(table):
            if (row["stage"], row["type"], row["process"]) != ("filming", "negative", "color"):
                continue
            stock = row["id"]
            require(stock.isidentifier() and stock not in out, "Unexpected ledger identifier")
            raw = (ASSETS / "profiles" / (stock + ".json")).read_bytes()
            require(hashlib.sha256(raw).hexdigest() == row["sha256"], f"Stale ledger: {stock}")
            profile = json.loads(raw)
            data = profile["data"]
            require(tuple(data["wavelengths"]) == tuple(BANDS), "Unexpected grid")
            values = data["base_density"]
            out[stock] = {width: tuple(density(values, w, width) for w in WAVES) for width in WIDTHS}
    require(bool(out), "No colour negatives")
    return out


def read(stream, database):
    table = csv.reader(stream)
    require(next(table, []) == HEADER, "Expected id,D665,D525,D455 in optical density units")
    external = {}
    for row in table:
        require(len(row) == len(HEADER) and row[0] in database and row[0] not in external,
                "Unmatched or repeated negative")
        try:
            values = tuple(map(float, row[1:]))
        except ValueError:
            raise ValueError("Non-numeric narrowband density") from None
        require(all(0 <= x <= 6 for x in values), "Out-of-range narrowband density")
        external[row[0]] = values
    require(bool(external), "Empty readings")
    return external


def aggregate(database, external, width):
    """Subtract a common density offset to test inter-channel shape separately."""
    offsets, spans = [], []
    for stock, values in external.items():
        prediction = database[stock][width]
        if None in prediction:
            continue
        residual = [a-b for a, b in zip(prediction, values, strict=True)]
        offsets.append(statistics.fmean(residual))
        # max |(Dm_i - Dm_j) - (Dr_i - Dr_j)| is independent of neutral offset.
        spans.append(max(residual)-min(residual))
    if not offsets:
        return dict(n=0, excluded=len(external))
    return dict(n=len(offsets), excluded=len(external)-len(offsets), median_offset=statistics.median(offsets),
                median_span=statistics.median(spans), min_span=min(spans), max_span=max(spans))


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("out", type=Path, help="New model-only CSV")
    cli.add_argument("--readings", type=Path, help="Local readings CSV, one matched negative per row")
    args = cli.parse_args()
    models = catalogue()
    if args.readings:
        with args.readings.open(encoding="utf-8-sig", newline="") as stream:
            values = read(stream, models)
        for width in WIDTHS:
            report = aggregate(models, values, width)
            print(f"Assumed FWHM {width} nm: " + ", ".join(f"{k}={v:.6g}" for k,v in report.items()))
    args.out.parent.mkdir(parents=True, exist_ok=True)
    with args.out.open("x", encoding="utf-8", newline="") as output:
        writer = csv.writer(output, lineterminator="\n")
        writer.writerow(["id", *[f"model_D{w}_fwhm{f}" for f in WIDTHS for w in WAVES]])
        for stock, models_by_width in sorted(models.items()):
            writer.writerow([stock, *["" if v is None else f"{v:.7f}" for f in WIDTHS for v in models_by_width[f]]])
    print(f"{len(models)} colour negatives. Modelled unexposed base only; no film-image fit.")


if __name__ == "__main__":
    main()
