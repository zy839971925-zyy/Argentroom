#!/usr/bin/env python3
"""Argentroom | Reproducible tristimulus audit. GPL-3.0-only.

Python 3.11+, numpy, colour-science==0.4.7, C++17 compiler.
No network at runtime. The named CIE/BabelColor data come from colour-science,
not from camera JPEGs or measurements of a developed negative. See docs/FILM_LAB.md.
"""
from __future__ import annotations

import argparse
import csv
import hashlib
import json
import os
from pathlib import Path
import subprocess
import tempfile

import colour
import numpy as np

import film_matrix as fm

ILLUMINANTS = ("D65", "A", "LED-B3")
SHAPE = colour.SpectralShape(380, 730, 5)  # common interval; no extrapolated reflectances
SRGB = colour.RGB_COLOURSPACES["sRGB"]
PROPHOTO = colour.RGB_COLOURSPACES["ProPhoto RGB"]
NEUTRALS = (0.01, 0.03, 0.09, 0.18, 0.36, 0.60, 0.90)
# Synthetic linear sRGB, not reflectance curves. Track yellow, greens, cyan, red and
# an around-18%-grey sweep separately from the illuminated specimens.
CONTROLS = {
    "yellow": (.59, .56, .045), "yellow_green": (.30, .51, .04),
    "leaf": (.08, .26, .035), "green": (.06, .52, .075), "pine": (.028, .13, .048),
    "emerald": (.035, .38, .155), "cyan": (.03, .46, .48),
    "red": (.50, .055, .045), "blue": (.08, .10, .52),
    "cold": (.17, .18, .20), "warm": (.20, .18, .16),
}
GREENS = {"leaf", "green", "pine", "emerald", "foliage", "TCS04", "TCS11", "bluish green"}
YELLOWS = {"yellow", "yellow_green", "yellow green", "TCS03", "TCS10"}
SKIN = {"dark skin", "light skin", "TCS13"}


def specimen_group(name: str) -> str:
    if name in GREENS:
        return "green"
    if name in YELLOWS:
        return "yellow"
    if name in SKIN:
        return "skin"
    return "other"


def fixture() -> tuple[list[tuple[str, str, str]], np.ndarray, np.ndarray]:
    """Sources -> XYZn (Ywhite=1) -> CAT02 to D50 ProPhoto. Exactly one adaptation.

    The ProPhoto input is *linear*. An sRGB reference independently adapts the same
    stimulus to D65. It is a departure-from-source control, not a photographic target.
    """
    ids, pro, rgb = [], [], []
    for y in NEUTRALS:
        ids.append(("linear", f"grey_{y:.2f}", "grey"))
        pro.append([y] * 3)
        rgb.append(SRGB.cctf_encoding(np.full(3, y)))
    for name, v in CONTROLS.items():
        ids.append(("linear", name, specimen_group(name)))
        pro.append(colour.RGB_to_RGB(v, SRGB, PROPHOTO, "CAT02"))
        rgb.append(SRGB.cctf_encoding(np.array(v)))
    samples = {
        **dict(colour.quality.datasets.SDS_TCS["CIE 1995"].items()),
        **dict(colour.SDS_COLOURCHECKERS["BabelColor Average"].items()),
    }
    cmf = colour.MSDS_CMFS["CIE 1931 2 Degree Standard Observer"].copy().align(SHAPE).values
    refl = np.array([q.copy().align(SHAPE).values for q in samples.values()])
    for name in ILLUMINANTS:
        spd = colour.SDS_ILLUMINANTS[name].copy().align(SHAPE).values
        white = spd @ cmf
        xyz = (refl * spd) @ cmf / white[1]
        xy = colour.XYZ_to_xy(white)
        for k in samples:
            ids.append((name, k, specimen_group(k)))
        pro.extend(colour.XYZ_to_RGB(xyz, PROPHOTO, xy, "CAT02"))
        rgb.extend(colour.XYZ_to_RGB(xyz, SRGB, xy, "CAT02", apply_cctf_encoding=True))
    raw = np.asarray(pro, np.float32)
    ref = np.asarray(rgb, np.float64)
    fm.require(len(ids) == len(set(ids)) == len(raw) == len(ref), "Ambiguous fixtures")
    fm.require(np.isfinite(raw).all() and np.isfinite(ref).all() and raw.min() >= 0,
               "Non-finite or negative exposure")
    return ids, raw, ref


def write_input(path: Path, raw: np.ndarray) -> None:
    np.savetxt(path, raw, fmt="%.9g", header=str(len(raw)), comments="")


def lab(rgb: np.ndarray) -> np.ndarray:
    # CIE Lab, D65. The sRGB *display* clips; record clipping separately.
    return colour.XYZ_to_Lab(colour.sRGB_to_XYZ(np.clip(rgb, 0, 1)))


def angular_shift(a: np.ndarray, b: np.ndarray) -> np.ndarray:
    """Signed CIELCh h(a)-h(b); undefined near grey. Green (≈140°) toward yellow is negative."""
    d = np.arctan2(a[..., 2], a[..., 1]) - np.arctan2(b[..., 2], b[..., 1])
    use = (np.linalg.norm(a[..., 1:], axis=-1) >= 5) & (np.linalg.norm(b[..., 1:], axis=-1) >= 5)
    return np.where(use, (np.degrees(d) + 180) % 360 - 180, np.nan)


def median(x: np.ndarray):
    y = x[np.isfinite(x)]
    return float(np.median(y)) if len(y) else None


def clipped(rgb: np.ndarray) -> np.ndarray:
    return ((rgb <= 0) | (rgb >= 1)).any(axis=-1)


def paired(a: np.ndarray, b: np.ndarray, metric: str) -> dict:
    """Image-space error, including its tail; never treat average alone as sufficient."""
    error = colour.delta_E(lab(a), lab(b), method="CIE 2000")
    return {
        metric + "_mean_de00": float(error.mean()),
        metric + "_p95_de00": float(np.percentile(error, 95)),
        metric + "_max_de00": float(error.max()),
        metric + "_max_rgb": float(np.abs(a - b).max()),
        metric + "_clip_changes": int((clipped(a) != clipped(b)).sum()),
    }


def native(binary: Path, patches: Path, requests: list[tuple], n: int, *, assets: Path | None = None):
    """Pipe route groups through the same engine, checking ordering and all samples."""
    args = [binary, fm.ASSETS if assets is None else assets, patches]
    data = "".join(" ".join(map(str, k)) + "\n" for k in requests)
    env = dict(os.environ)
    env.setdefault("SPK_NUM_THREADS", "2")
    proc = subprocess.run(args, input=data, text=True, stdout=subprocess.PIPE, check=True, env=env)
    lines = proc.stdout.splitlines()
    fm.require(len(lines) == len(requests), "Missing native route")
    for k, line in zip(requests, lines):
        terms = line.split()
        fm.require(tuple(map(str, k[:4])) == tuple(terms[:4]), "Mismatched native route")
        vals = np.asarray(terms[5:], float)
        fm.require(vals.size == n * 3 and np.isfinite(vals).all(), "Malformed samples")
        yield vals.reshape(n, 3)


def route_summary(route, ids, ref, results, upstream=None):
    film, paper, direct, group = route
    rgb = results["exact"]
    control = lab(ref)
    normal = lab(rgb)
    drift = angular_shift(normal, control)
    g = np.array([k[2] for k in ids])
    safe = ~clipped(ref) & ~clipped(rgb)
    mid = ids.index(("linear", "grey_0.18", "grey"))
    row = dict(film=film, paper=paper, direct=direct, group=group,
               samples=len(ids), source_clipped=int(clipped(ref).sum()),
               exact_clipped=int(clipped(rgb).sum()),
               grey18_L=float(normal[mid, 0]), grey18_a=float(normal[mid, 1]),
               grey18_b=float(normal[mid, 2]),
               grey_max_chroma=float(np.linalg.norm(normal[g == "grey", 1:], axis=-1).max()))
    for name in ("green", "yellow", "skin"):
        mask = g == name
        usable = mask & safe & np.isfinite(drift)
        row[name + "_n"] = int(mask.sum())
        row[name + "_unclipped_chromatic_n"] = int(usable.sum())
        row[name + "_clipped_n"] = int((mask & clipped(rgb)).sum())
        row[name + "_hue_vs_source_deg"] = median(drift[usable])
    for light in ILLUMINANTS:
        mask = np.array([k[0] == light for k in ids]) & (g == "green") & safe
        row["green_" + light + "_deg"] = median(drift[mask])
    if "fast" in results:
        row.update(paired(results["fast"], rgb, "fast_exact"))
    if "preview" in results:
        row.update(paired(results["preview"], results["fast"], "preview_fast"))
    if "edr" in results:
        row.update(paired(results["fast_edr"], results["edr"], "headroom_fast_exact"))
    if upstream is not None:
        row.update(paired(rgb, upstream, "native_upstream"))
    return row


def run(args):
    ids, raw, ref = fixture()
    _, all_routes, default_routes = fm.routes()
    routes = all_routes if args.all_pairs else default_routes
    if args.film:
        fm.require(set(args.film) <= {r[0] for r in routes}, "Unknown film")
        routes = [r for r in routes if r[0] in args.film]
    args.out.mkdir(parents=True, exist_ok=True)
    meta = {
        "protocol": 1, "colour": colour.__version__, "numpy": np.__version__,
        "patch_count": len(ids), "input_sha256_le_f32": hashlib.sha256(raw.astype("<f4").tobytes()).hexdigest(),
        "routes": len(routes), "flags": "external probe" if args.probe else "shipping" if args.shipping else "normal",
        "input": "linear ProPhoto D50, CIE 1931 2°, CAT02 from D65/A/LED-B3, 380–730 nm 5 nm",
        "output": "sRGB encoded, D65 Lab, CIEDE2000", "variants": ["exact", "fast", "preview"],
        "caveats": "Fixed exposure; no grain, flare, spatial effects or physical print reference. Not a speed test.",
    }
    if args.headroom:
        meta["variants"] += ["edr", "fast_edr"]
    if args.ablations:
        meta["variants"] += ["no_window", "surface", "no_dir"]
    (args.out / "protocol.json").write_text(json.dumps(meta, indent=2) + "\n")
    with tempfile.TemporaryDirectory() as workdir, (args.out / "routes.csv").open("w", newline="") as f:
        work = Path(workdir)
        binary = args.probe.resolve(strict=True) if args.probe else fm.compile_probe(
            work, args.jobs, args.shipping, target="spectral_probe")
        patch_file = work / "patches.txt"
        write_input(patch_file, raw)
        writer = None
        for n, r in enumerate(routes, start=1):
            requests = [(*r[:3], mode) for mode in meta["variants"]]
            rgbs = dict(zip(meta["variants"], native(binary, patch_file, requests, len(ids))))
            row = route_summary(r, ids, ref, rgbs)
            if args.ablations:
                for mode in ("no_window", "surface", "no_dir"):
                    alt = route_summary(r, ids, ref, {"exact": rgbs[mode]})
                    for key in ("green_hue_vs_source_deg", "green_clipped_n", "grey18_a", "grey18_b"):
                        row[mode + "_" + key] = alt[key]
            if writer is None:
                writer = csv.DictWriter(f, fieldnames=list(row))
                writer.writeheader()
            writer.writerow(row)
            f.flush()
            if args.samples:
                # Local diagnostic only. No data is downloaded or sent elsewhere.
                np.savez_compressed(args.out / ("_".join(map(str, r[:3])) + ".npz"), **rgbs)
            print(f"{n}/{len(routes)} {r[0]} {r[1]} scan={r[2]}", flush=True)


if __name__ == "__main__":
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("out", type=Path, help="local directory for protocol and metrics")
    ap.add_argument("--film", action="append", help="repeat for subset")
    ap.add_argument("--all-pairs", action="store_true", help="also include non-default papers; slide prints invert")
    ap.add_argument("--headroom", action="store_true", help="also compare extended dynamic range mode")
    ap.add_argument("--ablations", action="store_true", help="also isolate window, surface and DIR")
    ap.add_argument("--samples", action="store_true", help="also retain per-patch response locally")
    ap.add_argument("--shipping", action="store_true", help="use release CPU flags")
    ap.add_argument("--jobs", type=int, choices=range(1, 17), default=2)
    ap.add_argument("--probe", type=Path, help="reuse your own freshly built spectral_probe")
    run(ap.parse_args())
