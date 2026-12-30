#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Materialize the original small-preview input to stdout; no NumPy or network required."""
import hashlib
import struct
import sys

from gen_goldens import CHART_PATCHES

# NumPy PCG64(20260529) state *before* the very first sample. These fixed
# values avoid reproducing NumPy SeedSequence and are specific to this fixture.
STATE = 206997675778198613345291266225148228744
INC = 201725296764033668738562926779877230995
MULT = 0x2360ED051FC65DA44385DF649FCCF645
EXPECTED = "cb58d39ad17a44b5e0776026a591550d4c94f60df4f1caba82c79a17b15baeb5"


def fixture():
    # Same little-endian Float64 layout and arithmetic as make_test_image(384)[:200].
    mask64 = (1 << 64) - 1
    mask128 = (1 << 128) - 1
    state = STATE
    w, h = 384, 200
    grid = [i * (1.0 / (w - 1)) for i in range(w)]
    grid[-1] = 1.0
    data = bytearray()
    pack = struct.Struct("<d").pack
    for y in range(h):
        for x in range(w):
            color = (grid[x], grid[y], .5 * (grid[x] + grid[y]))
            if 96 <= x < 288 and 96 <= y < 288:
                color = CHART_PATCHES[((y - 96) // 48) * 6 + ((x - 96) // 32)]
            for c in color:
                state = (state * MULT + INC) & mask128
                bits = ((state >> 64) ^ state) & mask64
                rot = state >> 122
                word = ((bits >> rot) | (bits << ((-rot) & 63))) & mask64
                dither = ((word >> 11) * 2.0**-53 - .5) * 1e-3
                data.extend(pack(max(0.0, c + dither)))
    if hashlib.sha256(data).hexdigest() != EXPECTED:
        raise ValueError("small-preview input differs from the historical fixture")
    return data


if __name__ == "__main__":
    sys.stdout.buffer.write(fixture())
