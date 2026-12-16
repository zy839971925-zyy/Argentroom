#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Make an offline vector contact strip from stock_chips.py. Standard library only.

The page shows five synthetic controls. Each number summarizes the registered
19-green fixture, not just these swatches. No subjective score or auto-ranking.
"""
from __future__ import annotations

import argparse
import csv
import json
import math
from pathlib import Path
import re
from xml.sax.saxutils import escape

ROOT = Path(__file__).resolve().parents[2]
CATALOGUE = ROOT / "app/src/main/assets/silverphase/stock_catalog.json"
EXAMPLES = (
    "kodak_vision2_500t", "cinestill_800t", "kodak_portra_400", "fujifilm_c200",
    "kodak_vision3_50d", "kodak_kodachrome_25", "fujifilm_superia_1600", "lab_altitude_d",
)
PATHS = (("classic", "经典", "Classic"), ("balanced", "均衡", "Balanced"),
         ("studio", "精工", "Studio"), ("observer", "光谱拟合", "Spectral fit"))
PAPER = {"kodak_2383": "Vision 2383", "fujifilm_crystal_archive_typeii": "Crystal Archive II",
         "kodak_portra_endura": "Portra Endura", "kodak_supra_endura": "Supra Endura"}
WHITE, MUTED, GOLD, JADE = "#f7f2e8", "#aaaead", "#ffc074", "#83d7c2"


def ensure(test, message):
    if not test:
        raise ValueError(message)


def read(csv_path):
    stocks = {s["id"]: s for s in json.loads(CATALOGUE.read_text(encoding="utf-8"))["stocks"]}
    expected = {k for k, v in stocks.items() if v["stage"] == "filming" and v["channelModel"] == "color"}
    rows = {}
    with csv_path.open(encoding="utf-8", newline="") as handle:
        for r in csv.DictReader(handle):
            id_ = r["film"]
            ensure(id_ in expected and id_ not in rows, "Unknown or repeated film")
            stock = stocks[id_]
            route = "direct" if stock["type"] == "positive" else stock["targetPrint"]
            ensure(r["medium"] == route and 0 <= int(r["common"]) <= 19, "Stock/print mismatch")
            for key, _, _ in PATHS:
                h = r[key + "_h"]
                if int(r["common"]) < 3:
                    ensure(not h, "Not enough common greens")
                else:
                    ensure(math.isfinite(float(h)) and abs(float(h)) <= 180, "Bad angular displacement")
                ensure(0 <= int(r[key + "_clips"]) <= 19-int(r["common"]), "Bad clip count")
            for field in ("source", *(k + "_chips" for k, _, _ in PATHS)):
                ensure(re.fullmatch(r"[a-f0-9]{6}( [a-f0-9]{6}){4}", r[field]), "Bad colour")
            rows[id_] = r
    ensure(rows.keys() == expected and len({r["source"] for r in rows.values()}) == 1,
           "Incomplete stock book or mismatched references")
    return rows, stocks


def display(text, limit):
    for prefix in ("Kodak ", "Fujifilm ", "Fujicolor ", "KODAK ", "FUJIFILM "):
        text = text.removeprefix(prefix)
    return text if len(text) <= limit else text[:limit-1] + "…"


def plate(rows, stocks, films):
    ensure(1 <= len(films) <= 10 and len(set(films)) == len(films)
           and all(film in rows for film in films), "Choose one to ten distinct colour films")
    height = 406 + 98 * len(films)
    source = rows[films[0]]["source"]
    W = 1120
    parts = [
        f'<svg xmlns="http://www.w3.org/2000/svg" width="{W}" height="{height}" '
        f'viewBox="0 0 {W} {height}" role="img" aria-labelledby="title detail">',
        '<title id="title">Direction of green shifts · 同一组绿色，偏向哪边？</title>',
        '<desc id="detail">Five native sRGB controls per stock and mode. '
        'Signed median green displacement on common unclipped patches. '
        'Negative toward yellow. Positive toward cyan. Not a physical reference.</desc>',
        '<g font-family="Arial, Noto Sans CJK SC, sans-serif">',
    ]

    def rect(x, y, w, h, fill, radius=0):
        parts.append(f'<rect x="{x}" y="{y}" width="{w}" height="{h}" rx="{radius}" fill="{fill}"/>')

    def text(x, y, value, size=16, colour=WHITE, weight=400, anchor="start"):
        parts.append(f'<text x="{x}" y="{y}" text-anchor="{anchor}" font-weight="{weight}" '
                     f'font-size="{size}" fill="{colour}">{escape(str(value))}</text>')

    def strip(x, y, colours):
        for i, v in enumerate(colours.split()):
            rect(x + i * 33, y, 31, 33, "#" + v, 3)

    rect(0, 0, W, height, "#141617")
    rect(46, 38, 14, 14, GOLD, 3)
    text(73, 51, "ARGENTROOM     /     FILM LAB", 16, GOLD, 700)
    text(1074, 51, "NATIVE   ·   EXACT    /    sRGB", 16, MUTED, 500, "end")
    text(43, 119, "同一组绿色，偏向哪边？", 43, WHITE, 700)
    text(46, 159, "One input. Four paths. No universal hue adjustment.", 21, MUTED)
    strip(901, 86, source)
    text(1064, 148, "输入   /   SOURCE", 15, MUTED, 500, "end")
    text(46, 209, "每组色块从左到右：18% 灰、松绿、叶绿、翠绿、黄绿。", 18)
    text(1074, 209, "偏黄   −       ｜       ＋   偏青", 17, GOLD, 600, "end")
    rect(46, 230, 1028, 1, "#424546")
    text(46, 269, "胶片与印材", 20, WHITE, 700)
    text(46, 295, "Film / output", 16, MUTED)
    columns = [304, 502, 700, 898]
    for x, (_, cn, en) in zip(columns, PATHS):
        text(x, 269, cn, 20, WHITE, 700)
        text(x, 295, en, 16, MUTED)
    for i, film in enumerate(films):
        row = rows[film]
        y = 311 + 98 * i
        if i % 2 == 0:
            rect(28, y, W - 56, 96, "#1f2223", 10)
        label = display(stocks[film]["name"], 19)
        medium = row["medium"]
        paper = ("直扫 / Direct" if medium == "direct" else
                 PAPER.get(medium, display(stocks[medium]["name"], 21)))
        text(46, y + 30, label, 19, WHITE, 600)
        text(46, y + 55, paper, 16, MUTED)
        common = int(row["common"])
        text(46, y + 79, f"配对   {common} / 19", 15, GOLD if common < 8 else MUTED)
        for x, (key, _, _) in zip(columns, PATHS):
            strip(x, y + 16, row[key + "_chips"])
            hue = row[key + "_h"]
            if hue:
                angle = float(hue)
                label = f"{angle:+.1f}°".replace("-", "−") if abs(angle) >= .05 else "0.0°"
                value = (GOLD if angle < 0 else JADE) if abs(angle) >= 1 else WHITE
            else:
                label, value = "n/a", MUTED
            text(x, y + 77, label, 19, value, 700)
            clips = int(row[key + "_clips"])
            text(x + 162, y + 76, f"端点 {clips}", 15, MUTED, 400, "end")
    rect(46, height-82, 1028, 1, "#424546")
    text(46, height-48, "配对：19 个绿色色块中，四种方案及两个中间测试都能比较的数量。角度：相对输入的中位偏移。端点：该方案触边数。", 15)
    text(46, height-20, "Paired median hue shift · 19 greens · no texture or metering · not a measured film reference.", 16, MUTED)
    return "\n".join(parts + ["</g>", "</svg>", ""])


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("csv", type=Path)
    cli.add_argument("svg", type=Path)
    cli.add_argument("--film", action="append", help="Film identifier; pass up to ten")
    args = cli.parse_args()
    body = plate(*read(args.csv), args.film or EXAMPLES)
    with args.svg.open("x", encoding="utf-8", newline="\n") as handle:
        handle.write(body)
