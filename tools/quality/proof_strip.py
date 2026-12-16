#!/usr/bin/env python3
"""Find conservative, optional *paper* comparisons using exact stock renders.

Select on the built-in chart only. An independent second run evaluates the
frozen choices on unseen objects, including optional natural reflectances.
No RGB grading, no replacement of a film/print calibration. GPL-3.0-only.
"""
from __future__ import annotations

import argparse
import json
from pathlib import Path
import tempfile

import colour
import numpy as np

import colour_intents as ci
import film_matrix as fm
import observer_audit as observer
import spectral_audit as audit

BOOK = fm.ROOT / "app/src/main/assets/silverphase/foliage_proofs.json"
SCHEME = "foliage-v1"
GROUPS = ("green", "skin", "yellow", "grey")
PATHS = {name + suffix: prefix + code for name, code in ci.OPTIONS.items()
         for prefix, suffix in (("", ""), ("edr_", "_edr"))}


def catalogue():
    records, _, _ = fm.routes()
    negative = {f: v["targetPrint"] for f, v in records.items() if v["stage"] == "filming"
                and v["type"] == "negative" and v["channelModel"] == "color"}
    # The published foliage-v1 book is defined on this nine-paper panel.
    # A later experiment must not silently change the common patch mask.
    papers = ["fujifilm_crystal_archive_typeii", "kodak_2383", "kodak_2393", "kodak_ektacolor_edge",
              "kodak_endura_premier", "kodak_portra_endura", "kodak_supra_endura",
              "kodak_ultra_endura", "lab_carbon_print"]
    fm.require(all(p in records and records[p]["stage"] == "printing" and
                   records[p]["channelModel"] == "color" for p in papers), "Missing foliage-v1 medium")
    fm.require(set(negative.values()) <= set(papers), "Missing target paper")
    return dict(sorted(negative.items())), papers


def summarize(areas, ref, outs, groups=GROUPS):
    """Share a single non-clipped mask across *all* alternatives for each hue measurement."""
    lab = audit.lab(ref)
    data = {k: {} for k in outs}
    labs = {k: audit.lab(v) for k, v in outs.items()}
    hue = {k: audit.angular_shift(m, lab) for k, m in labs.items()}
    for tag in groups:
        use = (areas == tag) & ~audit.clipped(ref)
        for k, v in outs.items():
            clip = audit.clipped(v)
            use &= ~clip
            if tag != "grey":
                use &= np.isfinite(hue[k])
            data[k][tag + "_clips"] = int(clip[areas == tag].sum())
        for k, m in labs.items():
            d = data[k]
            d[tag + "_n"] = int(use.sum())
            shift = m[use] - lab[use]
            if tag == "grey":
                ab = np.linalg.norm(shift[:, 1:], axis=1)
                d["neutral_ab"] = audit.median(ab)
                d["neutral_ab_max"] = float(ab.max()) if len(ab) else None
                d["neutral_span"] = float(m[use][-1, 0] - m[use][0, 0]) if len(shift) > 1 else None
                continue
            d[tag + "_h"] = audit.median(hue[k][use])
            d[tag + "_abs"] = audit.median(np.abs(hue[k][use]))
            d[tag + "_c"] = audit.median(np.linalg.norm(m[use, 1:], axis=1) /
                                          np.linalg.norm(lab[use, 1:], axis=1))
            d[tag + "_l"] = audit.median(shift[:, 0])
    return data


def reject(a, b):
    """Predeclared chart-only guardrails. No leaf or CIE 2017 labels enter the decision."""
    if any(a[k + "_n"] < n for k, n in zip(GROUPS, (10, 6, 7, 5))):
        return "too few common patches"
    if a["green_h"] > -5:
        return "no persistent amber direction"
    if a["green_abs"] - b["green_abs"] < 3 or b["green_h"] > 5:
        return "limited gain or overshoot"
    if any(b[k + "_abs"] > a[k + "_abs"] + 2 for k in ("skin", "yellow")):
        return "skin or yellow"
    if b["neutral_ab"] > a["neutral_ab"] + 2 or b["neutral_ab_max"] > a["neutral_ab_max"] + 4:
        return "neutral cast"
    if b["neutral_span"] < a["neutral_span"] * .80:
        return "grey range"
    if any(b[k + "_clips"] > a[k + "_clips"] for k in GROUPS):
        return "more clipping"
    for k in ("green", "skin", "yellow"):
        if abs(b[k + "_l"] - a[k + "_l"]) > 10:
            return "lightness"
        if not max(.58, a[k + "_c"] * .80) <= b[k + "_c"] <= max(1.15, a[k + "_c"] * 1.25):
            return "chroma"
    return ""


def cost(v):
    return v["green_abs"] + .35 * v["skin_abs"] + .2 * v["yellow_abs"] + .5 * v["neutral_ab"]


def train(probe, patch):
    films, papers = catalogue()
    ids, raw, ref = audit.fixture()
    audit.write_input(patch, raw)
    areas = np.array([x[2] for x in ids])
    book, rows = {}, []
    for i, (film, stock) in enumerate(films.items()):
        calls = [(film, paper, 0, variant) for variant in PATHS.values() for paper in papers]
        outputs = iter(audit.native(probe, patch, calls, len(raw)))
        choices = {}
        for path in PATHS:
            metrics = summarize(areas, ref, {p: next(outputs) for p in papers})
            reason = {p: ("reference" if p == stock else
                          "reserved" if p.startswith("lab_") else reject(metrics[stock], v))
                      for p, v in metrics.items()}
            selected = min((p for p in papers if not reason[p]),
                           key=lambda p: (cost(metrics[p]), p), default=None)
            if selected:
                choices[path] = selected
            for p, m in metrics.items():
                rows.append(dict(film=film, stock=stock, path=path, paper=p,
                                 selected=p == selected, exclusion=reason[p], **m))
        if choices:
            book[film] = dict(stock=stock, **choices)
        print(i + 1, film, len(choices), flush=True)
    return {"schema": SCHEME, "films": book}, rows


def stimuli(refl, leaves):
    """D65 white-balanced inputs, separate from the training chart."""
    cmf = colour.MSDS_CMFS["CIE 1931 2 Degree Standard Observer"].copy().align(observer.SHAPE).values
    spd = colour.SDS_ILLUMINANTS["D65"].copy().align(observer.SHAPE).values
    white = spd @ cmf
    xyz = (refl * spd) @ cmf / white[1]
    w = colour.XYZ_to_xy(white)
    raw = colour.XYZ_to_RGB(xyz, audit.PROPHOTO, w, "CAT02")
    ref = colour.XYZ_to_RGB(xyz, audit.SRGB, w, "CAT02", apply_cctf_encoding=True)
    keep = np.isfinite(raw).all(1) & (raw.min(1) >= 0) & ~audit.clipped(ref)
    if not leaves:
        labs = audit.lab(ref)
        angles = np.degrees(np.arctan2(labs[:, 2], labs[:, 1])) % 360
        keep &= (angles > 108) & (angles < 173) & (np.linalg.norm(labs[:, 1:], axis=1) > 9)
    return raw[keep], ref[keep]


def evaluate(probe, patch, book, leaves):
    """Evaluate only the committed pairs with independent, verified stimuli."""
    fm.require(book.get("schema") == SCHEME, "Unknown selection scheme")
    source, refl = observer.calibration_check(leaves, "leaves" if leaves else "validation")
    raw, ref = stimuli(refl, leaves is not None)
    audit.write_input(patch, raw)
    keys = np.full(len(ref), "green")
    films, media = catalogue()
    rows = []
    for film, pairs in book["films"].items():
        stock = pairs["stock"]
        fm.require(films.get(film) == stock and set(pairs) <= set(PATHS) | {"stock"}, "Bad paper book")
        routes = [(k, p) for k, p in pairs.items() if k != "stock"]
        fm.require(routes and all(p in media and p != stock for _, p in routes), "Bad comparison")
        calls = [(film, p, 0, PATHS[k]) for k, alt in routes for p in (stock, alt)]
        images = iter(audit.native(probe, patch, calls, len(raw)))
        for path, alt in routes:
            result = summarize(keys, ref, {p: next(images) for p in ("stock", "alt")}, ("green",))
            stats = {k + "_" + field: value for k, v in result.items() for field, value in v.items()}
            rows.append(dict(film=film, stock=stock, path=path, paper=alt, source=source, n=len(ref), **stats))
    print("validation:", source, len(ref), "in-gamut control objects")
    for path in PATHS:
        used = [r for r in rows if r["path"] == path and r["stock_green_n"] >= len(ref) / 2]
        if not used:
            continue
        a, b = (np.array([r[tag + "_green_abs"] for r in used]) for tag in ("stock", "alt"))
        print(path, len(used), "median of median |Δh|", round(np.median(a), 2), "->",
              round(np.median(b), 2), "lower:", int((b < a).sum()))
    return rows


def main(args):
    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp)
        probe = args.probe or fm.compile_probe(root, args.jobs, args.shipping, "spectral_probe")
        if args.evaluate:
            rows = evaluate(probe, root / "patches", json.loads(BOOK.read_text()), args.leaves)
        else:
            fm.require(not args.leaves, "Use --leaves only with a frozen --evaluate run")
            book, rows = train(probe, root / "patches")
            body = json.dumps(book, sort_keys=True, indent=2, ensure_ascii=True) + "\n"
            if args.install:
                BOOK.write_text(body, encoding="utf-8")
            elif args.check:
                fm.require(body == BOOK.read_text(), "Suggested pairings changed")
            else:
                args.csv.with_suffix(".json").write_text(body)
            print("selected", sum(r["selected"] for r in rows), "pairs in", len(book["films"]), "stocks")
        ci.write_rows(args.csv, rows)
        print(len(rows), "rows; chart, not film-accuracy or universal colour claims.")


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("csv", type=Path)
    modes = cli.add_mutually_exclusive_group()
    modes.add_argument("--check", action="store_true")
    modes.add_argument("--install", action="store_true")
    modes.add_argument("--evaluate", action="store_true")
    cli.add_argument("--leaves", type=Path)
    cli.add_argument("--probe", type=Path)
    cli.add_argument("--jobs", type=int, default=1)
    cli.add_argument("--shipping", action="store_true")
    main(cli.parse_args())
