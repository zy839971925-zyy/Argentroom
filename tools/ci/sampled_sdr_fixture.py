#!/usr/bin/env python3
"""Generate a deterministic non-personal 6144×8192 baseline JPEG, offline and without a full raster."""
# SPDX-License-Identifier: GPL-3.0-only
import argparse
from hashlib import sha256
from pathlib import Path
from struct import pack


def segment(marker: int, payload: bytes) -> bytes:
    return b"\xff" + bytes([marker]) + pack(">H", len(payload) + 2) + payload


def fixture() -> bytes:
    width, height = 6144, 8192
    result = bytearray(b"\xff\xd8")
    result += segment(0xE0, b"JFIF\0\x01\x01\x00\x00\x01\x00\x01\x00\x00")
    # Constant 8×8 blocks: DC quantization 8 gives the level-shifted sample
    # exactly, and all AC coefficients are zero. 4:4:4 avoids chroma rounding.
    result += segment(0xDB, b"\x00" + bytes([8]) * 64)
    result += segment(0xC0, pack(">BHHB", 8, height, width, 3)
                      + bytes([1, 0x11, 0, 2, 0x11, 0, 3, 0x11, 0]))
    dc = b"\x00" + bytes([0, 0, 0, 12] + [0] * 12) + bytes(range(12))
    ac = b"\x10" + bytes([1] + [0] * 15) + b"\x00"
    result += segment(0xC4, dc + ac)  # DC categories, then only the EOB AC code.
    result += segment(0xDA, bytes([3, 1, 0, 2, 0, 3, 0, 0, 63, 0]))
    palette = ((79, 171, 103), (94, 94, 85), (130, 112, 176), (203, 109, 153))
    white = (249, 128, 128)
    prior = [0, 0, 0]
    accumulator = pending = 0

    def bits(value: int, count: int) -> None:
        nonlocal accumulator, pending
        accumulator = (accumulator << count) | value
        pending += count
        while pending >= 8:
            pending -= 8
            byte = accumulator >> pending
            result.append(byte)
            if byte == 255:
                result.append(0)  # entropy-coded byte stuffing
            accumulator &= (1 << pending) - 1

    for y in range(height // 8):
        level = (y // 2) % 43 - 21
        half = 2 * (y >= height // 16)
        left = palette[half]
        right = palette[half + 1]
        for x in range(width // 8):
            candidate = left if x < width // 16 else right
            if (358 <= x < 408 and 486 <= y < 538) or (145 <= x < 155 and 190 <= y < 194):
                samples = white
            else:
                samples = (candidate[0] + level, candidate[1], candidate[2])
            for i, sample in enumerate(samples):
                current = sample - 128
                delta = current - prior[i]
                prior[i] = current
                category = abs(delta).bit_length()
                bits(category, 4)  # canonical DC code, one of twelve length-4 symbols
                if category:
                    bits(delta if delta >= 0 else delta + (1 << category) - 1, category)
                bits(0, 1)  # AC end of block
    if pending:
        bits((1 << (8 - pending)) - 1, 8 - pending)
    result += b"\xff\xd9"
    return bytes(result)


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--out", type=Path, default=Path("argentroom-test-50mp.jpg"))
    args = cli.parse_args()
    payload = fixture()
    digest = sha256(payload).hexdigest()
    if len(payload) != 1_478_739 or digest != "14857f76a8e85ae4e5753c15664473a33d4b307af60f8646cbd2203ddf932b40":
        raise SystemExit("Synthetic JPEG identity changed")
    with args.out.open("xb") as output:
        output.write(payload)
    print(digest, args.out)
