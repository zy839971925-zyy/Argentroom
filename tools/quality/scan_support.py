#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Scan-side support of each profile, not the input sensitivity of a film.

Reconstruct the 81-band XYZ integral *before* a scanner transform, glare,
display gamut mapping or clipping. Use the production D50/K75P and CMF
tables and the production missing-sample policy. Do not invent dye tails.
"""
from __future__ import annotations

import argparse
import csv
from dataclasses import dataclass
from functools import lru_cache
import hashlib
import json
from pathlib import Path

import numpy as np

import film_matrix as fm
from observer_audit import read_constant


@lru_cache(maxsize=2)
def weights(lamp: str):
    fm.require(lamp in ("D50", "K75P"), "Unrecognised scan illuminant")
    src = fm.CPP / "model"
    cmf = read_constant(src / "spectral.cpp", "kCieCmf1931", (81, 3))
    spd = read_constant(src / "color_output.cpp", "kIlluminant" + lamp, (81,))
    norm = {"D50": 24.451263183234168, "K75P": 31.24235608016079}[lamp]
    fm.require(np.all(spd > 0) and np.all(cmf >= 0), "Bad viewing weights")
    values = cmf.astype(np.float32).astype(float) * spd.astype(np.float32)[:, None] / norm
    fm.require(abs(values[:, 1].sum() - 1) < 5e-6, "Unexpected white normalisation")
    values.flags.writeable = False
    return values


def array(values, shape):
    data = np.asarray(values, dtype=object)
    fm.require(data.shape == shape and all(
        v is None or type(v) in (float, int) and np.isfinite(v) for v in data.flat
    ), "Expected a finite number or null in each spectral cell")
    result = data.astype(np.float32).astype(float)
    fm.require(not np.isinf(result).any(), "Non-finite spectral coefficient")
    return result


@dataclass(frozen=True)
class Scan:
    stock: str
    sha256: str
    info: dict
    dye: np.ndarray
    base: np.ndarray

    @classmethod
    def load(cls, path: Path):
        blob = path.read_bytes()
        doc = json.loads(blob)
        data = doc["data"]
        fm.require(data["wavelengths"] == list(range(380, 781, 5)), "Wrong scan grid")
        dye = array(data["channel_density"], (81, 3))
        base = array(data["base_density"], (81,))
        model = cls(path.stem, hashlib.sha256(blob).hexdigest(), doc["info"], dye, base)
        fm.require(np.any(model.valid), "No valid scan bands: " + path.stem)
        return model

    @property
    def valid(self):
        # runtime/stages/scanning.cpp: cmy_to_log_xyz. Missing even one
        # dye coefficient makes that wavelength's product undefined.
        return np.isfinite(self.dye).all(axis=1) & np.isfinite(self.base)

    @property
    def table(self):
        return weights(self.info["viewing_illuminant"])

    def xyz(self, cmy):
        cmy = np.asarray(cmy, dtype=float)
        fm.require(cmy.ndim == 2 and cmy.shape[1] == 3 and cmy.size and
                   np.isfinite(cmy).all(), "Expected a finite N×3 print-density array")
        keep = self.valid
        density = cmy @ self.dye[keep].T + self.base[keep]
        with np.errstate(over="raise", invalid="raise"):
            power = np.power(10., -density)
            xyz = power @ self.table[keep]
        fm.require(np.isfinite(xyz).all(), "Undefined scan integral")
        # Do not clip a reflectance > 1. Such a prediction is diagnostic.
        return xyz, np.count_nonzero(power > 1 + 1.e-6, axis=1)

    def summary(self):
        keep = self.valid
        lo, hi = np.flatnonzero(keep)[[0, -1]]
        omitted = 100 * self.table[~keep].sum(axis=0) / self.table.sum(axis=0)
        return dict(stock=self.stock, stage=self.info["stage"], support=self.info["support"],
                    model=self.info["channel_model"], light=self.info["viewing_illuminant"],
                    first_nm=380 + lo * 5, last_nm=380 + hi * 5,
                    missing=np.count_nonzero(~keep), internal_missing=np.count_nonzero(~keep[lo:hi+1]),
                    **{"absent_white_" + k + "_pct": f"{x:.6f}" for k,x in zip("xyz", omitted)})


def catalogue():
    rows = []
    for group in ("profiles", "processes"):
        for path in sorted((fm.ASSETS / group).glob("*.json")):
            rows.append(dict(group=group, **Scan.load(path).summary()))
    fm.require(len(rows) == len({r["stock"] for r in rows}) and rows, "Duplicate or empty catalogue")
    return rows


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("csv", type=Path)
    args = cli.parse_args()
    rows = catalogue()
    args.csv.parent.mkdir(exist_ok=True, parents=True)
    with args.csv.open("w", encoding="utf-8", newline="") as f:
        out = csv.DictWriter(f, fieldnames=rows[0], lineterminator="\n")
        out.writeheader()
        out.writerows(rows)
    print(len(rows), "models;", sum(r["missing"] > 0 for r in rows), "have a gap;",
          sum(r["internal_missing"] > 0 for r in rows), "have interior gaps")
    for channel in "xyz":
        key = "absent_white_" + channel + "_pct"
        high = max(rows, key=lambda r: float(r[key]))
        print(key, high[key], high["stock"])


if __name__ == "__main__":
    main()
