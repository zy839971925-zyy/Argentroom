#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Local, pointwise comparison with repeated measurements of one physical paper print.

The instrument file is private. Reported status describes the evidence supplied
by the operator, never an independently verified measurement or calibration.
"""
from __future__ import annotations

import argparse
from collections import Counter
import csv
import hashlib
import itertools
import json
from pathlib import Path
import re
import tempfile

import colour
import numpy as np

import film_matrix as fm
from film_matrix import require
from scan_support import Scan
import spectral_audit as audit

PAPERS = frozenset(("fujifilm_crystal_archive_typeii", "kodak_endura_premier",
                    "kodak_ektacolor_edge", "kodak_portra_endura",
                    "kodak_supra_endura", "kodak_ultra_endura"))
GROUPS = ("green", "yellow", "grey", "skin")
PATHS = {"classic": "", "balanced": "cat16_", "studio": "cat16_", "observer": "fit_"}
D50 = colour.CCS_ILLUMINANTS["CIE 1931 2 Degree Standard Observer"]["D50"]
ACQUISITION = {
    "schema": "argentroom.print-match/1",
    "observer": "CIE1931_2",
    "illuminant": "D50",
    "mode": "M1",
    "backing": "white",
    "reading": "absolute_Lab",
    "source": "linear_ProPhoto_D50",
}
DEBUG = "synthetic_self_check"
REPORTED = "operator_reported_unverified"


def sha(blob):
    return hashlib.sha256(blob).hexdigest()


def unique_pairs(pairs):
    data = dict(pairs)
    require(len(data) == len(pairs), "Duplicate field in measurement file")
    return data


def triple(value, lo, hi):
    require(isinstance(value, list) and len(value) == 3 and
            all(type(v) in (float, int) and l <= v <= h for v, l, h in zip(value, lo, hi)),
            "Expected finite numeric triples within the protocol bounds")
    return value


def parse(blob: bytes, *, synthetic=False):
    require(0 < len(blob) <= 2**20, "Measurement file must fit in 1 MiB")
    data = json.loads(blob.decode("utf-8"), object_pairs_hook=unique_pairs)
    require(type(data) is dict and set(data) == set(ACQUISITION) | {
        "evidence", "record_sha256", "film", "paper", "intent", "headroom", "geometry", "patches"
    }, "Unexpected print-match fields")
    require(all(data[k] == v for k, v in ACQUISITION.items()) and data["geometry"] in ("45:0", "0:45"),
            "Only M1 D50/2° reflective 45:0 or 0:45 on white backing is supported")
    require(data["evidence"] == (DEBUG if synthetic else REPORTED),
            "Do not submit a dry run as operator data")
    require(type(data["record_sha256"]) is str and re.fullmatch("[0-9a-f]{64}", data["record_sha256"]),
            "Expected SHA-256 of the private acquisition record")
    require(all(type(data[k]) is str for k in ("film", "paper", "intent")) and
            data["intent"] in PATHS and data["paper"] in PAPERS and type(data["headroom"]) is bool,
            "Expected a known colour paper, a current intent and a boolean headroom flag")
    with (fm.ROOT / "tools/lab/catalogue.csv").open(encoding="utf-8") as f:
        eligible = {row["id"] for row in csv.DictReader(f) if
                    (row["stage"], row["type"], row["process"]) == ("filming", "negative", "color")}
    require(data["film"] in eligible, "Only supported colour negatives are accepted")
    ps = data["patches"]
    require(type(ps) is list and 8 <= len(ps) <= 512, "Expected 8 to 512 patches")
    count = None
    ids = set()
    for p in ps:
        require(type(p) is dict and set(p) == {"id", "group", "linear", "lab"},
                "Unexpected patch fields")
        require(type(p["id"]) is str and re.fullmatch("[a-zA-Z0-9_-]{1,48}", p["id"]) and
                p["id"] not in ids and p["group"] in GROUPS, "Invalid patch group or ambiguous ID")
        ids.add(p["id"])
        triple(p["linear"], (0,)*3, (1,)*3)
        lab = p["lab"]
        require(type(lab) is list and 2 <= len(lab) <= 10 and count in (None, len(lab)),
                "Expected 2 to 10 readings on every patch, with the same repeat count")
        count = len(lab)
        for reading in lab:
            triple(reading, (0, -180, -180), (110, 180, 180))
    counts = Counter(p["group"] for p in ps)
    require(all(counts[k] >= 2 for k in GROUPS), "Need at least two patches in each group")
    return data


def predict(binary: Path, data):
    raw = np.array([p["linear"] for p in data["patches"]], np.float32)
    film, paper = data["film"], data["paper"]
    tap = ("edr_" if data["headroom"] else "") + PATHS[data["intent"]] + "print_density_cmy"
    with tempfile.TemporaryDirectory() as tmp:
        path = Path(tmp) / "stimuli.txt"
        audit.write_input(path, raw)
        cmy, = audit.native(binary, path, [(film, paper, 0, tap)], len(raw))
    prnt = Scan.load(fm.ASSETS / "profiles" / (paper + ".json"))
    require(prnt.info["viewing_illuminant"] == "D50" and prnt.info["support"] == "paper",
            "Not a D50 reflection profile")
    xyz, overs = prnt.xyz(cmy)
    # The plate has never passed through display compression, OETF, or RGB clipping.
    prediction = colour.XYZ_to_Lab(xyz, D50)
    require(np.isfinite(prediction).all(), "Undefined print prediction")
    fingerprint = {
        "probe_sha256": sha(binary.read_bytes()),
        "film_sha256": sha((fm.ASSETS / "profiles" / (film + ".json")).read_bytes()),
        "print_sha256": prnt.sha256,
        "filter_sha256": sha((fm.ASSETS / "filters/neutral_print_filters.json").read_bytes()),
        "native_tap": tap,
        "missing_paper_bands": int(np.sum(~prnt.valid)),
        "over_unity_patch_count": int(np.sum(overs > 0)),
        "over_unity_band_samples": int(np.sum(overs)),
    }
    return prediction, overs, fingerprint


def delta(a, b):
    return colour.delta_E(a, b, method="CIE 2000")


def med(a):
    a = a[np.isfinite(a)]
    return float(np.median(a)) if a.size else None


def compare(data, prediction, overs):
    labels = np.array([p["group"] for p in data["patches"]])
    readings = np.array([p["lab"] for p in data["patches"]], float)
    require(prediction.shape == (len(labels), 3) and np.isfinite(prediction).all() and
            overs.shape == (len(labels),), "Invalid prediction shape")
    ref = readings.mean(axis=1)
    pairs = list(itertools.combinations(range(readings.shape[1]), 2))
    differences = np.stack([delta(readings[:, i], readings[:, j]) for i, j in pairs], axis=1)
    de = delta(prediction, ref)
    hue = audit.angular_shift(prediction, ref)
    offset = prediction - ref
    rows, groups = [], {}
    for label in ("all",) + GROUPS:
        ix = np.ones_like(labels, bool) if label == "all" else labels == label
        d, r, h = de[ix], differences[ix], hue[ix]
        groups[label] = dict(
            count=int(ix.sum()), de00_median=med(d),
            de00_p95=float(np.percentile(d, 95)), de00_max=float(np.max(d)),
            over_1=int((d > 1).sum()), over_2=int((d > 2).sum()), over_5=int((d > 5).sum()),
            repeat_pair_count=int(r.size), repeat_de00_median=med(r),
            repeat_de00_p95=float(np.percentile(r, 95)), repeat_de00_max=float(np.max(r)),
            dL=med(offset[ix, 0]), da=med(offset[ix, 1]), db=med(offset[ix, 2]),
            valid_hues=int(np.isfinite(h).sum()), hue_degrees=med(h), absolute_hue_degrees=med(np.abs(h)),
        )
    for i, p in enumerate(data["patches"]):
        rows.append(dict(
            id=p["id"], group=p["group"], de00=float(de[i]), repeat_de00_max=float(differences[i].max()),
            predicted_lab=prediction[i].tolist(), average_lab=ref[i].tolist(),
            hue_degrees=float(hue[i]) if np.isfinite(hue[i]) else None, above_unity=int(overs[i]),
        ))
    return groups, rows


def exercise():
    # Invented chart. Not a ColorChecker, scan of a photo or lab measurement.
    patches = []
    for label, values in zip(GROUPS, (
        ((.12, .22, .04), (.22, .42, .14)),
        ((.48, .47, .07), (.19, .16, .04)),
        ((.18, .18, .18), (.65, .65, .65)),
        ((.42, .29, .21), (.16, .11, .071)),
    )):
        for i, value in enumerate(values):
            patches.append(dict(id=label + str(i), group=label, linear=value, lab=[[50, 0, 0]]*2))
    record = b"Synthetic pipeline exercise; not measurements."
    doc = dict(ACQUISITION, film="kodak_portra_400", paper="kodak_portra_endura",
               geometry="45:0", intent="balanced", headroom=False, evidence=DEBUG,
               patches=patches, record_sha256=sha(record))
    return json.dumps(doc).encode()


def report(binary, blob, *, synthetic=False):
    data = parse(blob, synthetic=synthetic)
    prediction, overs, trace = predict(binary, data)
    if synthetic:
        for p, value in zip(data["patches"], prediction):
            p["lab"] = [value.tolist(), (value + [0, 0, .4]).tolist()]
        blob = json.dumps(data, allow_nan=False).encode()
        data = parse(blob, synthetic=True)
    groups, patches = compare(data, prediction, overs)
    if synthetic:
        require(abs(groups["all"]["db"] + .2) < 1e-9 and
                groups["all"]["repeat_pair_count"] == len(patches), "Synthetic sign/count check failed")
    return {
        "schema": "argentroom.print-match-result/1",
        "evidence": data["evidence"],
        "caveat": ("Synthetic fixture only: no measured film or paper" if synthetic else
                   "Operator data, not independently authenticated; no pass/fail or fidelity grade"),
        "protocol": {k: v for k, v in data.items() if k != "patches"},
        "input_sha256": sha(blob), "trace": trace, "groups": groups, "patches": patches,
    }


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("output", type=Path, help="New private report path (must not exist)")
    cli.add_argument("--probe", required=True, type=Path)
    source = cli.add_mutually_exclusive_group(required=True)
    source.add_argument("--exercise", action="store_true", help="Run a labelled synthetic round-trip")
    source.add_argument("--input", type=Path, help="Local acquisition JSON; never checked into this repo")
    args = cli.parse_args()
    if args.exercise:
        blob = exercise()
    else:
        require(args.input.is_file() and args.input.stat().st_size <= 2**20, "Invalid private input")
        blob = args.input.read_bytes()
    out = report(args.probe.resolve(strict=True), blob, synthetic=args.exercise)
    text = json.dumps(out, ensure_ascii=False, indent=2, allow_nan=False) + "\n"
    with args.output.open("x", encoding="utf-8") as f:
        f.write(text)
    print(out["caveat"])


if __name__ == "__main__":
    main()
