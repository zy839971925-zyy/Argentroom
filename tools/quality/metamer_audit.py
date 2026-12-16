#!/usr/bin/env python3
"""Stress-test one-RGB/one-film guarantees on observed and equal-XYZ greens.

The first pair is measured reflectance; the second, explicitly synthetic,
is centred on it and differs only in the illuminant-weighted CMF null space.
Neither group includes measured film output. GPL-3.0-only.
"""
from __future__ import annotations

import argparse
import csv
from itertools import combinations
import json
from pathlib import Path
import tempfile

import colour
import numpy as np

import film_matrix as fm
from film_matrix import require
import observer_audit as model
import spectral_audit as audit


def equal_xyz(pairs, mapping):
    """Orthogonally remove the three visible coordinates; never clip wavelengths."""
    pairs = np.asarray(pairs, float)
    mapping = np.asarray(mapping, float)
    require(mapping.shape == (81, 3) and np.linalg.matrix_rank(mapping) == 3, "CMF rank")
    require(pairs.ndim == 3 and pairs.shape[1:] == (2, 81) and len(pairs) and
            ((0 <= pairs) & (pairs <= 1)).all(), "Invalid starting spectra")
    centre = pairs.mean(axis=1)
    difference = (pairs[:, 0] - pairs[:, 1]) / 2
    q, _ = np.linalg.qr(mapping, mode="reduced")
    invisible = difference - (difference @ q) @ q.T
    room = np.minimum(centre, 1 - centre)
    bound = np.full_like(room, np.inf)
    np.divide(room, np.abs(invisible), out=bound, where=invisible != 0)
    scale = np.minimum(1., bound.min(axis=1) * (1 - 1e-12))
    invisible *= scale[:, None]
    result = np.stack((centre + invisible, centre - invisible), axis=1)
    require(((0 <= result) & (result <= 1)).all(), "Projection exceeded reflectance bounds")
    require(np.max(abs(result @ mapping - (centre @ mapping)[:, None, :])) < 1e-12,
            "Projection changed XYZ")
    return result, scale


def controls(light, spectra):
    spd, matrix = model.reference(light)
    cmf = model.read_constant(fm.CPP / "model/spectral.cpp", "kCieCmf1931", (81, 3))
    mapping = spd[:, None] * cmf / (spd @ cmf[:, 1])
    xyz = np.vstack((np.ones((1, 81)), spectra)) @ mapping
    lab = colour.XYZ_to_Lab(xyz, colour.XYZ_to_xy(xyz[0]))
    green = np.flatnonzero(model.classify(xyz))
    require(len(green) > 1 and 0 not in green, "No green test pairs")
    candidates = np.array(list(combinations(green, 2)))
    de = colour.delta_E(lab[candidates[:, 0]], lab[candidates[:, 1]])
    valid = (de > 0) & (de <= 1)
    require(valid.any(), "No two measured greens within one input delta-E 2000")
    ids = candidates[valid] - 1
    measured = spectra[ids]
    projected, scale = equal_xyz(measured, mapping)
    require(np.all(scale > 0) and np.all(np.ptp(projected, axis=1).max(axis=1) > 1e-7),
            "Degenerate metamer pair")
    patches = np.vstack((np.ones((1, 81)), measured.reshape(-1, 81), projected.reshape(-1, 81)))
    rgb = (patches @ mapping) @ np.linalg.inv(matrix.T)
    n = len(ids)
    require(((-.001 <= rgb) & (rgb <= 1.001)).all(), "Out-of-domain input")
    close = rgb[-2*n:].reshape(n, 2, 3)
    require(np.ptp(close, axis=1).max() < 1e-12, "Unequal RGB for synthetic pair")
    # Force identical float inputs, including in the last binary digit.
    close[:, 1] = close[:, 0]
    return patches * spd, rgb, ids, de[valid], scale


def difference(pair):
    lab = audit.lab(pair.reshape(-1, 3)).reshape(len(pair), 2, 3)
    a, b = lab[:, 0], lab[:, 1]
    valid = ~audit.clipped(pair.reshape(-1, 3)).reshape(len(pair), 2).any(axis=1)
    hue = np.abs(audit.angular_shift(a, b))
    return (colour.delta_E(a, b), np.linalg.norm(a - b, axis=1),
            np.where(valid, hue, np.nan), ~valid)


def examine(binary, work, table):
    label, spectra = model.calibration_check(table)
    require(label.startswith(("Morimoto", "Griffith")), "Expected a measured reflectance source")
    catalogue, _, routes = fm.routes()
    materials = {}
    for film, paper, direct, _ in routes:
        if catalogue[film]["channelModel"] == "color":
            data = json.loads((fm.ASSETS / "profiles" / (film + ".json")).read_text())
            materials.setdefault(data["info"]["reference_illuminant"], {})[(film, paper, direct)] = data["data"]
    rows = []
    for light, materials_by_route in materials.items():
        radiance, rgb, ids, source, scale = controls(light, spectra)
        n = len(ids)
        path = work / "sources.txt"
        audit.write_input(path, rgb)
        requests = [(*r, tag) for r in materials_by_route for tag in ("xy_film_log_raw", "fit_oklch")]
        legs = iter(audit.native(binary, path, requests, len(rgb)))
        films, oracle = {}, []
        for route, profile in materials_by_route.items():
            levels, display = next(legs), next(legs)
            target = model.integral(radiance, profile, levels[0])
            films[route] = (display, target)
            oracle.append((*route, "integral_oklch", *("%.9g" % x for x in target.flat)))
        for route, frame in zip(materials_by_route, audit.native(binary, path, oracle, len(rgb)), strict=True):
            display, target = films[route]
            require(np.array_equal(display[-2*n::2], display[-2*n+1::2]),
                    "Identical RGB did not produce identical digital output")
            measured, equal = frame[1:].reshape(2, n, 2, 3)
            real_de, _, _, _ = difference(measured)
            synth_de, d76, dh, clipped = difference(equal)
            response = target[-2*n:].reshape(n, 2, 3)
            ev = np.abs(model.centre(response[:, 0] - response[:, 1]) / model.LOG2_TO_LOG10)
            k = int(np.argmax(d76))
            rows.append(dict(
                source=label, film=route[0], paper=route[1], direct=route[2], light=light,
                pairs=n, min_scale=float(scale.min()),
                measured_input_de00_max=float(source.max()),
                measured_output_de00_median=float(np.median(real_de)),
                measured_output_de00_max=float(real_de.max()),
                matched_hue_n=int(np.isfinite(dh).sum()), clipped_pairs=int(clipped.sum()),
                equal_input_output_de00_median=float(np.median(synth_de)),
                equal_input_output_de00_max=float(synth_de.max()),
                equal_input_output_hue_median=audit.median(dh),
                equal_input_max_layer_ev=float(ev.max()), max_de76_pair_0=int(ids[k, 0]),
                max_de76_pair_1=int(ids[k, 1]), worst_pair_minimax_floor_de76=float(d76[k]/2),
            ))
    return rows


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("out", type=Path)
    cli.add_argument("--japan", type=Path, required=True)
    cli.add_argument("--tilden", type=Path, required=True)
    cli.add_argument("--probe", type=Path)
    cli.add_argument("--jobs", type=int, default=2)
    args = cli.parse_args()
    rows = []
    with tempfile.TemporaryDirectory() as tmp:
        path = Path(tmp)
        engine = args.probe or fm.compile_probe(path, args.jobs, True, "spectral_probe")
        for table in (args.japan, args.tilden):
            group = examine(engine, path, table)
            for light in ("D55", "T"):
                subset = [r for r in group if r["light"] == light]
                print(group[0]["source"], light, len(subset), "stocks", subset[0]["pairs"], "pairs", flush=True)
                for k in ("measured_output_de00_median", "equal_input_output_de00_median",
                          "equal_input_output_de00_max", "worst_pair_minimax_floor_de76"):
                    v = [r[k] for r in subset]
                    print(k, "median / max across stocks", round(np.median(v), 5), round(max(v), 5))
            rows.extend(group)
    require({r["source"] for r in rows} == {"Morimoto-2021-validation", "Griffith-2023-tuning"},
            "Pass both measured tables")
    args.out.parent.mkdir(parents=True, exist_ok=True)
    with args.out.open("w", newline="", encoding="utf-8") as output:
        writer = csv.DictWriter(output, rows[0].keys(), lineterminator="\n")
        writer.writeheader()
        for row in rows:
            writer.writerow({k: f"{v:.7g}" if isinstance(v, float) else v for k, v in row.items()})
    print("Equal-XYZ pairs are synthetic. No physical film, scanner or mobile accuracy measured.")


if __name__ == "__main__":
    main()
