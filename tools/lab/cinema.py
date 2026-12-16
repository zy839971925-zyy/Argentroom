#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Adapt three licensed single-emulsion families to the native profile ABI.

The compact source and all generated profile data are CC BY-SA 4.0. Rebuild
with python3 tools/lab/cinema.py /path/to/spektrafilm-6cd00c8 [--check]. No network,
NumPy, manufacturer charts or unpinned PDF digitisation are required.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import math
from pathlib import Path

from sensitometry import BANDS, canonical, require

FILE = Path(__file__).with_name("cinema_curves.json")
COMMIT = "6cd00c8d4f30b5b550f50f4bbd3753c9f2a48507"
ORIGIN = "https://github.com/andreavolpato/spektrafilm"
LICENSE = "https://creativecommons.org/licenses/by-sa/4.0/"
LICENSE_SHA = "76d629501783ae52e8d63aee1e054c1e1a9713b9fe7d36fb306e25b1d14b24e9"
NEGATIVE, REVERSAL, PRINT = "lab_double_x", "lab_tri_x_r", "lab_print_2302"
# ID -> (input, sha256, seconds). The processing clocks are *not* colour channels.
INPUTS = {
    NEGATIVE: ("kodak_doublex", "37c333046554151ac5538e6eeb1f2cadef919876c63d0dd861c547952874fac3",
               [240, 300, 390, 540, 720]),
    REVERSAL: ("kodak_trix", "4576c0f34ed7e69dd99551b28560e08f597cca3d71385c1e35577edf4ae4a986",
               [60]),
    PRINT: ("kodak_2302", "3c04bb2e7701eae97eaaf14100cbf80c8f00dd07db3deda3f14b37ac060ca2be",
            [120, 210, 300, 420, 540]),
}
AXIS = [-3. + i * 7 / 255 for i in range(256)]
CDFS = ("centers", "amplitudes", "sigmas")
CREDIT = (
    f"Derived from spektrafilm by Andrea Volpato, {ORIGIN}. Licensed CC BY-SA 4.0: {LICENSE} "
    f"Modified by Argentroom contributors. Version {COMMIT}; "
    "kept fitted normal CDFs, per-time fog and sensitivity. Reconstructed curves offline, "
    "selected one development at a time, divided silver extinction across three native slots, "
    "computed midscale, paired the negative with 2302 and used the TH-KG3 enlarger for printing."
)


def default(stock):
    times = INPUTS[stock][2]
    return times[(len(times) - 1) // 2]


def asset_id(stock, seconds):
    require(seconds in INPUTS[stock][2], f"No such development: {stock} {seconds}")
    return stock if seconds == default(stock) else f"{stock}_{seconds}s"


def read(path, digest):
    raw = path.read_bytes().replace(b"\r\n", b"\n")
    require(hashlib.sha256(raw).hexdigest() == digest, f"Verify the pinned origin of {path}")
    return raw


def layers(family, index, exposure):
    direction = -1 if family["info"]["type"] == "positive" else 1
    model = family["fits"][index]
    return [a * .5 * math.erfc(direction * (c - exposure) / (math.sqrt(2.) * w))
            for c, a, w in zip(*(model[k] for k in CDFS))]


def compact(source, stock, seconds):
    info = source["info"]
    d = source["data"]
    m = d["density_curves_model"]
    require(info["stock"] == INPUTS[stock][0] and info["channel_model"] == "bw" and
            info["stage"] == ("printing" if stock == PRINT else "filming") and
            info["type"] == ("positive" if stock == REVERSAL else "negative"), "Stock mismatch")
    require(d["development_time"] == [v / 60 for v in seconds], "Unexpected clock")
    require(d["wavelengths"] == BANDS and d["channel_density"] == [[1.]] * 81,
            "Expected flat neutral extinction")
    require(len(d["log_exposure"]) == 256 and
            max(abs(a - b) for a, b in zip(d["log_exposure"], AXIS)) < 1e-12, "Unexpected exposure axis")
    require(m["model_type"] == "norm_cdfs" and m.get("alphas") is None,
            "Only normal CDFs may be adapted")
    require(all(len(row) == 1 for row in d["log_sensitivity"]), "Not single channel")
    family = dict(metadata=source["metadata"], info=info, log_sensitivity=[v[0] for v in d["log_sensitivity"]],
                  fits=[])
    # Do not assume that a future profile's layer allocation or model is
    # authoritative. Require it to reconstruct both sets of input samples.
    for i, t in enumerate(seconds):
        base = [row[i] if isinstance(row, list) else row for row in d["base_density"]]
        require(len(base) == len(BANDS) and min(base) == max(base), "Non-constant fog")
        fit = {k: m[k][i] for k in CDFS}
        require(all(len(row) == 3 for row in fit.values()) and min(fit["sigmas"]) > 0,
                "Invalid layer coefficients")
        family["fits"].append(dict(fit, seconds=t, base=base[0]))
        for j, x in enumerate(AXIS):
            values = layers(family, i, x)
            for k, v in enumerate(values):
                require(abs(v - d["density_curves_layers"][j][k][i]) < 1e-12,
                        "Layer data cannot be reconstructed")
            require(abs(sum(values) - d["density_curves"][j][i]) < 1e-12, "H&D reconstruction failed")
    return family


def convert(root):
    profiles = root / "src/spektrafilm/data/profiles"
    license_file = root / "SPEKTRAFILM_LICENSE.txt"
    expected = [license_file, *(profiles / f"{name}.json" for name, _, _ in INPUTS.values())]
    missing = [path.name for path in expected if not path.is_file()]
    require(not missing, f"Missing {', '.join(missing)}. Use Spektrafilm data revision {COMMIT}, "
            "not the desktop comparison revision 3bb2c2d.")
    read(license_file, LICENSE_SHA)
    families = {}
    for stock, (name, digest, seconds) in INPUTS.items():
        source = json.loads(read(profiles / f"{name}.json", digest))
        families[stock] = compact(source, stock, seconds)
    return (json.dumps(dict(attribution=CREDIT, families=families), indent=2, ensure_ascii=False,
                       allow_nan=False) + "\n").encode()


def build(stock, title, seconds=None):
    if seconds is None:
        seconds = default(stock)
    family = json.loads(FILE.read_text(encoding="utf-8"))["families"][stock]
    name, _, times = INPUTS[stock]
    require([x["seconds"] for x in family["fits"]] == times, f"Stale clock: {stock}")
    require(seconds in times, f"Unsupported development: {stock} {seconds}s")
    i = times.index(seconds)
    fit = family["fits"][i]
    curves = [layers(family, i, x) for x in AXIS]
    base = fit["base"]
    mid = base + sum(layers(family, i, 0))
    data = dict(
        wavelengths=BANDS, log_exposure=AXIS,
        log_sensitivity=[[v] * 3 for v in family["log_sensitivity"]],
        channel_density=[[1. / 3] * 3 for _ in BANDS],
        base_density=[base] * 81, midscale_neutral_density=[mid] * 81,
        density_curves=[[sum(row)] * 3 for row in curves],
        density_curves_layers=[[[v] * 3 for v in row] for row in curves],
        density_curves_model=dict(model_type="cdfs", **{k: [fit[k]] * 3 for k in CDFS}))
    # Keep the canonical stock in info for neutral filters and stock defaults.
    # The distinct asset id, not info.stock, is used for render and LUT caches.
    info = dict(family["info"], stock=stock, name=title)
    if stock == PRINT:
        info["reference_illuminant"] = "TH-KG3"  # native enlarger / DI path, not a capture WB
    if stock == NEGATIVE:
        info["target_print"] = PRINT
    metadata = dict(family["metadata"], modifications=CREDIT, source_profile=name,
                    development_seconds=seconds)
    return dict(metadata=metadata, info=info, data=canonical(data))


def compare_darktable(root):
    """Independent packaging cross-check, not a second physical measurement.

    Compare only fitted fields, not renamed labels, generated midscale data
    or the Android-specific lamp and print pairing. Nothing is copied.
    """
    # https://github.com/darktable-org/darktable-spektrafilm
    # b15cfe18fb35ec15084f78c986b0ebc730338e6e, packs/0.3.3/profiles/
    digests = {
        NEGATIVE: "63bb493885e1d00dfe717166ffcca316fa462d875c6909fdc0573212debeb5d2",
        REVERSAL: "cc7c388a8772705b3d44ac5cecaff4b5b54e0c74d4522142e5ac412751482422",
        PRINT: "fdb9f61dd85f5777a53c8d814723a056e318e5e50078b12e5fcb4d01b27a05f4",
    }
    read(root / "LICENSE", LICENSE_SHA)
    for stock, (name, _, times) in INPUTS.items():
        path = root / "packs/0.3.3/profiles" / f"{name}.json"
        other = json.loads(read(path, digests[stock]))["data"]
        require([60 * t for t in other["development_time"]] == times, "Different development clocks")
        peak = 0.
        for index, t in enumerate(times):
            ours = build(stock, name, t)["data"]
            for key in ("log_sensitivity", "channel_density", "wavelengths", "log_exposure"):
                require(ours[key] == canonical(other[key]), f"Different {name}: {key}")
            for j, row in enumerate(other["base_density"]):
                base = row[index] if isinstance(row, list) else row
                require(ours["base_density"][j] == canonical(base), "Different base")
            for k in CDFS:
                expected = canonical(other["density_curves_model"][k][index])
                require(ours["density_curves_model"][k] == [expected] * 3, "Different fits")
            for j, row in enumerate(other["density_curves"]):
                peak = max(peak, abs(ours["density_curves"][j][0] - row[index]))
                for layer in range(3):
                    reference = other["density_curves_layers"][j][layer][index]
                    peak = max(peak, abs(ours["density_curves_layers"][j][layer][0] - reference))
        require(peak < 6e-9, "Density differs")
        print(name, "processes:", len(times), "peak absolute layer / density error:", f"{peak:.3g}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("--check", action="store_true")
    parser.add_argument("--darktable-data", type=Path, help="Also check pinned darktable 0.3.3 curves")
    args = parser.parse_args()
    payload = convert(args.source)
    if args.check:
        require(FILE.read_bytes().replace(b"\r\n", b"\n") == payload, "Stale cinema source")
    else:
        FILE.write_bytes(payload)
    print(hashlib.sha256(payload).hexdigest(), FILE.name)
    if args.darktable_data:
        compare_darktable(args.darktable_data)
