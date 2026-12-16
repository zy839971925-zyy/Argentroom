#!/usr/bin/env python3
"""Three offline SDR charts that distinguish equal colour from equal RGB codes.

GPL-3.0-only. Generated tiles and ICC tag values are original test fixtures.
No downloaded profiles, licensed photographs, EXIF or device diagnostics.
See docs/INGRESS_CHART.md and ICC.1:2022 §§ 7–10, Annex G; CSS Color 4 §10.
"""
from __future__ import annotations

import argparse
import hashlib
import io
import json
from pathlib import Path
import struct
import zlib

import numpy as np

# Six grey patches, six natural-colour controls, six strong chromatic controls.
# These are constructed sRGB codes, NOT measurements from a colour target.
CONTROL = np.array(
    [[v] * 3 for v in (32, 80, 118, 160, 204, 235)] +
    [[39, 105, 61], [81, 156, 76], [143, 171, 59],
     [224, 189, 57], [189, 125, 97], [129, 82, 73],
     [226, 49, 28], [26, 213, 46], [10, 131, 198],
     [86, 58, 219], [199, 64, 153], [22, 197, 177]], dtype=np.uint8)
# Six different opaque wide-green triplets. No endpoint codes; conversion
# to sRGB with per-channel clipping destroys every one of their differences.
WIDE = np.array([[12, 253, 14], [105, 253, 27], [25, 254, 56],
                 [71, 254, 44], [44, 251, 64], [71, 252, 21]], dtype=np.uint8)
D65 = np.array([.3127 / .329, 1., (1 - .3127 - .329) / .329])
D50 = np.array([.9642, 1., .8249])  # ICC PCS
BRADFORD = np.array([[.8951, .2664, -.1614], [-.7502, 1.7135, .0367], [.0389, -.0685, 1.0296]])
ADAPT = np.linalg.solve(BRADFORD, np.diag((BRADFORD @ D50) / (BRADFORD @ D65)) @ BRADFORD)
PRIMARIES = {
    "sRGB": ((.64, .33), (.30, .60), (.15, .06)),
    "Display P3": ((.68, .32), (.265, .69), (.15, .06)),
}
NAMES = ("A-sRGB.png", "B-P3-matched.png", "C-P3-same-codes.png")


def rgb_to_xyz(space):
    x, y = np.asarray(PRIMARIES[space]).T
    primary = np.vstack((x / y, np.ones(3), (1 - x - y) / y))
    return primary * np.linalg.solve(primary, D65)


def linear(rgb):
    v = rgb.astype(float) / 255
    return np.where(v <= .04045, v / 12.92, ((v + .055) / 1.055) ** 2.4)


def encode(light):
    x = np.clip(light, 0, 1)
    v = np.where(x <= .0031308, 12.92 * x, 1.055 * x ** (1 / 2.4) - .055)
    return np.rint(255 * v).astype(np.uint8)


def tiles():
    transform = np.linalg.solve(rgb_to_xyz("Display P3"), rgb_to_xyz("sRGB"))
    equal = encode(linear(CONTROL) @ transform.T)
    conventional = np.vstack((CONTROL, [[0, 255, 0]] * 6)).astype(np.uint8)
    return conventional, np.vstack((equal, WIDE)), conventional.copy()


def fixed(values):
    return b"".join(struct.pack(">i", round(v * 65536)) for v in np.ravel(values))


def multilingual(text):
    body = text.encode("utf-16be")
    return struct.pack(">4sIII4sII", b"mluc", 0, 1, 12, b"enUS", len(body), 28) + body


def rgb_profile(space):
    """Minimal matrix/TRC v4.4 display profile. PCS values are D50, not D65."""
    matrix = ADAPT @ rgb_to_xyz(space)
    xyz = b"XYZ " + bytes(4)
    curve = struct.pack(">4sIHH", b"para", 0, 3, 0) + fixed(
        (2.4, 1 / 1.055, .055 / 1.055, 1 / 12.92, .04045))
    tags = {b"desc": multilingual("Argentroom test · " + space),
            b"cprt": multilingual("Argentroom contributors, GPL-3.0-only"),
            b"wtpt": xyz + fixed(D50), b"chad": b"sf32" + bytes(4) + fixed(ADAPT)}
    for channel, column in zip((b"r", b"g", b"b"), matrix.T):
        tags[channel + b"XYZ"] = xyz + fixed(column)
        tags[channel + b"TRC"] = curve

    header = bytearray(128)
    struct.pack_into(">I4s4s4s6H4s", header, 8, 0x04400000, b"mntr", b"RGB ", b"XYZ ",
                     2026, 12, 16, 0, 0, 0, b"acsp")
    struct.pack_into(">I", header, 64, 1)  # relative colorimetric
    header[68:80] = fixed(D50)
    directory = bytearray(struct.pack(">I", len(tags)))
    data = bytearray()
    positions = {}
    for name, payload in tags.items():
        if payload not in positions:
            positions[payload] = 132 + 12 * len(tags) + len(data)
            data += payload + bytes(-len(payload) % 4)
        directory += struct.pack(">4sII", name, positions[payload], len(payload))
    struct.pack_into(">I", header, 0, len(header) + len(directory) + len(data))
    return bytes(header + directory + data)


def chunk(kind, content):
    return struct.pack(">I", len(content)) + kind + content + struct.pack(">I", zlib.crc32(kind + content))


def png(space, values, side):
    if not 8 <= side <= 640 or values.shape != (24, 3) or values.dtype != np.uint8:
        raise ValueError("Expected 24 opaque RGB samples and a tile edge in [8,640]")
    rows = [b"".join(rgb.tobytes() * side for rgb in line)
            for line in values.reshape(4, 6, 3)]
    pixels = b"".join((b"\x00" + row) * side for row in rows)
    return (b"\x89PNG\r\n\x1a\n" +
            chunk(b"IHDR", struct.pack(">IIBBBBB", side * 6, side * 4, 8, 2, 0, 0, 0)) +
            chunk(b"iCCP", b"Argentroom\0\0" + zlib.compress(rgb_profile(space), 9)) +
            chunk(b"IDAT", zlib.compress(pixels, 6)) + chunk(b"IEND", b""))


def verify(payload, space, values, side):
    """Read independently via Pillow + LittleCMS before writing fixtures."""
    from PIL import Image, ImageCms
    with Image.open(io.BytesIO(payload)) as image:
        if image.mode != "RGB" or image.size != (side * 6, side * 4):
            raise ValueError("Unexpected image shape")
        def centres(im):
            return np.asarray(im)[side // 2::side, side // 2::side, :3].reshape(-1, 3)
        if not np.array_equal(centres(image), values):
            raise ValueError("RGB samples did not survive PNG round-trip")
        profile = ImageCms.ImageCmsProfile(io.BytesIO(image.info["icc_profile"]))
        decoded = ImageCms.profileToProfile(image, profile, ImageCms.createProfile("sRGB"), renderingIntent=1)
        rendered = centres(decoded)
        to_srgb = np.linalg.solve(rgb_to_xyz("sRGB"), rgb_to_xyz(space))
        expected = encode(linear(values) @ to_srgb.T)
        peak = int(abs(rendered.astype(int) - expected.astype(int)).max())
        if peak > 1:
            raise ValueError(f"Independently decoded profile deviates by {peak} codes")
        return rendered


def build(dest, side):
    images = []
    for filename, space, values in zip(NAMES, ("sRGB", "Display P3", "Display P3"), tiles(), strict=True):
        payload = png(space, values, side)
        readback = verify(payload, space, values, side)
        images.append((filename, payload, readback))
    a, b, c = [row[2].astype(int) for row in images]
    peak = int(abs(a[:18] - b[:18]).max())
    if peak > 2 or int(abs(a[:18] - c[:18]).max()) < 10 or np.any(b[18:] != [0, 255, 0]):
        raise ValueError("Missing expected matched colours, primary differences or gamut collapse")
    manifest = dict(side=side, control_srgb_peak_codes=peak,
                    same_codes_peak=int(abs(a[:18] - c[:18]).max()),
                    sha256={name: hashlib.sha256(data).hexdigest() for name, data, _ in images})
    dest.mkdir(parents=True, exist_ok=False)
    for name, data, _ in images:
        (dest / name).write_bytes(data)
    (dest / "manifest.json").write_text(json.dumps(manifest, indent=2) + "\n")
    return manifest


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("new_directory", type=Path)
    cli.add_argument("--tile", type=int, default=256)
    opts = cli.parse_args()
    print(json.dumps(build(opts.new_directory, opts.tile), indent=2))
