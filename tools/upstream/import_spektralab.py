"""Rebuild the extended stock and one-tap catalogues from a local SpektraLab tree. GPLv3.

Usage: python3 tools/upstream/import_spektralab.py ../SpektraLab
The stock data, curves and grain ratings are Hanze Qiu's. The translation
from the grain rating to an Android render recipe is an Argentroom choice.
"""
import hashlib
import json
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parents[2]
ASSETS = ROOT / "engine/spektra-core/src/main/assets/spektra"
PHONE = ROOT / "app/src/main/assets/silverphase/stock_catalog.json"
PIN = Path(__file__).with_name("spektralab.json")
SILVER = "ilford_multigrade_iv_rc"


def read(path):
    return json.loads(path.read_bytes())


def write(path, obj, indent=2):
    path.write_text(json.dumps(obj, indent=indent, ensure_ascii=False) + "\n", encoding="utf-8")


def look(stock, entry, info, rating):
    slide = info["type"] == "positive"
    bw = info["channel_model"] == "bw"
    cine = info["use"] == "cine"
    paper = info["target_print"] or "kodak_2383"  # dormant on positive scans
    group = ("Slide" if slide else "Black & white" if bw else "Cinema" if cine
             else "Portrait" if "portra" in stock else entry["manufacturer"] + " · Negative")
    # Preserve a neutral characteristic curve. The profile supplies the colour response.
    scale = [1, 1, 1] if bw else [0.8, 1.0, 1.8]
    grain = dict(active=True, sublayersActive=True, blur=0.6,
                 agxParticleScale=[round(c * rating, 3) for c in scale],
                 uniformity=[0.96, 0.96, 0.96] if bw else [0.98, 0.98, 0.99],
                 blurDyeCloudsUm=1.0, microStructure=[0.0, 30])
    film = dict(densityCurveGamma=1.0, grain=grain,
                halation=dict(active=True, halationAmount=1.0, scatterAmount=1.0),
                dirCouplers=dict(active=not bw, amount=1.0, inhibitionInterlayer=1.0))
    enlarger = dict(yFilterShift=0.0, mFilterShift=0.0)
    if bw:
        enlarger["paperGrade"] = "2"
    params = dict(filmProfile=stock, printProfile=paper,
                  io=dict(scanFilm=slide, outputColorSpace="SRGB"),
                  camera=dict(exposureCompensationEv=0.0), filmRender=film,
                  scanner=dict(unsharpMask=[0.7, 0.7]), enlarger=enlarger)
    return dict(id="stock_" + stock, name=entry["name"], group=group,
                description=entry["summary"], params=params)


def main(src):
    pin = read(PIN)
    for name, digest in pin["blobs"].items():
        b = (src / name).read_bytes()
        if hashlib.sha1(b"blob %d\0" % len(b) + b).hexdigest() != digest:
            raise SystemExit(f"Wrong revision of {name}, expected {pin['commit']}")
    sl = {s["id"]: s for s in read(src / pin["catalog"])["stocks"]}
    product = src / "engine/resources_product"
    wide, phone = read(ASSETS / "catalog.json"), read(PHONE)
    rows = {s["id"]: s for s in phone["stocks"]}
    filters = read(ASSETS / "filters/neutral_print_filters.json")
    for suffix in ("_colour", ""):
        packs = read(product / f"neutral_print_filters{suffix}.json")
        for paper, lights in packs.items():
            for k, triple in lights["TH-KG3"].items():
                if k in pin["films"]:
                    filters[paper]["TH-KG3"][k] = triple
    silver = []
    for index, k in enumerate(pin["films"]):
        path = product / "profiles" / (k + ".json")
        info = read(path)["info"]
        assert k == info["stock"] and info["stage"] == "filming"
        (ASSETS / "profiles" / path.name).write_bytes(path.read_bytes())
        meta = sl[k]
        slide = info["type"] == "positive"
        bw = info["channel_model"] == "bw"
        cine = info["use"] == "cine"
        group = ("color_reversal" if slide else "black_and_white" if bw else
                 "motion_picture_negative" if cine else "color_negative")
        unit = "EI" if cine else "ISO"
        balance = "tungsten" if info["reference_illuminant"] == "T" else "daylight"
        kind = "slide" if slide else "silver negative" if bw else "motion-picture negative" if cine else "colour negative"
        route = ("Direct positive scan." if slide else "Multigrade, grade 2." if bw else
                 "Printed on " + wide["stocks"][info["target_print"]]["name"] + ".")
        desc = f"{unit} {meta['iso']} · {balance} {kind}. {route}"
        entry = dict(name=meta["name"], manufacturer=meta["name"].split()[0],
                     kind="film", group=group, iso=meta["iso"], balance=balance,
                     order=100+index, summary=desc)
        if bw:
            silver.append(k)
            entry["monochrome"] = True
        wide["stocks"][k] = entry
        rows[k] = dict(id=k, name=entry["name"], stage="filming", use=info["use"],
                       type=info["type"], channelModel=info["channel_model"],
                       targetPrint=info["target_print"], hasPreviewLUT=False, pairedFilm=None,
                       cover=None, nominalSpeed=meta["iso"], speedUnit=unit,
                       speedSource=pin["repository"] + "/blob/" + pin["commit"] + "/" + pin["catalog"])
    phone["stocks"] = list(rows.values())
    presets = read(ASSETS / "presets.json")
    presets["_comment"] = "Original featured looks followed by one recipe per remaining film. See docs/PRESETS.md."
    featured = [p for p in presets["presets"] if not p["id"].startswith("stock_")]
    # The independent Film Lab generator owns its process recipes and calibrated
    # packs. Do not look them up in the upstream (non-Lab) grain ratings.
    experiments = [p for p in presets["presets"] if p["id"].startswith("stock_lab_")]
    covered = {p["params"]["filmProfile"] for p in featured + experiments}
    presets["presets"] = featured
    for k, entry in wide["stocks"].items():
        if entry["kind"] != "film" or k in covered or entry.get("experimental"):
            continue
        info = read(ASSETS / "profiles" / (k + ".json"))["info"]
        featured.append(look(k, entry, info, sl[k]["grain"]))
    featured.extend(experiments)
    write(ASSETS / "catalog.json", wide)
    write(PHONE, phone, 1)
    write(ASSETS / "filters/neutral_print_filters.json", filters, 4)
    write(ASSETS / "presets.json", presets)
    print(f"{len(featured)} looks. Additional SilverPrint.FILMS entries: {silver}")


if __name__ == "__main__":
    main(Path(sys.argv[1]))
