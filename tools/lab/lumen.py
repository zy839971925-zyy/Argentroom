# SPDX-License-Identifier: GPL-3.0-only
"""An optical-base hypothesis for a separately selectable, credited paper.

Generated profile data, unlike this code, remain under CC BY-SA 4.0.
No measured patches, ISO weights or chart traces are stored here.
"""
from __future__ import annotations

from bisect import bisect_left
import hashlib
import json
import math
from pathlib import Path

from sensitometry import ASSETS, _native, require


KEY = "lab_lumen_40"
PARENT = "kodak_ultra_endura"
FILE = Path(__file__).with_name("lumen_packs.json")
SOURCE = "8ea5aa5643c5a27b9c189f81a5a126573484f679d4b6d37dbee1b27485b6de9a"
BASE = .5
GAINS = [1., 1.08, .96]


def monotone(samples):
    """Least-squares projection onto non-decreasing rows (equal weights).

    Only for the experimental paper. Its donor oscillates in the nearly
    flat toes and shoulders. Preserve signed densities, plateaus and slopes
    on valid runs. A cumulative maximum would bias an entire plateau up.
    """
    bins = []
    for d in samples:
        require(math.isfinite(d), "Unknown H&D value")
        bins.append((d, 1))
        while len(bins) >= 2 and bins[-2][0] / bins[-2][1] > bins[-1][0] / bins[-1][1]:
            b, n = bins.pop()
            a, m = bins.pop()
            bins.append((a + b, m + n))
    require(bins, "Empty H&D layer")
    return [total / n for total, n in bins for _ in range(n)]


def fit_curve(rows):
    # Do not clip negative density or move unobserved rows to zero.
    require(len(rows) == 256 and all(len(r) == 3 for r in rows), "Unexpected H&D table")
    columns = [monotone(x * g for x in layer) for layer, g in zip(zip(*rows), GAINS)]
    return [list(row) for row in zip(*columns)]


def edr(data):
    """Analytic SDR headroom around the paper's unchanged middle.

    Use the same D50 observer and complete bands as the native print scan.
    Endpoints here are an independent optical envelope, not scanner readings
    or guaranteed attainability for a specific negative.
    """
    cmf = _native("model/spectral.cpp", "kCieCmf1931", 243)
    illuminant = _native("model/color_output.cpp", "kIlluminantD50", 81)
    weight = [y*spd / 24.451263183234168 for y, spd in zip(cmf[1::3], illuminant)]
    require(abs(sum(weight)-1.) < 5e-6, "Revisit the D50 normalisation")
    def endpoint(which):
        cmy = [which(layer) for layer in zip(*data["density_curves"])]
        y = sum(w * 10**(-base - sum(v*a for v, a in zip(dye, cmy)))
                for w, base, dye in zip(weight, data["base_density"], data["channel_density"])
                if base is not None and None not in dye)
        return math.log2(y)

    lo, hi = endpoint(max), endpoint(min)
    require(lo < -6 and -1 < hi < math.log2(.965), "Revisit the print envelope")
    span = hi-lo
    # Meet identity exactly on table knots. Local log-domain change is
    # quadratic towards black and paper white; no midtone tilt.
    knots = 255
    toe, shoulder = round(knots*.085), round(knots*.86)
    axis = [lo + span * i/knots for i in range(knots+1)]
    targets = []
    for i, x in enumerate(axis):
        if i < toe:
            x -= 1.25 * ((toe-i)/toe)**2
        elif i > shoulder:
            x += (math.log2(.965) - hi) * ((i-shoulder)/(knots-shoulder))**2
        targets.append(round(x, 11))
    require(all(a < b for a, b in zip(targets, targets[1:])), "Nonmonotone headroom")
    return dict(version=1, semantic="Experimental D50 paper envelope; analytic SDR lift, middle unchanged",
                domain_log2_y=[round(lo, 11), round(hi, 11)], toe_y=round(2.**axis[toe], 12),
                shoulder_y=round(2.**axis[shoulder], 12), target_log2_y=targets)


def profile(stock, title, source, constraints):
    require(stock == KEY and source["profile"] == PARENT and source["license"] == "CC-BY-SA-4.0"
            and constraints == {"base_density_scale": BASE, "cmy_peak_ratio": GAINS},
            "Unexpected Lumen source or fit")
    raw = (ASSETS / "profiles" / (PARENT + ".json")).read_bytes().replace(b"\r\n", b"\n")
    require(hashlib.sha256(raw).hexdigest() == source["sha256"] == SOURCE,
            "Revalidate the RA-4 hypothesis from the new donor before building")
    doc = json.loads(raw)
    d = doc["data"]
    require(doc["info"]["stage"] == "printing" and doc["info"]["support"] == "paper"
            and d["density_curves_model"]["model_type"] == "cdfs", "Unexpected paper representation")
    d["base_density"] = [None if x is None else BASE * x for x in d["base_density"]]

    def scale(row):
        require(len(row) == 3, "Expected CMY layers")
        return [x*g for x, g in zip(row, GAINS)]

    d["density_curves"] = fit_curve(d["density_curves"])
    # Table layout logH × sublayer × channel. CDF layout channel × sublayer.
    d["density_curves_layers"] = [[scale(row) for row in group] for group in d["density_curves_layers"]]
    model = d["density_curves_model"]
    require(len(model["amplitudes"]) == 3, "Expected three dye responses")
    model["amplitudes"] = [[x*g for x in layers] for g, layers in zip(GAINS, model["amplitudes"])]
    # Recompute a trace for equal log H = 0 from the same stored print data.
    axis = d["log_exposure"]
    i = bisect_left(axis, 0)
    require(0 < i < len(axis), "Midscale falls outside the exposure domain")
    t = -axis[i-1] / (axis[i] - axis[i-1])
    densities = [(1 - t)*a + t*b for a, b in zip(*d["density_curves"][i-1:i+1])]
    d["midscale_neutral_density"] = [
        None if base is None or None in dye else base + sum(x*y for x, y in zip(dye, densities))
        for dye, base in zip(d["channel_density"], d["base_density"])
    ]
    # The donor's non-linear scan table belongs to its own base and peaks.
    d["edr_tone_map"] = edr(d)
    doc["info"].update(stock=stock, name=title)
    doc["metadata"]["modifications"] = (
        f"2026-12-16, Argentroom Film Lab derivative of {PARENT} by Andrea Volpato. "
        "Experimental base attenuation and fitted CMY layer peaks; scaled and isotonic H&D table, "
        "sublayers, CDF amplitudes and regenerated midscale trace. Analytic D50 SDR expansion. "
        "Not a measured or endorsed paper profile. Original credit preserved. "
        "CC BY-SA 4.0: https://creativecommons.org/licenses/by-sa/4.0/")
    return doc


def negatives(folder):
    found = set()
    for path in (folder / "profiles").glob("*.json"):
        rec = json.loads(path.read_bytes())["info"]
        if rec["stage"] == "filming" and rec["type"] == "negative" and rec["channel_model"] == "color":
            found.add(path.stem)
    return found


def apply(filters, seeds):
    # Preserve the donor's optional slide-inversion packs as-is. Colour
    # negatives have their own independent printer-light calibration.
    packs = dict(filters[PARENT]["TH-KG3"])
    if not seeds:
        table = json.loads(FILE.read_bytes())
        require(set(table["packs"]) == {KEY} and table["order"] == ["C", "M", "Y"],
                "Unexpected paper calibration")
        entries = table["packs"][KEY]
        require(set(entries) == negatives(ASSETS), "A negative was not calibrated on Lumen")
        for f, cc in entries.items():
            require(len(cc) == 3 and all(math.isfinite(x) and 0 <= x <= 170 for x in cc),
                    "Invalid Lumen filter pack: " + f)
        packs.update(entries)
    filters[KEY] = {"TH-KG3": packs}
