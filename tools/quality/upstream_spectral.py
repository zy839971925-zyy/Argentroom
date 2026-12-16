#!/usr/bin/env python3
"""Compare Argentroom Exact with pinned, unmodified Spektrafilm. GPL-3.0-only.

Requires a local Python environment importing the exact upstream checkout from
PYTHONPATH. Not a replacement for the release parity gate. No image or network I/O.
"""
from __future__ import annotations

import argparse
import csv
from dataclasses import replace
import hashlib
import json
from pathlib import Path
import subprocess
import tempfile

import numpy as np
import spektrafilm as sf

import film_matrix as fm
import spectral_audit as audit

PIN = "3bb2c2d2801ff68b92019cf1dbcbb133d60832bc"
TAPS = {
    "log_e_film": "xy_film_log_raw",
    "cmy_film": "xy_film_density_cmy",
    "cmy_print": "xy_print_density_cmy",
}


def common_routes():
    data = Path(sf.__file__).resolve().parent / "data"
    def git(*args):
        return subprocess.check_output(["git", "-C", data, *args], text=True).strip()
    fm.require(git("rev-parse", "HEAD") == PIN and
               not git("status", "--porcelain", "--untracked-files=no", "--", ".."),
               "Expected pristine pinned source " + PIN)
    profiles = {p.stem for p in (data / "profiles").glob("*.json")}
    for name in sorted(profiles):
        native = json.loads((fm.ASSETS / "profiles" / (name + ".json")).read_bytes())
        original = json.loads((data / "profiles" / (name + ".json")).read_bytes())
        # EDR, absent upstream, is disabled for this protocol.
        native["data"].pop("edr_tone_map", None)
        fm.require(native == original, "Profile content changed: " + name)
    filters = Path("filters/neutral_print_filters.json")
    packs = [json.loads((root / filters).read_bytes()) for root in (data, fm.ASSETS)]
    pairs = []
    for route in fm.routes()[2]:
        film, paper, direct, _ = route
        if film not in profiles or paper not in profiles:
            continue
        if not direct:
            values = [v[paper]["TH-KG3"][film] for v in packs]
            fm.require(values[0] == values[1], "Pack drift: " + film)
        pairs.append(route)
    fm.require(len(profiles) == 28 and len(pairs) == 20, "Review the pinned inventory")
    return pairs


def upstream(route, image, tap=None, legacy=False):
    f, p, direct, _ = route
    params = sf.init_params(f, p)
    params.camera.auto_exposure = False
    params.io.input_color_space = "ProPhoto RGB"
    params.io.input_cctf_decoding = False
    params.io.output_color_space = "sRGB"
    params.io.output_cctf_encoding = True
    params.io.scan_film = bool(direct)
    params.debug.deactivate_spatial_effects = True
    params.debug.deactivate_stochastic_effects = True
    if legacy:
        params.io.input_gamut_compress = replace(params.io.input_gamut_compress, active=False)
        params.io.output_gamut_compress = replace(params.io.output_gamut_compress, algorithm="off")
    if tap:
        params.taps.collect = tap
    out = sf.simulate(image.copy(), params)
    fm.require(out.shape == image.shape and np.isfinite(out).all(), "Invalid reference: " + f)
    # Android always clips encoded display output. Never clip stage taps.
    return out[1] if tap else np.clip(out[1], 0, 1)


def main(args):
    pairs = common_routes()
    ids, raw, reference = audit.fixture()
    greens = np.array([k[2] == "green" for k in ids])
    digest = hashlib.sha256(raw.astype("<f4").tobytes()).hexdigest()
    image = np.repeat(raw[np.newaxis].astype(float), 4, axis=0)
    with tempfile.TemporaryDirectory() as tmpdir, args.csv.open("w", newline="") as out:
        tmp = Path(tmpdir)
        patch = tmp / "rgb.txt"
        audit.write_input(patch, raw)
        exe = args.probe.resolve(strict=True) if args.probe else fm.compile_probe(
            tmp, args.jobs, args.shipping, target="spectral_probe")
        # Single native process mirrors processing different materials within one editor.
        requests = [(*r[:3], mode) for r in pairs
                    for mode in ("exact", "xy_cam16", "cat16_cam16", *TAPS.values(),
                                 *(m.replace("xy_", "cat16_") for m in TAPS.values()))
                    if not (r[2] and mode.endswith("_print_density_cmy"))]
        samples = dict(zip(requests, audit.native(exe, patch, requests, len(ids))))
        writer = None
        for r in pairs:
            f, p, direct, group = r
            default = upstream(r, image)
            legacy = upstream(r, image, legacy=True)
            row = dict(film=f, paper=p, direct=direct, upstream=PIN, input_sha256=digest)
            old = samples[(*r[:3], "exact")]
            row.update(audit.paired(old, default, "different_defaults"))
            row.update(audit.paired(old, legacy, "both_legacy"))
            row["legacy_green_clipped"] = int(audit.clipped(old)[greens].sum())
            row["upstream_green_clipped"] = int(audit.clipped(default)[greens].sum())
            refs = {name: upstream(r, image, tap=name) for name in TAPS
                    if not (direct and name == "cmy_print")}
            for method, prefix in (("xy", ""), ("cat16", "cat16_")):
                xycam = samples[(*r[:3], method + "_cam16")]
                row.update(audit.paired(xycam, default, "both_" + method + "_cam16"))
                valid = greens & ~audit.clipped(xycam) & ~audit.clipped(default)
                row[prefix + "matched_green_delta_h"] = audit.median(
                    audit.angular_shift(audit.lab(xycam), audit.lab(default))[valid])
                row[prefix + "matched_green_unclipped"] = int(valid.sum())
                row[prefix + "xycam_green_clipped"] = int(audit.clipped(xycam)[greens].sum())
                for name, mode in TAPS.items():
                    a = samples.get((*r[:3], mode.replace("xy_", method + "_")))
                    diff = None if a is None else np.abs(a - refs[name])
                    row[prefix + name + "_rms"] = None if diff is None else float(np.sqrt(np.mean(diff ** 2)))
                    row[prefix + name + "_max_abs"] = None if diff is None else float(diff.max())
            if writer is None:
                writer = csv.DictWriter(out, fieldnames=list(row))
                writer.writeheader()
            writer.writerow(row)
            out.flush()
            print(f, "∆E00 p95 defaults / legacy / xy+cam16 / cat16+cam16:",
                  *(round(row[k + "_p95_de00"], 4)
                    for k in ("different_defaults", "both_legacy", "both_xy_cam16", "both_cat16_cam16")), flush=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("csv", type=Path)
    parser.add_argument("--probe", type=Path)
    parser.add_argument("--jobs", type=int, choices=range(1, 17), default=2)
    parser.add_argument("--shipping", action="store_true")
    main(parser.parse_args())
