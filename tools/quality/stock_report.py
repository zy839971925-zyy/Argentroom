#!/usr/bin/env python3
"""Audit full colour_intents.py --headroom --lights output, no plotting dependencies.

Compact row-per-film diagnostics. A shift relative to the input does not in
itself prove a material or processing error. GPL-3.0-only.
"""
from __future__ import annotations

import argparse
import csv
import math
from pathlib import Path
from statistics import median

import film_matrix as fm
from film_matrix import require


INTENTS = ("classic", "balanced", "studio", "observer")
LAMPS = ("linear", "D65", "A", "LED-B3")
AREAS = ("green", "yellow", "grey", "skin")
COUNTS = {None: (19, 14, 7, 9), "linear": (4, 2, 7, 0),
          **{lamp: (5, 4, 6, 3) for lamp in LAMPS[1:]}}
META = ("film", "paper", "direct", "group", "intent", "headroom", "tungsten", "channels")


def read(path):
    with path.open(encoding="utf-8", newline="") as src:
        rdr = csv.DictReader(src)
        require(rdr.fieldnames and len(set(rdr.fieldnames)) == len(rdr.fieldnames),
                f"{path}: missing/duplicate headings")
        for i, row in enumerate(rdr, 2):
            require(None not in row and None not in row.values(), f"{path}:{i}: ragged row")
            yield row


def expected():
    by_id, _, routes = fm.routes()
    ledger = {r["id"]: r for r in read(fm.ROOT / "tools/lab/catalogue.csv")}
    require(set(ledger) == set(by_id), "Update the provenance ledger")
    result = set()
    for film, paper, direct, group in routes:
        rec = ledger[film]
        bw = rec["process"] == "bw"
        require(rec["stage"] == "filming" and rec["process"] == by_id[film]["channelModel"],
                f"{film}: ledger mismatch")
        for intent in INTENTS[:3 if bw else 4]:
            for edr in (("False",) if direct or bw else ("False", "True")):
                result.add((film, paper, str(direct), group, intent, edr,
                            str(rec["reference"] == "T"), rec["process"]))
    return result


def finite(x, lo, hi):
    v = float(x)
    require(math.isfinite(v) and lo <= v <= hi, f"Value outside [{lo}, {hi}]: {x}")
    return v


def check(row, lamp, prefix):
    for key, total in zip(AREAS, COUNTS[lamp]):
        p = prefix + "_" + key + "_"
        n, nc, keep = (int(row[p + s]) for s in ("n", "clips", "unclipped"))
        require(n == total and 0 <= nc <= n and 0 <= keep <= n - nc, f"{p}: count mismatch")
        if key == "grey":
            for field in ("neutral_a", "neutral_b"):
                val = row[prefix + "_" + field]
                require(bool(val) == (keep > 0), "Grey mask mismatch")
                if val:
                    finite(val, -300, 300)
        else:
            count = int(row[p + "valid"])
            val = row[p + "dH"]
            require(0 <= count <= keep and bool(val) == (count > 0), f"{p}: hue mask mismatch")
            if val:
                finite(val, -180, 180)


def index(rows, wanted, split=False):
    result = {}
    for row in rows:
        key = tuple(row[field] for field in META)
        lamp = row.get("light")
        where = key, lamp
        require(key in wanted and (lamp in LAMPS if split else lamp is None),
                f"Unexpected route {where}")
        require(where not in result, f"Duplicate route {where}")
        check(row, lamp, "source")
        if row["tungsten"] == "True":
            check(row, lamp, "amber")
        else:
            require(not any(v for k, v in row.items() if k.startswith("amber_")),
                    f"Amber on non-tungsten stock {key}")
        if not split:
            for stage in ("fast", "preview"):
                peak = finite(row[f"{stage}_max_de00"], 0, 200)
                for metric in ("mean", "p95"):
                    finite(row[f"{stage}_{metric}_de00"], 0, peak + 1e-12)
        result[where] = row
    require(len(result) == len(wanted) * (4 if split else 1), "Incomplete route table")
    return result


def compact(rows, lights, wanted):
    all_rows = index(rows, wanted)
    per_lamp = index(lights, wanted, split=True)
    stocks = {}
    by_path = lambda item: (item[0][0][0], INTENTS.index(item[0][0][4]), item[0][0][5])
    for (key, _), r in sorted(all_rows.items(), key=by_path):
        film, paper, direct, _, intent, headroom, _, channels = key
        mono = channels == "bw"
        s = stocks.setdefault(film, dict(film=film, output="direct" if direct == "1" else paper,
                                         channels=channels, routes=0))
        s["routes"] += 1
        for stage in ("fast", "preview"):
            name = stage + "_max_de00"
            s[name] = max(s.get(name, 0), float(r[name]))
        # Non-headroom, source-relative shift. Pointwise EDR and other
        # intents still contribute to the pairwise peak above.
        lamp_rows = [per_lamp[key, light] for light in LAMPS]
        for area in ("green", "yellow", "skin"):
            for metric in ("clips", "unclipped", "valid"):
                field = "source_" + area + "_" + metric
                require(sum(int(l[field]) for l in lamp_rows) == int(r[field]),
                        f"{film}: inconsistent lamp masks: {field}")
        if headroom != "False":
            continue
        s[intent + "_grey_b"] = r["source_neutral_b"]
        if mono:
            continue  # Angle of a nearly neutral output is not a film hue.
        for metric in ("dH", "valid", "clips"):
            field = "green_" + metric
            s[intent + "_" + field] = r["source_" + field]
        if intent not in ("classic", "balanced"):
            continue
        for area in ("yellow", "skin"):
            for metric in ("dH", "valid", "clips"):
                field = area + "_" + metric
                s[intent + "_" + field] = r["source_" + field]
        for l in lamp_rows[1:]:
            name = intent + "_" + l["light"] + "_green"
            s[name + "_dH"] = l["source_green_dH"]
            s[name + "_valid"] = l["source_green_valid"]
            s[name + "_clips"] = l["source_green_clips"]
        if r["tungsten"] == "True":
            s[intent + "_amber_green_dH"] = r["amber_green_dH"]
            s[intent + "_amber_green_valid"] = r["amber_green_valid"]
            s[intent + "_amber_grey_b"] = r["amber_neutral_b"]
    return list(stocks.values())


def show(stocks):
    print(len(stocks), "films;", sum(s["routes"] for s in stocks), "paths")
    for name in ("fast_max_de00", "preview_max_de00"):
        worst = max(stocks, key=lambda s: s[name])
        print(name, worst["film"], round(worst[name], 6))
    for intent in INTENTS:
        color = [s for s in stocks if s["channels"] == "color"]
        if not color:
            return
        prefix = intent + "_green_"
        print(intent, "green shift by film; median, min, max, n and output clips")
        for lamp in ("all", *LAMPS[1:]):
            tag = prefix if lamp == "all" else intent + "_" + lamp + "_green_"
            if tag + "dH" not in color[0]:
                continue
            v = [float(s[tag + "dH"]) for s in color if s[tag + "dH"]]
            summary = (median(v), min(v), max(v)) if v else ()
            print(" ", lamp, *(round(x, 4) for x in summary), len(v),
                  sum(int(s[tag + "clips"]) for s in color))


def fmt(name, val):
    if name.endswith(("_dH", "_b")) and val:
        return round(float(val), 3) or 0
    return round(val, 6) if isinstance(val, float) else val


def write(path, stocks):
    fields = list(dict.fromkeys(k for s in stocks for k in s))
    with path.open("w", newline="", encoding="utf-8") as dst:
        writer = csv.DictWriter(dst, fields, lineterminator="\n")
        writer.writeheader()
        for s in stocks:
            writer.writerow({k: fmt(k, v) for k, v in s.items()})


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("summary", type=Path)
    parser.add_argument("lights", type=Path)
    parser.add_argument("digest", type=Path)
    args = parser.parse_args()
    require(args.digest.resolve() not in (args.summary.resolve(), args.lights.resolve()),
            "Choose a separate digest path")
    stocks = compact(read(args.summary), read(args.lights), expected())
    show(stocks)
    write(args.digest, stocks)


if __name__ == "__main__":
    main()
