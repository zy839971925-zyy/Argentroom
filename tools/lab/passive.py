# SPDX-License-Identifier: GPL-3.0-only
"""Quartz 25: opt-in continuation outside the source H&D chart.

The source is SpektraLab's own product profile, NOT a Spektrafilm asset.
The derivative and its generator use GPLv3. No chart vectors are embedded.
"""
from __future__ import annotations
from bisect import bisect_right
import copy
import hashlib
import json
import math

from sensitometry import ASSETS, require

PARENT = "kodak_kodachrome_25"
KEY = "lab_quartz_25"


def transfer(d, options):
    x = d["log_exposure"]
    old = d["density_curves"]
    raw = d["density_curves_layers"]
    base, dye = d["base_density"], d["channel_density"]
    knot, q = options["knot_index"], options["floor_cmy"]
    require(.85 < x[knot] < .90 and len(q) == 3 and len(x) == len(raw) == 256, "Review shoulder")
    require(all(a > b for a, b in zip(x[1:], x)), "Unordered exposure")
    # Work in the same minimum-subtracted concentrations as filming.cpp.
    # The source has decreasing curves and the last row has the minimum.
    axis = []
    for c in range(3):
        require(all(abs(math.fsum(s[c] for s in layer) - total[c]) < 1e-12 for layer, total in zip(raw, old)),
                "Inconsistent source layer totals")
        require(all(a[c] >= b[c] for prev, cur in zip(raw, raw[1:]) for a, b in zip(prev, cur)),
                "Source sublayers are not monotone")
        axis.append([row[c] - old[-1][c] for row in old])
        require(0 < q[c] < axis[c][knot], "Invalid floor")

    # The shoulder is a fractional-linear map of remaining dye amount.
    # Its value and derivative match the parent at u=1. Calculate just
    # the equivalent position in each channel's existing layer table.
    warped = copy.deepcopy(raw)
    for c, values in enumerate(axis):
        anchor = values[knot]
        fraction = q[c] / anchor
        reverse = [-v for v in values]
        for i in range(knot + 1, len(x)):
            u = values[i] / anchor
            target = q[c] + (anchor - q[c]) * (1 - fraction) * u / (1 - fraction * u)
            j = bisect_right(reverse, -target) - 1
            require(knot <= j < len(x)-1 and values[j] > values[j+1], "Unbracketed concentration")
            t = (values[j] - target) / (values[j] - values[j+1])
            for p in range(3):
                a = raw[j][p][c]
                warped[i][p][c] = a + (raw[j+1][p][c] - a) * t

    # Native development subtracts minima once. Move the residual into
    # the spectral base so the total density is unchanged below the knot.
    last = warped[-1]
    shifted = [[[max(0., a-b) for a, b in zip(row, ref)] for row, ref in zip(points, last)]
               for points in warped]
    totals = [[math.fsum(v) for v in zip(*t)] for t in shifted]
    residual = [math.fsum(r[c] for r in last) - old[-1][c] for c in range(3)]
    require(max(abs(a-b) for a, b in zip(residual, q)) < 1e-10, "Unexpected dye residual")
    require(max(abs(totals[i][c] + q[c] - axis[c][i])
                for i in range(knot+1) for c in range(3)) < 1e-10, "Changed protected interval")
    for i, row in enumerate(dye):
        if base[i] is None or None in row:
            continue  # Do not fill absent wavelengths.
        require(min(row) >= 0, "A signed dye invalidates the passive bound")
        base[i] += math.fsum(w*v for w, v in zip(row, residual))
        require(base[i] >= options["floor_D"] - 1e-7, "Passive floor violated")
    require(all(math.isfinite(v) and v >= 0 for row in totals for v in row), "Bad density")
    d["density_curves"], d["density_curves_layers"] = totals, shifted
    # The new shoulder is tabulated, no longer a Gaussian CDF mixture.
    d.pop("density_curves_model")


def profile(stock, title, source, options):
    require(stock == KEY and source["profile"] == PARENT and source["license"] == "GPLv3",
            "Review Quartz provenance")
    blob = (ASSETS / "profiles" / (PARENT + ".json")).read_bytes()
    require(hashlib.sha256(blob).hexdigest() == source["sha256"], "Stale Quartz parent")
    result = json.loads(blob)
    result["info"].update(stock=stock, name=title)
    transfer(result["data"], options)
    result["metadata"] = dict(
        version="film-lab-1",
        copyright="Hanze Qiu / SpektraLab; modified by Argentroom contributors",
        license="GPL-3.0-only; source profile copyright and notices preserved below",
        datasource=source["url"],
        modifications="2026-12-16: opt-in passive highlight continuation, new ID/name, "
                      "sublayer remapping, transferred residual into base, removed obsolete CDF "
                      "description. No change to layer sensitivities or dye spectra. "
                      "The original fit residuals refer to the unmodified source only.",
        parent_metadata=result["metadata"],
    )
    return result
