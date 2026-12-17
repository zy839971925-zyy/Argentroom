#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Inventory the full material catalogue; audit the two clients against native data.

The evidence grade concerns the emulsion model. It never rates a film's
aesthetics, or the accuracy of a particular photograph. The ledger includes
imports so that 'ungraded' is not confused with 'measured'.
"""
from __future__ import annotations

import argparse
import csv
import hashlib
import io
import json
import math

import build_profiles as lab
from sensitometry import ASSETS, BANDS, ROOT, require

LEDGER = lab.HERE / "catalogue.csv"
CURVE_SOURCES = lab.PHONE.with_name("curve_sources.json")
UPSTREAM = ROOT / "tools/upstream"
REFIT = frozenset(lab.read(lab.HERE / "refit.json")["original"])
SILVER = {
    "kodak_tri_x_400", "kodak_tmax_100", "ilford_hp5_plus_400",
    "fujifilm_neopan_acros_100_ii", lab.SILVER,
}
FIELDS = ("id", "stage", "type", "process", "reference", "target_print", "edr",
          "grade", "lineage", "revision", "parent", "sources", "terms", "sha256")


def check_grid(key, data):
    def check(ok, name):
        require(ok, f"{key}: invalid {name}")

    check(data["wavelengths"] == BANDS, "spectral grid")
    axis = data["log_exposure"]
    check(len(axis) == 256 and all(math.isfinite(v) for v in axis) and
          all(a < b for a, b in zip(axis, axis[1:])), "log exposure")
    for name, samples in (("log_sensitivity", BANDS), ("channel_density", BANDS),
                          ("density_curves", axis)):
        rows = data[name]
        check(len(rows) == len(samples) and all(len(row) == 3 for row in rows), name)
        for channel in zip(*rows):
            # A null band denotes missing evidence, NOT a zero response. A few
            # original H&D curves also have missing samples near an endpoint.
            observed = [v for v in channel if v is not None]
            check(observed and all(math.isfinite(v) for v in observed), name)


def lineage(key, body, sources, products, pins):
    """Curated sources. Unknown keys must not silently inherit a licence."""
    if key in sources["materials"]:
        spec = sources["materials"][key]
        refs = spec["sources"]
        source = sources["sources"][refs[0]]
        parent = source.get("profile", "")
        return dict(grade=spec["grade"], lineage="film-lab", revision=source.get("revision", "materials-v1"),
                    parent=parent, sources=";".join(refs),
                    terms=("GPL-3.0-only" if key == lab.passive.KEY else
                           "CC-BY-SA-4.0" if parent else "GPL-3.0-only"))
    if key in products["films"]:
        source = "engine/resources_product/profiles/" + key + ".json"
        blob = hashlib.sha1(b"blob " + str(len(body)).encode() + b"\0" + body).hexdigest()
        require(blob == products["blobs"][source], f"{key}: SpektraLab blob changed")
        return dict(grade="U", lineage="spektralab", revision=products["commit"],
                    parent="", sources="metadata", terms="GPLv3")
    if key in SILVER:
        return dict(grade="U", lineage="silverphase-product", revision=pins["silverphase_sha"],
                    parent="", sources="metadata", terms="GPLv3")
    require(key in REFIT or key == "cinestill_800t",
            f"{key}: register source and licence before shipping")
    return dict(grade="U", lineage="spektrafilm-via-silverphase", revision=pins["profile_refit_sha"],
                parent="kodak_vision3_500t" if key == "cinestill_800t" else "",
                sources="upstream_pin.json", terms="CC-BY-SA-4.0")


def audit():
    sources = lab.settings()
    products = lab.read(UPSTREAM / "spektralab.json")
    pins = lab.read(UPSTREAM / "upstream_pin.json")["assets"]
    phone = lab.read(lab.PHONE)["stocks"]
    app = {s["id"]: s for s in phone}
    wide = lab.read(ASSETS / "catalog.json")["stocks"]
    packs = lab.read(ASSETS / "filters/neutral_print_filters.json")
    files = {p.stem: p for p in (ASSETS / "profiles").glob("*.json")}
    require(len(app) == len(phone), "Duplicate stock id")
    require(set(files) == set(app) == set(wide), "Missing or orphaned material")
    require({key for key, row in app.items() if row.get("experimental")} ==
            set(sources["materials"]), "Film Lab shelf out of sync")
    require({key for key, row in app.items() if row["stage"] == "printing"} == set(packs),
            "Print pack list does not match printable media")
    rows = []
    for key in sorted(files):
        path = files[key]
        body = path.read_bytes().replace(b"\r\n", b"\n")
        data = lab.read(path)
        info = data["info"]
        check_grid(key, data["data"])
        for attr, client in (("stock", "id"), ("stage", "stage"), ("use", "use"),
                             ("type", "type"), ("channel_model", "channelModel"),
                             ("target_print", "targetPrint")):
            require(info[attr] == app[key].get(client), f"{key}: conflicting {attr}")
        paper = info["target_print"]
        if info["stage"] == "filming" and info["type"] == "negative":
            require(paper in packs and key in packs[paper]["TH-KG3"], f"{key}: no neutral pack")
            require(app[paper]["channelModel"] == info["channel_model"], f"{key}: mismatched paper")
        else:
            require(paper is None, f"{key}: unexpected print")
        row = lineage(key, body, sources, products, pins)
        if row["grade"] != "U":
            require(row["grade"] == app[key]["labGrade"] == wide[key]["labGrade"] ==
                    data["metadata"]["film_lab"]["grade"], f"{key}: evidence disagreement")
        rows.append(dict(id=key, stage=info["stage"], type=info["type"],
                         process=info["channel_model"], reference=info["reference_illuminant"],
                         target_print=paper or "", edr=int("edr_tone_map" in data["data"]),
                         **row, sha256=lab.sha(body)))
    return rows


def encode(records):
    sheet = io.StringIO(newline="")
    writer = csv.DictWriter(sheet, FIELDS, lineterminator="\n")
    writer.writeheader()
    writer.writerows(records)
    return sheet.getvalue().encode("utf-8")


# Short identifiers, not plots, proprietary data or an attribution by the
# manufacturers. Full relationships and document links stay in materials.json.
REFERENCES = {
    "ultra_parent": "Kodak Ultra Endura",
    "e4020": "Kodak E-4020",
    "aerial": "Kodak AS-2652",
    "reversal": "FOMAPAN R",
    "ortho": "ILFORD ORTHO PLUS",
    "warm": "ILFORD MULTIGRADE FB WARMTONE",
    "bypass": "Bleach bypass",
    "500t": "Kodak VISION3 500T",
    "prism64": "Spektrafilm · Kodachrome 64",
    "quartz25": "SpektraLab · K-14 25 / Kodak E-55",
    "2383": "Kodak 2383",
    "kodak_doublex": "Spektrafilm · Double-X",
    "5222": "Kodak H-1-5222",
    "kodak_trix": "Spektrafilm · Tri-X",
    "7266": "Kodak H-1-7266",
    "kodak_2302": "Spektrafilm · 2302",
    "2302": "Kodak 2302 / 3302",
}


def curve_sources(records):
    """Attach evidence to a specific opened curve, not just the shelf name."""
    require(set(REFERENCES) == set(lab.settings()["sources"]), "Update short references")
    entries = {}
    clocks = set()
    for row in records:
        short = {k: row[k] for k in ("grade", "lineage", "terms", "revision", "sha256")}
        key = row["id"]
        if row["grade"] != "U":
            short["reference"] = " · ".join(REFERENCES[k] for k in row["sources"].split(";"))
        elif key == "cinestill_800t" and row["parent"] == "kodak_vision3_500t":
            short["reference"] = REFERENCES["500t"]
        entries[key] = short
        if key in lab.cinema.INPUTS:
            for seconds in lab.cinema.INPUTS[key][2]:
                asset = lab.cinema.asset_id(key, seconds)
                if asset == key:
                    continue
                body = ASSETS / "processes" / (asset + ".json")
                data = lab.read(body)
                require(data["info"]["stock"] == key and
                        data["metadata"]["development_seconds"] == seconds and
                        data["metadata"]["film_lab"]["grade"] == short["grade"],
                        f"Unexpected process identity: {asset}")
                entries[asset] = dict(short, sha256=lab.sha(body.read_bytes().replace(b"\r\n", b"\n")))
                clocks.add(asset)
    require(clocks == {p.stem for p in (ASSETS / "processes").glob("*.json")},
            "Evidence missing for a development clock")
    lines = []
    for asset, entry in sorted(entries.items()):
        encoded = json.dumps(entry, sort_keys=True, ensure_ascii=False, separators=(",", ":"))
        lines.append(f"    {json.dumps(asset)}: {encoded}")
    return ('{\n  "schema": 1,\n  "profiles": {\n' + ",\n".join(lines) + '\n  }\n}\n').encode("utf-8")


if __name__ == "__main__":
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--write", action="store_true", help="Replace the reviewed inventory")
    args = ap.parse_args()
    results = audit()
    payload = encode(results)
    sources = curve_sources(results)
    if args.write:
        LEDGER.write_bytes(payload)
        CURVE_SOURCES.write_bytes(sources)
    else:
        require(LEDGER.read_bytes().replace(b"\r\n", b"\n") == payload, "Stale material ledger")
        require(CURVE_SOURCES.read_bytes().replace(b"\r\n", b"\n") == sources, "Stale curve sources")
    print(f"{len(results)} profiles including {sum(r['grade'] != 'U' for r in results)} Lab materials")
