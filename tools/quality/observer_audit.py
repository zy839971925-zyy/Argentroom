#!/usr/bin/env python3
"""Argentroom • spectral diagnostics, external holdout and downstream print audit. GPL-3.0-only.

The reference is direct integration against the *same stock model*, not a
measurement of actual film. Compare by layer, then feed known log exposures to
the host-only development tap. Reject the result unless the unchanged runtime
reproduces its own print from its original exposure. No Android test hook.
"""
from __future__ import annotations

import argparse
import csv
import hashlib
import json
from pathlib import Path
import re
import tempfile

import colour
from colour.quality.cfi2017 import load_TCS_CIE2017
import numpy as np

import film_matrix as fm
import spectral_audit as audit

SHAPE = colour.SpectralShape(380, 780, 5)
LOG2_TO_LOG10 = np.log10(2.0)


def read_constant(path, name, shape):
    """Read the native shape, don't accidentally compare different CMFs or SPDs."""
    match = re.search(r"\b" + re.escape(name) + r"\[[^=]+=\s*\{(.*?)\};", path.read_text(), re.S)
    fm.require(match is not None, "Missing native matrix " + name)
    values = re.sub(r"//[^\n]*", "", match[1])
    values = re.sub(r"([\d.])f\b", r"\1", values)
    result = np.fromstring(re.sub(r"[,{}]", " ", values), sep=" ")
    fm.require(len(result) == np.prod(shape) and np.isfinite(result).all(), "Bad matrix " + name)
    return result.reshape(shape)


def reference(illuminant: str):
    base = fm.CPP / "model/film_reference.h"
    if illuminant == "T":
        spd = read_constant(base, "kTungstenFilmIlluminant", (81,))
        matrix = read_constant(base, "kProPhotoToXyzTungsten", (3, 3))
    else:
        fm.require(illuminant == "D55", "No verified source for " + illuminant)
        spd = read_constant(fm.CPP / "spektra.cpp", "kD55Illuminant", (81,))
        matrix = read_constant(fm.CPP / "runtime/stages/filming.cpp", "kProPhotoToXyzD55", (3, 3))
    return spd, matrix


def centre(v):
    return v - v.mean(axis=-1, keepdims=True)


def classify(xyz):
    lab = colour.XYZ_to_Lab(xyz, colour.XYZ_to_xy(xyz[0]))
    h = np.degrees(np.arctan2(lab[:, 2], lab[:, 1])) % 360
    c = np.linalg.norm(lab[:, 1:], axis=1)
    return (h > 108) & (h < 173) & (c > 9)


def calibration_check(path: Path | None, subset="validation"):
    """Reflectance only. No fitted film densities in these validation sets."""
    if path is None:
        fm.require(subset == "validation", "Specify a reflectance file for subsets")
        spectral = load_TCS_CIE2017(SHAPE).values.T
        fm.require(spectral.shape == (99, 81), "Unexpected CIE 2017 TCS")
        return "CIE2017", spectral
    digest = hashlib.sha256(path.read_bytes()).hexdigest()
    if digest == "e528db85457eabe68dbe9b46785a968b558356ebd7a44c9ea425480abfc1feb1":
        # Griffith (2023), doi:10.5281/zenodo.7537164, CC BY 4.0.
        # Never present the fitted portion as an independent test.
        fm.require(subset == "validation", "Tilden has one registered diagnostic split")
        with path.open(newline="") as stream:
            valid = []
            for row in csv.DictReader(stream):
                patch = [float(row[f"X_{i}"]) for i in range(380, 781, 5)]
                if not all(0 <= x <= 1 for x in patch):
                    continue
                if int(hashlib.sha256(row["OTU"].encode()).hexdigest()[:8], 16) % 4 == 0:
                    valid.append(patch)
        fm.require(len(valid) == 117, "Unexpected Tilden validation count")
        return "Griffith-2023-tuning", np.array(valid)
    if digest == "dfd491cb7357c462bf55d66a60f15c9d27ae18e56a8b5c1203d735b2d2cc34f2":
        # Morimoto et al. (2021), doi:10.5281/zenodo.5217752, CC BY 4.0.
        with path.open(encoding="utf-8-sig", newline="") as stream:
            next(stream)
            rows = [r for r in csv.reader(stream) if r[0].strip() and r[2] == "TRUE"]
        fm.require(len(rows) == 307, "Unexpected Japan validation count")
        if subset == "leaves":
            rows = [r for r in rows if r[0] == "leaf"]
            fm.require(len(rows) == 70, "Unexpected Japan foliage count")
        data = np.array([[float(x) for x in row[4:]] for row in rows])
        fm.require(data.shape == (len(rows), 81) and ((0 <= data) & (data <= 1)).all(),
                   "Unexpected Japan spectral shape or range")
        return "Morimoto-2021-" + subset, data
    raise ValueError("Unregistered validation table; check source and SHA-256")


def specimens(illuminant, spectral=None):
    """Test reflectances, with perfect-white and neutral sentinels."""
    if spectral is None:
        _, spectral = calibration_check(None)
    patches = np.vstack((np.ones((1, 81)), spectral, np.outer(audit.NEUTRALS, np.ones(81))))
    light, matrix = reference(illuminant)
    cmf = read_constant(fm.CPP / "model/spectral.cpp", "kCieCmf1931", (81, 3))
    radiance = patches * light
    xyz = radiance @ cmf / np.sum(light * cmf[:, 1])
    prophoto = xyz @ np.linalg.inv(matrix.T)
    # This is a controlled round-trip of the app's conventional native
    # reference matrix, not of CAT16. The experiment therefore does not
    # rank CATs or establish the adaptation used by any specific camera.
    # No gamut clamp. Preserve the tiny representation mismatch at the reference white.
    fm.require(np.all((-1e-3 <= prophoto) & (prophoto <= 1.001)), "Out-of-domain reference")
    return radiance, prophoto, np.flatnonzero(classify(xyz))


def integral(radiance, data, white_log):
    """No upsampling LUT, adaptation window or estimated spectrum in this reference."""
    fm.require(data["wavelengths"] == list(range(380, 781, 5)), "Spectral shape mismatch")
    s = np.nan_to_num(10 ** np.asarray(data["log_sensitivity"], float))
    direct = radiance @ s
    fm.require(np.all(direct > 0) and np.isfinite(direct).all(), "Invalid direct sensitivity")
    return np.log10(direct / direct[:1]) + white_log


def common_greens(output, reference):
    """Compare the same unclipped, chromatic observations on every path.

    The older per-path diagnostics include clipped output and can silently
    compare a different collection of greens. Keep them for repeatability
    and report the intersection (with its count) alongside.
    """
    target = audit.lab(reference)
    use = ~audit.clipped(reference)
    r = {"reference_green_clips": int((~use).sum())}
    differences = {}
    for tag, values in output.items():
        d = audit.angular_shift(audit.lab(values), target)
        differences[tag] = d
        use &= np.isfinite(d) & ~audit.clipped(values)
    r["common_green_n"] = int(use.sum())
    for tag, shift in differences.items():
        r[tag + "_common_green_bias"] = audit.median(shift[use])
        r[tag + "_common_green_abs"] = audit.median(np.abs(shift[use]))
    return r


def assessment(route, group, greens, response, physical, final, scanner):
    film, paper, direct = route
    count = len(physical) - 1 - len(audit.NEUTRALS)
    row = dict(film=film, paper=paper, direct=direct, reference=group, scanner=scanner,
               samples=count, green_samples=len(greens))
    ix = np.arange(1, count + 1)
    for tag, values in response.items():
        err = centre((values - physical) / LOG2_TO_LOG10)
        for label, indices in [("all", ix), ("green", greens)]:
            row[f"{tag}_{label}_rms_ev"] = float(np.sqrt(np.mean(err[indices] ** 2)))
            row[f"{tag}_{label}_p95_ev"] = float(np.percentile(np.max(abs(err[indices]), axis=1), 95))
    row["fast_max_layer_ev"] = float(np.max(abs(response["fit"] - response["fast"])) / LOG2_TO_LOG10)
    row["neutral_delta_ev"] = float(np.max(abs(response["fit"][count + 1:] - response["xy"][count + 1:])) / LOG2_TO_LOG10)
    row["peak_change_ev"] = float(np.max(abs(response["fit"] - response["xy"])) / LOG2_TO_LOG10)
    # Reject an unfaithful test harness before interpreting any final image.
    fm.require(np.max(abs(final["self"] - final["xy"])) <= 5e-5, f"Replay failed: {film}")
    methods = ("legacy", "xy", "cat16", "fit")
    row.update(common_greens({k: final[k][greens] for k in methods}, final["ref"][greens]))
    for label in methods:
        row.update(audit.paired(final[label][ix], final["ref"][ix], label))
        d = audit.angular_shift(audit.lab(final[label][greens]), audit.lab(final["ref"][greens]))
        row[label + "_green_hue_bias"] = audit.median(d)
        row[label + "_green_abs_hue_error"] = audit.median(abs(d))
        row[label + "_green_valid"] = int(np.isfinite(d).sum())
        row[label + "_green_clipped"] = int(audit.clipped(final[label][greens]).sum())
    row.update(audit.paired(final["fast"][ix], final["fit"][ix], "fast_fit"))
    return row


def evaluate(binary, work, routes, scanner, spectral=None):
    rows = []
    groups = {}
    profiles = {}
    for film, paper, direct, _ in routes:
        p = json.loads((fm.ASSETS / "profiles" / (film + ".json")).read_text())
        if p["info"]["channel_model"] != "color":
            continue
        profiles[film] = p["data"]
        groups.setdefault(p["info"]["reference_illuminant"], []).append((film, paper, int(direct)))
    for group, items in groups.items():
        radiance, prophoto, greens = specimens(group, spectral)
        path = work / "patches"
        audit.write_input(path, prophoto)
        tags = dict(legacy="film_log_raw", xy="xy_film_log_raw", cat16="cat16_film_log_raw",
                    fit="fit_film_log_raw", fast="fast_fit_film_log_raw")
        requests = [(*route, v) for route in items for v in tags.values()]
        results = iter(audit.native(binary, path, requests, len(prophoto)))
        responses, refs = [], []
        finals = []
        for route in items:
            response = {k: next(results) for k in tags}
            target = integral(radiance, profiles[route[0]], response["xy"][0])
            refs.append(target)
            responses.append(response)
            def oracle(values):
                return (*route, "integral_" + scanner, *("%.9g" % x for x in values.flat))
            finals.extend([(*route, scanner), (*route, "xy_" + scanner), (*route, "cat16_" + scanner),
                           (*route, "fit_" + scanner), (*route, "fast_fit_" + scanner),
                           oracle(response["xy"]), oracle(target)])
        output = iter(audit.native(binary, path, finals, len(prophoto)))
        for route, response, target in zip(items, responses, refs):
            final = {k: next(output) for k in ("legacy", "xy", "cat16", "fit", "fast", "self", "ref")}
            rows.append(assessment(route, group, greens, response, target, final, scanner))
    return rows


def main(args):
    all_routes = fm.routes()[2]
    routes = [r for r in all_routes if (not args.film or r[0] in args.film)
              and (not args.original or not r[0].startswith("lab_"))]
    if args.film:
        fm.require(set(args.film) == {r[0] for r in routes}, "Unknown film")
    with tempfile.TemporaryDirectory() as tmp:
        work = Path(tmp)
        binary = args.probe or fm.compile_probe(work, args.jobs, args.shipping, "spectral_probe")
        print("binary SHA-256:", hashlib.sha256(binary.read_bytes()).hexdigest(), flush=True)
        label, test = calibration_check(args.reflectances, args.subset)
        print("reference:", label, len(test), "samples", flush=True)
        rows = evaluate(binary, work, routes, args.scanner, test)
        for row in rows:
            row["dataset"] = label
    fm.require(bool(rows), "No colour films")
    args.out.parent.mkdir(parents=True, exist_ok=True)
    with args.out.open("w", newline="") as stream:
        writer = csv.DictWriter(stream, list(rows[0]))
        writer.writeheader()
        writer.writerows(rows)
    print(len(rows), "stock routes with neutral sentinels; scanner:", args.scanner)
    for field in ("all_rms_ev", "green_rms_ev", "mean_de00", "p95_de00", "green_abs_hue_error", "common_green_abs"):
        data = [[r[p + "_" + field] for p in ("legacy", "xy", "cat16", "fit")] for r in rows]
        values = np.array(data, float)
        valid = values[np.isfinite(values).all(axis=1)]
        if len(valid):
            print(field, "median legacy/xy/cat16/fit", *np.round(np.median(valid, axis=0), 5),
                  "fit improves on XY:", int(np.sum(valid[:, 3] < valid[:, 1])), "/", len(valid))
    for field in ("fast_max_layer_ev", "fast_fit_max_de00", "peak_change_ev", "neutral_delta_ev"):
        print("max", field, round(max(r[field] for r in rows), 6))
    fm.require(max(r["neutral_delta_ev"] for r in rows) < 2e-5, "Neutral exposure changed")
    fm.require(max(r["peak_change_ev"] for r in rows) <= 0.405, "Layer exposure limit exceeded")
    print("Model-internal only. No physical film accuracy or mobile speed inferred.")


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("out", type=Path)
    cli.add_argument("--film", action="append")
    cli.add_argument("--reflectances", type=Path, help="Verified observer dataset; defaults to CIE 2017")
    cli.add_argument("--subset", choices=("validation", "leaves"), default="validation",
                     help="Use only the paper's accepted rows; leaves applies to the Japan table")
    cli.add_argument("--original", action="store_true", help="Exclude new Film Lab profiles")
    cli.add_argument("--scanner", choices=("exact", "oklch", "aces", "cam16"), default="oklch")
    cli.add_argument("--probe", type=Path, help="Existing host spectral_probe compiled with SPK_SPECTRAL_REFERENCE_TEST")
    cli.add_argument("--jobs", type=int, default=2)
    cli.add_argument("--shipping", action="store_true")
    main(cli.parse_args())
