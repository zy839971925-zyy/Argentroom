#!/usr/bin/env python3
"""Join paper alternatives to held-out checks, never to a fitted score. GPL-3.0-only."""
from __future__ import annotations

import argparse
import csv
import json
import math
from pathlib import Path

BOOK = Path(__file__).resolve().parents[2] / "app/src/main/assets/silverphase/foliage_proofs.json"


def rows(file):
    with file.open(encoding="utf-8", newline="") as fp:
        return list(csv.DictReader(fp))


def unique(records, fields):
    index = {tuple(r[k] for k in fields): r for r in records}
    if len(records) != len(index):
        raise ValueError("Duplicate proof")
    return index


def metric(v):
    value = float(v)
    if not math.isfinite(value):
        raise ValueError("Missing or invalid colour response")
    return "%.2f" % value


def report(chart, leaves, tcs, book):
    if book.get("schema") != "foliage-v1":
        raise ValueError("Unexpected proof schema")
    training = unique(chart, ("film", "path", "paper"))
    pairs = {(f, path): (choice["stock"], alt)
             for f, choice in book["films"].items() for path, alt in choice.items() if path != "stock"}
    selected = unique([r for r in chart if r["selected"] == "True"], ("film", "path"))
    if {k: (r["stock"], r["paper"]) for k, r in selected.items()} != pairs:
        raise ValueError("Training output does not match frozen app book")
    tests = {"leaves": unique(leaves, ("film", "path")), "tcs": unique(tcs, ("film", "path"))}
    if not pairs or any(set(m) != set(pairs) for m in tests.values()):
        raise ValueError("Missing holdout response")
    for label, source in (("leaves", "Morimoto-2021-leaves"), ("tcs", "CIE2017")):
        if any(r["source"] != source for r in tests[label].values()):
            raise ValueError("Wrong holdout set: " + label)
    for (film, path), (stock, paper) in sorted(pairs.items()):
        row = dict(film=film, path=path, stock=stock, paper=paper)
        for name, key in (("stock", stock), ("alt", paper)):
            result = training[film, path, key]
            if (result["stock"] != stock or int(result["green_n"]) < 10
                    or row.get("chart_n", result["green_n"]) != result["green_n"]):
                raise ValueError("Training mask or stock mismatch")
            row["chart_n"] = result["green_n"]
            for tag in ("green_h", "green_abs", "skin_abs", "neutral_ab"):
                row["chart_" + name + "_" + tag] = metric(result[tag])
        for name, index in tests.items():
            item = index[film, path]
            if (item["stock"], item["paper"]) != (stock, paper) or item["stock_green_n"] != item["alt_green_n"]:
                raise ValueError("Holdout mismatched pairing or common mask")
            common, total = int(item["stock_green_n"]), int(item["n"])
            if common < 1 or common > total:
                raise ValueError("Invalid holdout count")
            row[name + "_n"] = common
            for tag in ("stock", "alt"):
                for field in ("h", "abs"):
                    row[name + "_" + tag + "_" + field] = metric(item[tag + "_green_" + field])
                clips = int(item[tag + "_green_clips"])
                if not 0 <= clips <= total - common:
                    raise ValueError("Inconsistent clipping counts")
                row[name + "_" + tag + "_clips"] = clips
        yield row


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    for name in ("chart", "leaves", "tcs", "out"):
        cli.add_argument(name, type=Path)
    args = cli.parse_args()
    data = list(report(rows(args.chart), rows(args.leaves), rows(args.tcs), json.loads(BOOK.read_text())))
    with args.out.open("w", newline="", encoding="utf-8") as out:
        w = csv.DictWriter(out, list(data[0]), lineterminator="\n")
        w.writeheader()
        w.writerows(data)
    print(len(data), "paper proofs including regressions")
