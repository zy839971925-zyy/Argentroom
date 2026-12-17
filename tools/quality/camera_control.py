#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Native camera/export controls. Generated chart only. Not an Android or optical test.

Run from the repository root. See docs/CAMERA_DRIVE.md. No network access or user photos.
The host JPEG codec is a controlled extra round trip, NOT Android's JPEG encoder.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path
import subprocess
import tempfile

import numpy as np

W, H = 512, 384
STOCKS = (
    ("kodak_portra_400", "kodak_supra_endura", "0"),
    ("cinestill_800t", "kodak_2383", "0"),
    ("fujifilm_provia_100f", "kodak_supra_endura", "1"),
)
ASSETS = Path("engine/spektra-core/src/main/assets/spektra")


def sha(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def run(args, data=b"") -> bytes:
    env = dict(os.environ, SPK_NUM_THREADS="1")
    return subprocess.run(args, check=True, input=data, stdout=subprocess.PIPE, env=env).stdout


def lab(encoded: np.ndarray) -> np.ndarray:
    """Embedded sRGB chart and encoded sRGB engine output, D65 Lab."""
    v = np.asarray(encoded, dtype=np.float64)
    linear = np.where(v > .04045, ((v + .055) / 1.055) ** 2.4, v / 12.92)
    xyz = linear @ np.array([[.4124564, .3575761, .1804375],
                             [.2126729, .7151522, .0721750],
                             [.0193339, .1191920, .9503041]]).T
    t = xyz / np.array([.95047, 1, 1.08883])
    f = np.where(t > (6 / 29) ** 3, np.cbrt(t), t / 3 * (29 / 6) ** 2 + 4 / 29)
    return np.column_stack((116 * f[:, 1] - 16, 500 * (f[:, 0] - f[:, 1]), 200 * (f[:, 1] - f[:, 2])))


def de00(a: np.ndarray, b: np.ndarray) -> np.ndarray:
    """CIEDE2000 with kL = kC = kH = 1 and degree angles; see optional 34-pair check."""
    l1, a1, b1 = a.T
    l2, a2, b2 = b.T
    cbar = (np.hypot(a1, b1) + np.hypot(a2, b2)) * .5
    adj = 1 + .5 * (1 - np.sqrt(cbar**7 / (cbar**7 + 25.**7)))
    a1, a2 = a1 * adj, a2 * adj
    c1, c2 = np.hypot(a1, b1), np.hypot(a2, b2)
    h1 = np.degrees(np.arctan2(b1, a1)) % 360
    h2 = np.degrees(np.arctan2(b2, a2)) % 360
    neutral = c1 * c2 == 0
    dh = h2 - h1
    # Round-off can turn the specified <=180 rule into a near-antipode discontinuity.
    near = np.abs(dh) <= 180. + 1.e-11
    delta = np.where(neutral, 0, np.where(near, dh, dh - 360 * np.sign(dh)))
    dl, dc, d_h = l2 - l1, c2 - c1, 2 * np.sqrt(c1 * c2) * np.sin(np.radians(delta / 2))
    ll, cc = (l1 + l2) * .5, (c1 + c2) * .5
    pair = h1 + h2
    hh = np.where(neutral, pair, np.where(near, pair / 2,
                                         np.where(pair < 360, (pair + 360) / 2, (pair - 360) / 2)))

    def cos(d):
        return np.cos(np.radians(d))

    t = 1 - .17 * cos(hh - 30) + .24 * cos(2 * hh) + .32 * cos(3 * hh + 6) - .20 * cos(4 * hh - 63)
    sl = 1 + .015 * (ll - 50)**2 / np.sqrt(20 + (ll - 50)**2)
    sc = 1 + .045 * cc
    sh = 1 + .015 * cc * t
    mix = -2 * np.sqrt(cc**7 / (cc**7 + 25.**7)) * np.sin(np.radians(60 * np.exp(-((hh - 275) / 25)**2)))
    u, v, w = dl / sl, dc / sc, d_h / sh
    return np.sqrt(u*u + v*v + w*w + mix*v*w)


def validate_reference(table: Path) -> float:
    rows = np.loadtxt(table)
    if rows.shape != (34, 7) or not np.isfinite(rows).all():
        raise ValueError("Expected the 34 x 7 CIEDE2000 supplementary table")
    error = np.abs(de00(rows[:, :3], rows[:, 3:6]) - rows[:, 6])
    if not np.isfinite(error).all() or np.max(error) >= .000051:
        raise ValueError("CIEDE2000 reference failed")
    return float(np.max(error))


def measure(image: np.ndarray) -> tuple[np.ndarray, dict]:
    """Crop away patch boundaries. Bar modulation uses a matching broad step, not an MTF."""
    if image.shape != (H, W, 3) or not np.isfinite(image).all() or image.min() < 0 or image.max() > 1:
        raise ValueError("Expected a bounded 512 x 384 encoded RGB frame")
    patches = image[:192].reshape(3, 64, 8, 64, 3)[:, 16:48, :, 16:48].mean(axis=(1, 3), dtype=np.float64)
    luma = image @ np.array([.2126, .7152, .0722], dtype="f")
    modulation, steps, overshoots = [], [], []
    for i in range(4):
        rows = luma[208:272, i * 128:(i + 1) * 128].mean(axis=0)
        if i % 2:
            rows = rows[::-1]
        low, high = rows[16:40].mean(), rows[88:112].mean()
        steps.append(float(high - low))
        overshoots.append(float(max(0, rows[48:80].max() - high, low - rows[48:80].min())))
        bars = luma[304:368, i*128 + 16:i*128 + 112].mean(axis=0)
        mask = (np.arange(96) // (8 >> i)) % 2 == 0
        modulation.append(float(abs(bars[mask].mean() - bars[~mask].mean())))
    step = float(np.mean(steps))
    if step <= 1e-5:
        raise ValueError("Flat or inverted edge, bar modulation is undefined")
    return lab(patches.reshape(24, 3)), {
        "flat_step": step, "overshoot_pct": 100 * float(np.mean(overshoots)) / step,
        "stripe_ctf": [m / step for m in modulation],
    }


def score(a: np.ndarray, b: np.ndarray) -> dict:
    x, _ = measure(a)
    y, detail = measure(b)
    d = de00(x, y)
    return dict(patch_median=float(np.median(d)), max_patch=float(d.max()),
                green_yellow_median=float(np.median(d[8:14])),
                green_yellow_signed_bstar=float(np.median((y - x)[8:14, 2])),
                median_neutral=float(np.median(d[:8])), median_skinlike=float(np.median(d[16:20])),
                peak_abs=float(np.max(np.abs(a - b))), detail=detail)


def rgba(data: bytes) -> np.ndarray:
    return np.frombuffer(data, dtype=np.uint8).reshape(H, W, 4)[:, :, :3].astype("f") / 255.


def codec(data: bytes) -> tuple[bytes, str]:
    common = ["ffmpeg", "-nostdin", "-loglevel", "error", "-filter_threads", "1", "-threads", "1"]
    jpeg = run([*common, "-f", "rawvideo", "-pix_fmt", "rgba", "-s", "512x384", "-framerate", "1",
                "-i", "pipe:0", "-frames:v", "1", "-threads", "1", "-c:v", "mjpeg", "-q:v", "2",
                "-pix_fmt", "yuvj420p", "-f", "image2pipe", "-"], data)
    decoded = run([*common, "-f", "mjpeg", "-i", "pipe:0", "-frames:v", "1", "-threads", "1",
                   "-pix_fmt", "rgba", "-f", "rawvideo", "-"], jpeg)
    if len(decoded) != W*H*4 or not jpeg.startswith(b"\xff\xd8"):
        raise ValueError("Codec did not return a complete JPEG and decoded frame")
    return decoded, sha(jpeg)


def evaluate(options, directory: Path) -> dict:
    chart = run([options.fixture, "chart"])
    original, input_id = codec(chart)
    report = dict(
        source_jpeg=input_id, source_rgba=sha(original), source_detail=measure(rgba(original))[1],
        native_probe=sha(options.probe.read_bytes()), fixture=sha(options.fixture.read_bytes()),
        codec=run(["ffmpeg", "-version"]).splitlines()[0].decode(), numpy=np.__version__,
        de_maxerror=validate_reference(options.reference) if options.reference else None,
        route=options.route, dimensions=[W, H], rows=[],
    )
    output = directory / "one.f32"

    for stock in STOCKS:
        for texture in ("clean", "grain"):
            def render(data, ev=0, usm=70):
                output.unlink(missing_ok=True)
                stats = json.loads(run([
                    options.probe, ASSETS, str(W), str(H), "1", *stock, "classic", options.route,
                    texture, "1", "1", output, "camera-chart", str(ev), str(usm),
                ], data))
                raw = output.read_bytes()
                image = np.frombuffer(raw, dtype="f").reshape(H, W, 3)
                return image, sha(raw), stats

            base, first, stats = render(original)
            encoded = run([options.fixture, "encode"], base.tobytes())
            baked, print_id = codec(encoded)
            changed, adjusted, _ = render(original, ev=50)
            same, replay, _ = render(original)
            second, duplicated, _ = render(baked)
            unsharp_off, off, _ = render(original, usm=0)
            doubled, quantized, _ = render(encoded)
            if first != replay or first in (adjusted, duplicated, quantized) or sha(original) != report["source_rgba"]:
                raise ValueError(f"{stock[0]} {texture}: control or replay identity failed")
            row = dict(
                stock=stock, texture=texture, primary=first, primary_jpeg=print_id, edited=adjusted,
                replay=replay, twice=duplicated, unsharp_off=off, twice_quantized_sha256=quantized,
                primary_detail=measure(base)[1], codec_only=score(base, rgba(baked)), replay_error=score(base, same),
                twice_jpeg=score(base, second), twice_quantized=score(base, doubled),
                delta_half_ev=score(base, changed), drop_usm=score(base, unsharp_off), rss_mib=stats["rss_mib"],
            )
            report["rows"].append(row)
            print(stock[0], texture, "repeat: identical; median patch ΔE00",
                  "codec", round(row["codec_only"]["patch_median"], 3),
                  "second pass", round(row["twice_jpeg"]["patch_median"], 3), flush=True)
    return report


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--probe", type=Path, required=True, help="photo_pair built from this revision")
    cli.add_argument("--fixture", type=Path, required=True, help="camera_fixture")
    cli.add_argument("--output", type=Path, required=True, help="new JSON file")
    cli.add_argument("--route", choices=("fast", "exact"), default="fast")
    cli.add_argument("--reference", type=Path, help="optional local 34-pair CIEDE2000 validation table")
    options = cli.parse_args()
    options.probe = options.probe.resolve(strict=True)
    options.fixture = options.fixture.resolve(strict=True)
    if options.output.exists():
        cli.error("Refusing to overwrite a previous report")
    with tempfile.TemporaryDirectory(prefix="camera-chart-") as tmp:
        report = evaluate(options, Path(tmp))
    with options.output.open("x") as f:
        json.dump(report, f, indent=2, allow_nan=False)
        f.write("\n")


if __name__ == "__main__":
    main()
