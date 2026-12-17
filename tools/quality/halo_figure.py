#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Draw measured RGB swatches, not approximated or smoothed red intensities."""
import argparse
import json
from pathlib import Path

import numpy as np

from film_matrix import require
from halo_edges import cases
from halo_report import read


def chart(left, right):
    suite = {c.name: c for c in cases(True, True, True)}
    def measured(folder):
        selected = json.loads((folder / "cases.json").read_text())["tests"]
        require({"ev0-usm1", "ev0-usm0"} <= selected.keys() <= suite.keys(), "Missing or unknown cases")
        return read([folder], {name: suite[name] for name in selected})[1]
    a, b = measured(left), measured(right)
    on, off = "ev0-usm1", "ev0-usm0"
    require(a[on][0] == a[off][0] == b[on][0] == b[off][0], "Mismatched inputs")
    require(np.array_equal(a[off][2], b[off][2]), "Unsharpened guide changed")
    out = ['<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 960 390" '
           'role="img" aria-labelledby="title desc">',
           '<title id="title">800T: the first pixel outside a light</title>',
           '<desc id="desc">From a white disc, move eleven pixels into a dark field. '
           'Each cell is one measured sRGB pixel; numbers below are red channel levels.</desc>',
           '<rect width="960" height="390" rx="16" fill="#171b20"/>',
           '<g font-family="DejaVu Sans, sans-serif" fill="#f6f4eb">',
           '<text x="32" y="42" font-size="24" font-weight="bold">800T / 2383</text>',
           '<text x="928" y="42" font-size="15" text-anchor="end" fill="#bec4c9">'
           'WHITE DISC   ·   FAST   ·   0 EV HEADROOM   ·   EDR</text>',
           '<path d="M32 61H928" stroke="#464a51"/>',
           '<text x="32" y="89" fill="#c5c9ce" font-size="15">Distance (px)</text>',
           '<rect x="249" y="68" width="60" height="267" rx="8" fill="#3d312b"/>']
    for i in range(12):
        out.append(f'<text x="{217 + 62 * i}" y="89" text-anchor="middle" font-size="15" '
                   f'fill="{"#ffbb81" if i == 1 else "#c5c9ce"}">{i}</text>')
    for row, (name, values) in enumerate([("No sharpening", a[off]), ("Before", a[on]), ("After", b[on])]):
        y = 102 + row * 80
        out.append(f'<text x="32" y="{y+28}" font-size="17">{name}</text>')
        # Each profile includes four samples inside the edge (negative distances).
        for i, (r, g, blue) in enumerate(np.rint(values[2][4:16]).astype(int)):
            x = 186 + 62 * i
            out.append(f'<rect x="{x}" y="{y}" width="62" height="42" fill="#{r:02x}{g:02x}{blue:02x}"/>')
            out.append(f'<text x="{x+31}" y="{y+63}" text-anchor="middle" font-size="15" '
                       f'fill="{"#ffbb81" if i == 1 else "#c5c9ce"}">{r}</text>')
    out += ['<text x="32" y="366" font-size="15" fill="#bec4c9">'
            'One sample per cell. Numbers: red in encoded sRGB (0–255). 0 px: last lit sample.</text>',
            '</g></svg>']
    return "\n".join(out) + "\n"


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--before", type=Path, required=True)
    cli.add_argument("--after", type=Path, required=True)
    cli.add_argument("--out", type=Path, required=True)
    args = cli.parse_args()
    svg = chart(args.before, args.after)
    with args.out.open("x", encoding="utf-8") as file:
        file.write(svg)
