#!/usr/bin/env python3
"""One matched input, multiple colour paths. GPL-3.0-only.

Paired exit criteria, not a physical accuracy claim. Include the legacy
creative amber transform as an **ablation**, not a default correction.
"""
from __future__ import annotations

import argparse
import csv
import json
from pathlib import Path
import tempfile

import numpy as np

import film_matrix as fm
import spectral_audit as a

# Read back from the compiled CreativeWhiteBalance.adaptD50ToCct(2856.0).
# ColourIntentTest pins these coefficients against the actual Kotlin method.
AMBER = np.array([
    [1.1833295, .12052661, -.10069674],
    [.027998324, .8964471, -.0065570525],
    [-.008738045, .022887487, .41851696],
], np.float32)
OPTIONS = dict(classic="exact", balanced="cat16_oklch", studio="cat16_cam16", observer="fit_oklch")


def table(keys, source, rgb, prefix):
    data = {}
    lab, ref = a.lab(rgb), a.lab(source)
    out_clip = a.clipped(rgb)
    clipped = out_clip | a.clipped(source)
    for name in ("green", "yellow", "grey", "skin"):
        ix = np.array([k[2] == name for k in keys], dtype=bool)
        val = ix & ~clipped
        data[prefix + name + "_n"] = int(ix.sum())
        data[prefix + name + "_unclipped"] = int(val.sum())
        data[prefix + name + "_clips"] = int(out_clip[ix].sum())
        data[prefix + name + "_dL"] = a.median(lab[val, 0] - ref[val, 0])
        if name == "grey":
            data[prefix + "neutral_b"] = a.median(lab[val, 2] - ref[val, 2])
            data[prefix + "neutral_a"] = a.median(lab[val, 1] - ref[val, 1])
        else:
            d = a.angular_shift(lab[val], ref[val])
            data[prefix + name + "_dH"] = a.median(d)
            data[prefix + name + "_abs_dH"] = a.median(np.abs(d))
            data[prefix + name + "_min_dH"] = float(np.nanmin(d)) if np.isfinite(d).any() else None
            data[prefix + name + "_valid"] = int(np.isfinite(d).sum())
    return data


def light_subsets(keys):
    # Keep the aggregate's seven exact RGB neutrals separate from slightly
    # tinted measured chart greys (six, including near-white and black).
    # Only use the latter for per-illuminant comparisons.
    for light in ("linear", *a.ILLUMINANTS):
        ix = np.array([k[0] == light for k in keys])
        subset = [
            (lamp, name, "grey" if name.startswith(("neutral ", "white ", "black ")) else group)
            for lamp, name, group in keys if lamp == light
        ]
        yield light, ix, subset


def write_rows(path, rows):
    fields = list(dict.fromkeys(k for r in rows for k in r))
    with path.open("w", newline="") as out:
        writer = csv.DictWriter(out, fields)
        writer.writeheader()
        writer.writerows(rows)


def main(args):
    keys, raw, source = a.fixture()
    routes = fm.routes()[2]
    lights = list(light_subsets(keys)) if args.lights else []
    if args.lights:
        fm.require(args.lights.resolve() != args.csv.resolve(), "Use separate paths for summary and lights")
    per_light = []
    if args.film:
        routes = [r for r in routes if r[0] in args.film]
        fm.require({r[0] for r in routes} == set(args.film), "Unknown film")
    # Stacked samples are safe only in this pointwise fixture. Never use
    # this construction with metering, spatial effects or grain active.
    pairs = np.vstack((raw, raw @ AMBER.T))
    with tempfile.TemporaryDirectory() as tmp:
        work = Path(tmp)
        patch = work / "pairs.txt"
        a.write_input(patch, pairs)
        binary = args.probe or fm.compile_probe(work, args.jobs, args.shipping, "spectral_probe")
        rows = []
        for start in range(0, len(routes), 12):
            subset = routes[start:start + 12]
            requests, metadata = [], []
            for film, paper, direct, group in subset:
                info = json.loads((fm.ASSETS / "profiles" / (film + ".json")).read_text())["info"]
                is_t = info["reference_illuminant"] == "T"
                if args.tungsten and not is_t:
                    continue
                for intent, op in OPTIONS.items():
                    if args.intent and intent not in args.intent:
                        continue
                    if intent == "observer" and info["channel_model"] != "color":
                        continue
                    for prefix in (("", "edr_") if args.headroom and not direct and
                                   info["channel_model"] == "color" else ("",)):
                        metadata.append((film, paper, direct, group, intent, prefix, is_t, info["channel_model"]))
                        for route in (prefix, "fast_" + prefix, "preview_" + prefix):
                            requests.append((film, paper, int(direct), route + op))
            if not requests:
                continue
            outputs = iter(a.native(binary, patch, requests, len(pairs)))
            for film, paper, direct, group, intent, prefix, is_t, channels in metadata:
                exact, fast, preview = (next(outputs) for _ in range(3))
                normal, amber = np.split(exact, 2)
                row = dict(film=film, paper=paper, direct=int(direct), group=group,
                           intent=intent, headroom=bool(prefix), tungsten=is_t, channels=channels)
                for light, ix, subset in lights:
                    entry = dict(row, light=light)
                    entry.update(table(subset, source[ix], normal[ix], "source_"))
                    if is_t:
                        entry.update(table(subset, normal[ix], amber[ix], "amber_"))
                    per_light.append(entry)
                n = len(keys) * (2 if is_t else 1)
                row.update(a.paired(fast[:n], exact[:n], "fast"))
                row.update(a.paired(preview[:n], fast[:n], "preview"))
                row.update(table(keys, source, normal, "source_"))
                if is_t:
                    row.update(table(keys, normal, amber, "amber_"))
                rows.append(row)
            print("processed:", len(rows), "routes", flush=True)
    fm.require(rows, "No routes")
    write_rows(args.csv, rows)
    if args.lights:
        write_rows(args.lights, per_light)
    for intent in OPTIONS:
        data = [r for r in rows if r["intent"] == intent]
        if not data:
            continue
        print(intent, len(data), "max ΔE00 Fast/Exact + Preview/Fast:",
              *(round(max(row[p + "_max_de00"] for row in data), 5) for p in ("fast", "preview")))
        for field in ("source_green_clips", "source_green_dH", "amber_green_dH", "amber_neutral_b"):
            values = [r[field] for r in data if r.get(field) is not None]
            if values:
                print(" ", field, "median:", round(float(np.median(values)), 4), "n:", len(values))
    print("Pointwise probe. No Android, grain, spatial-effects or physical-film claims.")


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("csv", type=Path)
    cli.add_argument("--probe", type=Path)
    cli.add_argument("--lights", type=Path, help="Optional second CSV with separate D65, A, LED-B3 and linear rows")
    cli.add_argument("--film", action="append")
    cli.add_argument("--intent", choices=tuple(OPTIONS), action="append")
    cli.add_argument("--headroom", action="store_true")
    cli.add_argument("--tungsten", action="store_true")
    cli.add_argument("--jobs", type=int, default=2)
    cli.add_argument("--shipping", action="store_true")
    main(cli.parse_args())
