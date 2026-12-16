# SPDX-License-Identifier: GPL-3.0-only
"""Argentroom Film Lab: constrained, deterministic small-data spectral models.

The paper/film design inputs are *not* manufacturer scans.  This module creates
native profiles (not screen LUTs).  It uses the engine's existing RGB spectrum
only to normalize each channel at a neutral exposure.  It never exports that
table or the coefficients of the reference data to the generated materials.
"""
from __future__ import annotations

import math
from pathlib import Path
import re
import struct

ROOT = Path(__file__).resolve().parents[2]
CORE = ROOT / "engine/spektra-core/src/main"
ASSETS = CORE / "assets/spektra"
BANDS = list(range(380, 781, 5))


def require(ok, message):
    if not ok:
        raise ValueError(message)


def gaussian(x, centre, width):
    return math.exp(-0.5 * ((x - centre) / width) ** 2)


def erf_gate(x, low, rise, high, fall):
    return ((1 + math.erf((x - low) / (math.sqrt(2) * rise))) *
            (1 - math.erf((x - high) / (math.sqrt(2) * fall))) * .25)


def _native(file, name, n):
    """Read local constants, never evaluate code from source files."""
    text = (CORE / "cpp" / file).read_text(encoding="utf-8")
    match = re.search(r"\b" + re.escape(name) + r"\[[^=]+=\s*\{(.*?)\};", text, re.S)
    require(match, "Cannot identify native constant " + name)
    values = re.sub(r"//[^\n]*", "", match[1])
    values = [float(v.removesuffix("f")) for v in re.sub(r"[{},]", " ", values).split()]
    require(len(values) == n and all(math.isfinite(v) for v in values), "Bad " + name)
    return values


def _mitchell(t):
    """Native cubic interpolation at interior calibration points only."""
    t *= 191
    for i in range(math.floor(t) - 1, math.floor(t) + 3):
        require(0 <= i < 192, "White outside the interpolation domain")
        d = abs(t - i)
        weight = ((7 * d ** 3 - 12 * d ** 2 + 16 / 3) if d < 1 else
                  (-7 / 3 * d ** 3 + 12 * d ** 2 - 20 * d + 32 / 3)) / 6
        yield i, weight


def native_white(light):
    """Spectrum presented to a stock by linear unit ProPhoto RGB."""
    if light == "D55":
        lamp = _native("spektra.cpp", "kD55Illuminant", 81)
        matrix = _native("runtime/stages/filming.cpp", "kProPhotoToXyzD55", 9)
    else:
        require(light == "T", f"Unsupported reference: {light}")
        lamp = _native("model/film_reference.h", "kTungstenFilmIlluminant", 81)
        matrix = _native("model/film_reference.h", "kProPhotoToXyzTungsten", 9)
    total = sum(matrix)
    x, y = sum(matrix[:3]) / total, sum(matrix[3:6]) / total
    path = ASSETS / "luts/spectral_upsampling/irradiance_xy_tc.npy"
    with path.open("rb") as stream:
        prefix = stream.read(10)
        require(prefix[:8] == b"\x93NUMPY\x01\x00", "Expected native NPY 1.0")
        header = stream.read(int.from_bytes(prefix[8:], "little"))
        origin = stream.tell()
        require(all(term in header for term in (
            b"'<f2'", b"'fortran_order': False", b"(192, 192, 81)")), "Unexpected Hanatos LUT")
        ref = [0.] * 81
        for i, a in _mitchell((1 - x) ** 2):
            for j, b in _mitchell(y / (1 - x)):
                stream.seek(origin + (i * 192 + j) * 162)
                spectrum = struct.unpack("<81e", stream.read(162))
                for k, v in enumerate(spectrum):
                    ref[k] += total * a * b * v
    return lamp, ref


def sensitivity(response, light, window):
    """Scale each sensitivity once so 18% neutral lands at log10 exposure 0.

    Preserve the native erf-window normalization against the *reference lamp*.
    The exposure is evaluated under the engine's reconstructed white, not a
    chosen per-layer hue offset. Floor negligible tails for finite JSON data.
    """
    lamp, white = native_white(light)
    transmission = [erf_gate(w, *window) if window else 1. for w in BANDS]
    columns = []
    for c in range(3):
        s = [max(1e-10, response(w)[c]) for w in BANDS]
        bare = sum(a * b for a, b in zip(s, lamp))
        covered = sum(a * b * t for a, b, t in zip(s, lamp, transmission))
        raw = sum(a * b * t for a, b, t in zip(s, white, transmission)) * bare / covered
        require(math.isfinite(raw) and raw > 0, "Invalid lamp sensitivity")
        columns.append([math.log10(a / (.18 * raw)) for a in s])
    return [list(row) for row in zip(*columns)]


def fit_channel(max_density, mid_density, gamma, reversal=False, pivot=0.0):
    """Fit a three-layer characteristic from peak, density and local gamma.

    Fix layer allocation / separation as explicit design priors. A monotonic
    1-D solve sets the density at the pivot, then scale the log-exposure axis
    by the analytic derivative to give the desired absolute slope. The signed
    derivative is negative for reversal. Density excludes the base.
    """
    require(0 < mid_density < max_density and gamma > 0, "Invalid H&D constraints")
    polarity = -1 if reversal else 1
    offsets = (-.82, .08, .96)
    widths = (.53, .54, .62)
    amplitudes = [max_density * a for a in (.29, .42, .29)]
    lo, hi = -8., 8.
    for _ in range(58):
        p = .5 * (lo + hi)
        d = sum(a * .5 * math.erfc((centre - p) / (s * math.sqrt(2)))
                for a, centre, s in zip(amplitudes, offsets, widths))
        if d < mid_density:
            lo = p
        else:
            hi = p
    slope = sum(a * gaussian(p, centre, sigma) / (math.sqrt(2 * math.pi) * sigma)
                for a, centre, sigma in zip(amplitudes, offsets, widths))
    scale = slope / gamma
    require(.06 < scale < 3.5, "Ill-conditioned H&D fit")
    return ([pivot + polarity * (o - p) * scale for o in offsets],
            amplitudes, [s * scale for s in widths])


def hd_curves(constraints, reversal=False, pivots=(0., 0., 0.)):
    """Return full native curves and their layer/channel decomposition."""
    require(len(constraints) == len(pivots) == 3, "Three density channels required")
    fitted = [fit_channel(*params, reversal, pivot) for params, pivot in zip(constraints, pivots)]
    model = dict(model_type="cdfs")
    for k, arrays in zip(("centers", "amplitudes", "sigmas"), zip(*fitted)):
        model[k] = list(arrays)
    axis = [(-3.5 if reversal else -3.) + i * 7 / 255 for i in range(256)]
    curves, layers = [], []
    for x in axis:
        parts = []
        for layer in range(3):
            row = []
            for centres, amplitudes, sigmas in fitted:
                d = (centres[layer] - x) / (math.sqrt(2.) * sigmas[layer])
                row.append(amplitudes[layer] * .5 * math.erfc(-d if reversal else d))
            parts.append(row)
        layers.append(parts)
        curves.append([sum(col) for col in zip(*parts)])
    return dict(log_exposure=axis, density_curves=curves, density_curves_layers=layers,
                density_curves_model=model)


def trace(base, dyes, mid):
    return [b + sum(c * d for c, d in zip(row, mid)) for b, row in zip(base, dyes)]


def canonical(v):
    """Nine significant figures for new scalar data; do not round inherited arrays."""
    if isinstance(v, dict):
        return {k: canonical(x) for k, x in v.items()}
    if isinstance(v, (list, tuple)):
        return [canonical(x) for x in v]
    if isinstance(v, float):
        require(math.isfinite(v), "Non-finite spectral datum")
        return float(format(v, ".9g"))
    return v
