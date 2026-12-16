#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Build the Film Lab profiles and both material catalogues, offline.

No manufacturer graphs or raw chart vectors are packaged. Check each
parent separately: Spektrafilm (CC BY-SA 4.0), SpektraLab product data
(GPLv3). See materials.json and catalogue.csv.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import math
from pathlib import Path
import shutil

import cinema
import lumen
import passive
from sensitometry import (ASSETS, BANDS, ROOT, canonical, erf_gate, gaussian as g,
                          hd_curves, require, sensitivity, trace)

HERE = Path(__file__).resolve().parent
PHONE = ROOT / "app/src/main/assets/silverphase/stock_catalog.json"
GRADE = [0, 0, 68]  # CYAN, MAGENTA, YELLOW (database order)
LAB_SILVER = "lab_umber_fibre"
SILVER = "ilford_multigrade_iv_rc"
LICENSE = "https://creativecommons.org/licenses/by-sa/4.0/"


def read(path):
    return json.loads(path.read_text(encoding="utf-8"))


def encode(value, indent=None):
    return json.dumps(value, ensure_ascii=False, allow_nan=False, indent=indent,
                      separators=None if indent else (",", ":")).encode("utf-8") + b"\n"


def sha(data):
    return hashlib.sha256(data).hexdigest()


def aerial(c):
    # Clear support rather than copying the orange mask of a still negative.
    # Side lobes model unwanted absorptions; this is not an RGB matrix.
    red, green, blue = c["bands_nm"]
    def emulsion(w):
        return (
            (g(w, red, 33) + .14 * g(w, 604, 31)) * erf_gate(w, 552, 14, 700, 13),
            (g(w, green, 32) + .08 * g(w, 510, 49)) * erf_gate(w, 465, 13, 614, 12),
            (g(w, blue, 29) + .29 * g(w, 417, 25)) * erf_gate(w, 391, 14, 517, 11),
        )
    c_peak, m_peak, y_peak = c["dye_peak_nm"]
    dyes = [[.97 * g(w, c_peak, 47) + .085 * g(w, 565, 78),
             .90 * g(w, m_peak, 36) + .16 * g(w, 434, 56),
             .99 * g(w, y_peak, 41) + .032 * g(w, 568, 64)] for w in BANDS]
    base = [.195 + .107 * g(w, 498, 88) + .022 * g(w, 408, 35) for w in BANDS]
    # Model-specific design points; not copied densitometer readings.
    hd = [(2.21, .71, c["gamma"]), (2.17, .66, c["gamma"]), (2.14, .65, c["gamma"])]
    window = [430., 29., 610., 65.]
    return canonical(dict(
        wavelengths=BANDS, log_sensitivity=sensitivity(emulsion, "D55", window),
        hanatos2025_adaptation_window_params=window,
        channel_density=dyes, base_density=base,
        midscale_neutral_density=trace(base, dyes, [p[1] for p in hd]),
        **hd_curves(hd)))


def monochrome(c, positive):
    if positive:
        lo, hi = c["density_range"]
        def sample(w):
            return (.84 * g(w, 434, 38) + .53 * g(w, 545, 53)
                    + .72 * g(w, 638, 38)) * erf_gate(w, 395, 12, 694, 9)
        mid = -math.log10(.18) - lo
    else:
        lo, hi = .105, 2.55
        def sample(w):
            return (g(w, 448, 36) + .61 * g(w, 537, 28)) * erf_gate(w, 391, 12, c["cutoff_nm"], 9)
        mid = .71
    # One silver image distributed across the schema's C/M/Y slots.
    return canonical(dict(
        wavelengths=BANDS, log_sensitivity=sensitivity(lambda w: [sample(w)] * 3, "D55", None),
        channel_density=[[1 / 3] * 3 for _ in BANDS], base_density=[lo] * 81,
        midscale_neutral_density=[lo + mid] * 81,
        **hd_curves([(hi - lo, mid, c["gamma"])] * 3, reversal=positive)))


def fibre(c):
    # All layers see blue; a green-light ladder supplies the variable
    # contrast response. The existing explicit Y/M grade controls remain
    # light filters. Their labels should not be read as ISO measurements.
    def response(w):
        blue = 1.55 * g(w, 440, 29) * erf_gate(w, 375, 12, 475, 7)
        green = 2.8 * g(w, 514, 32) * erf_gate(w, 455, 10, 555, 7)
        return [math.log10(blue + amount * green + 1e-10) for amount in (1., .21, .028)]
    # A slightly warm support (blue attenuation), not an sRGB sepia overlay.
    base = [.056 + c["shortwave_density"] * g(w, 434, 74) for w in BANDS]
    dyes = [[1 + c["silver_slope"] * math.tanh((545 - w) / 125)] * 3 for w in BANDS]
    hd = [(.82, .40, 1.38), (.69, .32, 1.59), (.55, .26, 1.52)]
    return canonical(dict(
        wavelengths=BANDS, log_sensitivity=[response(w) for w in BANDS],
        channel_density=dyes, base_density=base,
        midscale_neutral_density=trace(base, dyes, [a[1] for a in hd]),
        **hd_curves(hd, pivots=(.345, .184, .129))))


def retained(source, amount):
    """A deliberately simple neutral-silver optical-density model.

    D_total(λ) = D_base(λ) + Σ d_i (a_i(λ) + k/3).  Every channel gets the
    same silver extinction. The relative attenuation is therefore achromatic
    at a given pixel, but unlike desaturation its strength follows development.
    """
    path = ASSETS / "profiles" / (source["profile"] + ".json")
    require(sha(path.read_bytes().replace(b"\r\n", b"\n")) == source["sha256"],
            "Parent profile changed. Re-evaluate " + source["profile"])
    result = read(path)
    d = result["data"]
    # Unmeasured parent bands are intentionally null, not zero absorption.
    d["channel_density"] = [[None if v is None else v + amount / 3 for v in row]
                            for row in d["channel_density"]]
    axis = d["log_exposure"]
    i = next(j for j, t in enumerate(axis) if t >= 0)
    f = -axis[i - 1] / (axis[i] - axis[i - 1])
    gray = sum((1 - f) * a + f * b for a, b in zip(*d["density_curves"][i-1:i+1])) / 3
    d["midscale_neutral_density"] = [
        None if v is None else v + amount * gray for v in d["midscale_neutral_density"]]
    if "edr_tone_map" in d:
        # First-order density transfer to a deeper print: relative to the
        # paper shoulder, y' = y * (y / shoulder) ** k. Express both axes
        # in the new log luminance domain to preserve the identity region.
        edr = d["edr_tone_map"]
        pivot = math.log2(edr["shoulder_y"])
        def scale(v):
            return pivot + (v - pivot) * (1 + amount)
        for tag in ("domain_log2_y", "target_log2_y"):
            edr[tag] = [scale(x) for x in edr[tag]]
        edr["toe_y"] = 2 ** scale(math.log2(edr["toe_y"]))
        edr["semantic"] += "; Film Lab neutral-silver transfer, not a measured recalibration"
    return result


def prism(source, constraints):
    """Opt-in direct projection study. NEVER rewrite the source or a known sample.

    Estimate only the first four missing 5 nm intervals from the visible side
    of the dye spectra. Match the boundary and a two-step secant slope, then
    halve that slope every 10 nm. Hold-out controls are in scan_holdout.py.
    """
    require(source["profile"] == "kodak_kodachrome_64" and source["license"] == "CC-BY-SA-4.0",
            "Unexpected Prism source")
    path = ASSETS / "profiles" / (source["profile"] + ".json")
    require(sha(path.read_bytes().replace(b"\r\n", b"\n")) == source["sha256"],
            "Re-evaluate the original dye support before deriving Prism")
    document = read(path)
    require(constraints == {"anchors_nm": [425, 435], "inferred_nm": [405, 410, 415, 420],
                            "half_distance_nm": 10}, "Recheck extrapolation protocol")
    data = document["data"]
    dye = data["channel_density"]
    wave = data["wavelengths"]
    lo, hi = (wave.index(v) for v in constraints["anchors_nm"])
    for nm in constraints["inferred_nm"]:
        i = wave.index(nm)
        require(dye[i] == [None, None, None] and data["base_density"][i] is not None,
                "Cannot replace reported data or infer a second layer")
        distance = (wave[lo] - nm) / constraints["half_distance_nm"]
        scale = (1 - 2 ** (-distance)) / math.log(2)
        dye[i] = [round(a + (a - b) * scale, 11) for a, b in zip(dye[lo], dye[hi])]
        require(all(0 <= c <= 2 for c in dye[i]), "Check Prism extrapolation")
    # The archival midscale trace is deliberately left null: this study
    # supplies dye coefficients, not new densitometer measurements.
    return document


def profile(stock, spec, sources, seconds=None):
    model = spec["model"]
    constraints = spec["constraints"]
    refs = [sources[key] for key in spec["sources"]]
    title = spec["name"]
    if model == "cinema_silver":
        result = cinema.build(stock, title, seconds)
    elif model == "paper_base":
        result = lumen.profile(stock, title, refs[0], constraints)
    elif model == "passive_shoulder":
        result = passive.profile(stock, title, refs[0], constraints)
    elif model == "violet_tail":
        result = prism(refs[0], constraints)
        result["info"].update(stock=stock, name=title)
        result["metadata"]["modifications"] = (
            f"Argentroom Film Lab derivative of {refs[0]['profile']} by Andrea Volpato. "
            "Extrapolated dye coefficients only at 405, 410, 415 and 420 nm; not measurements. "
            "Original metadata retained. CC BY-SA 4.0: " + LICENSE)
    elif model.startswith("retained_"):
        result = retained(refs[0], constraints["achromatic_density"])
        result["info"].update(stock=stock, name=title)
        result["metadata"]["modifications"] = (
            f"Argentroom Film Lab derivative of {refs[0]['profile']}. "
            "Added neutral-silver extinction and updated the midscale trace. "
            "Print version also changes the estimated EDR transfer. Original metadata retained. "
            "CC BY-SA 4.0: " + LICENSE)
    else:
        positive = model == "silver_reversal"
        film = model != "warm_paper"
        mono = model != "aerial"
        if not mono:
            data = aerial(constraints)
            target = "kodak_supra_endura"
        elif film:
            data = monochrome(constraints, positive)
            target = None if positive else SILVER
        else:
            data = fibre(constraints)
            target = None
        info = dict(stock=stock, name=title, type="positive" if positive else "negative",
                    support="film" if film else "paper", stage="filming" if film else "printing",
                    use="still", antihalation="strong", target_print=target,
                    channel_model="bw" if mono else "color",
                    densitometer="diffuse_visual" if mono else "status_M",
                    log_sensitivity_density_over_min=.3 if mono and film else .2 if film else 1.,
                    reference_illuminant="D55" if film else "TH-KG3", viewing_illuminant="D50")
        metadata = dict(version="film-lab-1", copyright="Argentroom contributors",
                        license="GPL-3.0-only", datasource="Analytic design; not a manufacturer scan.")
        result = dict(metadata=metadata, info=info, data=data)
    result["metadata"]["film_lab"] = dict(
        experimental=True, grade=spec["grade"], model=model,
        sources=[{"reference": r["reference"], "url": r["url"]} for r in refs],
        constraints=constraints, inferred=spec["inferred"])
    return result


def attach_catalogues(stock, definition, info, order, phone, wide):
    film = info["stage"] == "filming"
    silver = info["channel_model"] == "bw"
    shared = dict(name=definition["name"], experimental=True, labGrade=definition["grade"],
                  labProcess=definition["model"])
    phone.append(dict(id=stock, **shared, stage=info["stage"], use=info["use"],
                      type=info["type"], channelModel=info["channel_model"],
                      targetPrint=info["target_print"], hasPreviewLUT=False, pairedFilm=None,
                      cover=None, nominalSpeed=None, speedUnit=None, speedSource=None))
    kind = "film" if film else definition["family"].replace("silver_paper", "print_paper")
    entry = dict(**shared, manufacturer="Film Lab", group=definition["family"],
                 kind=kind, order=order, summary=definition["summary"])
    if silver:
        entry["monochrome"] = True
    if film:
        entry["balance"] = "tungsten" if info["reference_illuminant"] == "T" else "daylight"
    wide[stock] = entry


def packs_for(materials, ids, native, filters, calibration, seeds):
    """Build only the new packs; do not perturb upstream pairings or silver grades."""
    # Retention on print changes dye absorption only, not enlarger sensitivity.
    # Inherited filter packs start from the unchanged chemistry. Negative-side
    # retention is separately calibrated as it changes the projected light.
    lab_print = "lab_carbon_print"
    for paper in list(filters):
        if paper in ids:
            del filters[paper]
        else:
            packs = filters[paper]["TH-KG3"]
            for f in set(packs) & ids:
                del packs[f]
    for key in ("lab_silver_r", "lab_blue_hour", cinema.NEGATIVE, cinema.REVERSAL):
        filters[SILVER]["TH-KG3"][key] = GRADE
    filters[LAB_SILVER] = { "TH-KG3": dict(filters[SILVER]["TH-KG3"]) }
    for paper in list(filters):
        if paper in (SILVER, LAB_SILVER):
            continue
        packs = filters[paper]["TH-KG3"]
        # A colour slide normally bypasses printing. In the optional
        # negative-print exercise use exactly the source's unaltered pack.
        packs["lab_prism_64"] = list(packs["kodak_kodachrome_64"])
        packs[passive.KEY] = list(packs[passive.PARENT])
        for f, seed in (("lab_altitude_d", "kodak_portra_400"), ("lab_nocturne_t", "kodak_vision3_500t")):
            packs[f] = calibration.get(paper, {}).get(f, packs[seed])
    filters[lab_print] = {"TH-KG3": dict(filters["kodak_2383"]["TH-KG3"])}
    lumen.apply(filters, seeds)
    # One flat silver image: white light, no variable-contrast emulsion.
    filters[cinema.PRINT] = {"TH-KG3": {key: [0, 0, 0] for key in filters[SILVER]["TH-KG3"]}}
    # Sanity check the new products, rather than ever silently skipping a route.
    require(set(materials) == ids, "Undeclared Film Lab material")
    for f in ids:
        p = native[f]["info"]
        if p["stage"] != "filming":
            require(f in filters, f"Print missing: {f}")
        elif p["type"] == "negative":
            require(f in filters[p["target_print"]]["TH-KG3"], f"Missing pack: {f}")


def settings():
    manifest = read(HERE / "materials.json")
    for name, definition in manifest["materials"].items():
        require(name.startswith("lab_") and name.isidentifier(), "Invalid identifier")
        if name in cinema.INPUTS:
            parent, digest, times = cinema.INPUTS[name]
            source = manifest["sources"][definition["sources"][0]]
            require(definition["grade"] == "B" and definition["model"] == "cinema_silver" and
                    definition["constraints"]["seconds"] == times and source["profile"] == parent and
                    source["sha256"] == digest and source["revision"] == cinema.COMMIT and
                    source["license"] == "CC-BY-SA-4.0", "Stale cinema provenance")
        else:
            require(definition["grade"] in ("C", "D"), "Unsubstantiated evidence grade")
        for ref in definition["sources"]:
            require(ref in manifest["sources"], "Unregistered source")
    return manifest


def recipe(key, spec, info):
    """One explicit, neutral starting recipe per new negative or slide.

    No global hue changes and no implied nominal speed. Leave the photographer's
    scanner intent untouched. A dormant silver paper makes switching the
    positive to a print safe in both drawers.
    """
    mono = info["channel_model"] == "bw"
    paper = LAB_SILVER if key == "lab_blue_hour" else info["target_print"] or SILVER
    grain = dict(active=True, sublayersActive=not mono, blur=.65,
                 agxParticleScale=[1., 1., 1.] if mono else [1.6, 1.6, 3.2],
                 uniformity=[.97, .97, .97] if mono else [.97, .99, .97], blurDyeCloudsUm=1., microStructure=[.2, 30.])
    film = dict(densityCurveGamma=1., grain=grain,
                halation=dict(active=True, halationAmount=1., scatterAmount=1.),
                dirCouplers=dict(active=not mono, amount=1., inhibitionInterlayer=1.))
    enlarger = dict(yFilterShift=0., mFilterShift=0.)
    if mono:
        enlarger["paperGrade"] = "2"
    params = dict(filmProfile=key, printProfile=paper,
                  io=dict(scanFilm=info["type"] == "positive", outputColorSpace="SRGB"),
                  camera=dict(exposureCompensationEv=0.), filmRender=film,
                  scanner=dict(unsharpMask=[.7, .7]), enlarger=enlarger)
    return dict(id="stock_" + key, name=spec["name"], group="Film Lab",
                description=spec["grade"] + " · " + spec["summary"], params=params)


def build(seeds=False):
    manifest = settings()
    defs = manifest["materials"]
    ids = set(defs)
    native = {}
    phone, wide = read(PHONE), read(ASSETS / "catalog.json")
    phone["stocks"] = [s for s in phone["stocks"] if s["id"] not in ids]
    wide["stocks"] = {k: v for k, v in wide["stocks"].items() if k not in ids}
    outputs = {}
    for order, (stock, spec) in enumerate(defs.items(), 1):
        item = profile(stock, spec, manifest["sources"])
        native[stock] = item
        outputs[ASSETS / "profiles" / (stock + ".json")] = encode(item)
        attach_catalogues(stock, spec, item["info"], order, phone["stocks"], wide["stocks"])
        if stock in cinema.INPUTS:
            for t in cinema.INPUTS[stock][2]:
                if t == cinema.default(stock):
                    continue  # the standard timing is already in profiles/
                identifier = cinema.asset_id(stock, t)
                outputs[ASSETS / "processes" / (identifier + ".json")] = encode(
                    profile(stock, spec, manifest["sources"], seconds=t))
    filters_path = ASSETS / "filters/neutral_print_filters.json"
    filters = read(filters_path)
    if seeds:
        calibration = {}
    else:
        calibration = read(HERE / "neutral_packs.json")["packs"]
        require(set(calibration) == set(filters) - ids - {SILVER}, "Incomplete paper calibration")
        for paper, entries in calibration.items():
            require(set(entries) == {"lab_altitude_d", "lab_nocturne_t"}, "Incomplete film calibration")
            for pack in entries.values():
                require(len(pack) == 3 and all(math.isfinite(v) and 0 <= v <= 170 for v in pack),
                        f"Invalid filter levels in {paper}")
    packs_for(defs, ids, native, filters, calibration, seeds)
    preset_path = ASSETS / "presets.json"
    presets = read(preset_path)
    original = [p for p in presets["presets"] if not p["id"].startswith("stock_lab_")]
    new = [recipe(key, spec, native[key]["info"]) for key, spec in defs.items()
           if native[key]["info"]["stage"] == "filming"]
    # Start Prism at exactly the existing stock preset, including the
    # same dormant paper, so a preset A/B does not also change the grain.
    paired = next(p for p in original if p["id"] == "kodachrome_64")["params"]
    require(paired["filmProfile"] == "kodak_kodachrome_64" and paired["io"]["scanFilm"],
            "Review the Prism control preset")
    next(p for p in new if p["id"] == "stock_lab_prism_64")["params"] = dict(
        paired, filmProfile="lab_prism_64")
    q = next(p for p in original if p["id"] == "stock_" + passive.PARENT)["params"]
    require(q["filmProfile"] == passive.PARENT and q["io"]["scanFilm"], "Review Quartz preset")
    next(p for p in new if p["id"] == "stock_" + passive.KEY)["params"] = dict(
        q, filmProfile=passive.KEY)
    presets["presets"] = original + new
    outputs[preset_path] = encode(presets, indent=2)
    outputs[filters_path] = encode(filters, indent=4)
    outputs[ASSETS / "catalog.json"] = encode(wide, indent=2)
    outputs[PHONE] = encode(phone, indent=1)
    return outputs


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    group = parser.add_mutually_exclusive_group(required=True)
    group.add_argument("--check", action="store_true", help="Require a byte-identical rebuild.")
    group.add_argument("--install", action="store_true", help="Write profiles and picker assets.")
    group.add_argument("--sandbox", type=Path, help="Create an isolated spektra asset tree.")
    parser.add_argument("--seeds", action="store_true", help="Use seed packs only in an isolated tree.")
    args = parser.parse_args()
    require(not args.seeds or args.sandbox, "Seed packs cannot be installed")
    outputs = build(seeds=args.seeds)
    if args.sandbox:
        folder = args.sandbox.resolve()
        require(not folder.exists(), "Sandbox must be a new directory")
        require(ASSETS not in folder.parents, "Do not create a recursive asset tree")
        shutil.copytree(ASSETS, folder)
        outputs = {folder / k.relative_to(ASSETS): blob for k, blob in outputs.items() if k != PHONE}
    for path, blob in outputs.items():
        if args.check:
            require(path.read_bytes().replace(b"\r\n", b"\n") == blob, f"Stale: {path}")
        else:
            path.parent.mkdir(exist_ok=True)
            path.write_bytes(blob)
        print(sha(blob), path.name)


if __name__ == "__main__":
    main()
