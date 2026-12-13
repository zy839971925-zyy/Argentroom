#!/usr/bin/env python3
"""Linux host edge_host.cpp replay; NumPy needed only for image comparisons."""
from pathlib import Path
import argparse
import json
import os
import re
import subprocess

import numpy as np


def lab(rgb):
    x = np.asarray(rgb, dtype=np.float64)
    linear = np.where(x <= .04045, x / 12.92, np.maximum((x + .055) / 1.055, 0) ** 2.4)
    xyz = linear @ np.array([[.4124564, .2126729, .0193339],
                             [.3575761, .7151522, .1191920],
                             [.1804375, .0721750, .9503041]]) / [.95047, 1., 1.08883]
    x, y, z = np.where(xyz > 216 / 24389, np.cbrt(xyz), (24389 / 27 * xyz + 16) / 116).T
    return 116 * y - 16, 500 * (x - y), 200 * (y - z)


def de00(one, two):
    # Same D65 sRGB + CIEDE2000 convention as tests/test_fast_route.cpp.
    l1, a1, b1 = one
    l2, a2, b2 = two
    ratio = lambda c: np.sqrt(c**7 / (c**7 + 25.**7))
    g = .5 * (1 - ratio(.5 * (np.hypot(a1, b1) + np.hypot(a2, b2))))
    a1, a2 = a1 * (1 + g), a2 * (1 + g)
    c1, c2 = np.hypot(a1, b1), np.hypot(a2, b2)
    h1 = np.degrees(np.arctan2(b1, a1)) % 360
    h2 = np.degrees(np.arctan2(b2, a2)) % 360
    both = c1 * c2 > 0
    dh = np.where(both, h2 - h1, 0)
    dh = np.where(np.abs(dh) <= 180, dh, dh - 360 * np.sign(dh))
    total = h1 + h2
    h = np.where(np.abs(h2 - h1) <= 180, total / 2, total / 2 + np.where(total < 360, 180, -180))
    h = np.where(both, h, total)
    c = .5 * (c1 + c2)
    k = (.5 * (l1 + l2) - 50)**2
    cos = lambda deg: np.cos(np.radians(deg))
    t = 1 - .17 * cos(h - 30) + .24 * cos(2*h) + .32 * cos(3*h + 6) - .2 * cos(4*h - 63)
    rt = -2 * ratio(c) * np.sin(np.radians(60 * np.exp(-((h - 275) / 25)**2)))
    dl = (l2 - l1) / (1 + .015 * k / np.sqrt(20 + k))
    dc = (c2 - c1) / (1 + .045 * c)
    dH = 2 * np.sqrt(c1 * c2) * np.sin(np.radians(.5*dh)) / (1 + .015 * c * t)
    return np.sqrt(dl**2 + dc**2 + dH**2 + rt * dc * dH)


def emit(name, **data):
    print(json.dumps(dict(case=name, **data), allow_nan=False), flush=True)


def render(exe, assets, width, scene, mode, grain=0, fast=1, headroom=4):
    cmd = [str(exe), str(assets), str(width), '1', scene, mode,
           str(grain), str(fast), str(headroom), 'stdout']
    p = subprocess.run(cmd, check=True, capture_output=True)
    log = p.stderr.decode()
    w, h = map(int, re.search(r'out=(\d+)x(\d+)', log).groups())
    a = np.frombuffer(p.stdout, dtype=np.float32).reshape(h, w, 3)
    if not np.isfinite(a).all():
        raise ValueError('nonfinite pixels')
    return a


def compare(name, a, b, period=None, stride=1, max_de=None):
    if a.shape != b.shape:
        raise ValueError('geometry mismatch')
    h, w, _ = a.shape
    peak, over, rms, seam = 0., 0, 0., 0.
    for start in range(0, h, 64):
        ad = np.abs(a[start:start+64].astype(np.float64) - b[start:start+64])
        peak = max(peak, float(ad.max()))
        over += int(np.count_nonzero(ad > 1e-4))
        rms += float(np.sum(ad * ad))
    if period:
        for y in range(period, h, period):
            seam = max(seam, float(np.abs(a[y-2:y+3] - b[y-2:y+3]).max()))
    aa, bb = a[::stride, ::stride].reshape(-1, 3), b[::stride, ::stride].reshape(-1, 3)
    de = np.zeros(len(aa))
    for first in range(0, len(de), 65536):
        end = first + 65536
        de[first:end] = de00(lab(aa[first:end]), lab(bb[first:end]))
    emit(name, out=[w, h], rgb_peak=peak, rgb_rms=(rms / a.size)**.5,
         samples_above_1e_minus4=over, seam_peak=seam if period else None,
         de_stride=stride, de_samples=len(de), de_mean=float(de.mean()),
         de_p99=float(np.percentile(de, 99)), de_max=float(de.max()))
    if max_de is not None and de.max() > max_de:
        raise RuntimeError(f'{name}: max ΔE00 exceeds {max_de}')
    return peak


def grain_std(a):
    h, w, _ = a.shape
    # The centre contains no borders, lettering or leaks.
    x0, y0 = w // 2 - 128, h // 2 - 128
    tile = a[y0:y0+256, x0:x0+256].astype(np.float64).reshape(32, 8, 32, 8, 3)
    return np.std(tile - tile.mean(axis=(1, 3), keepdims=True), axis=(0, 1, 2, 3))


def suite(before, after, assets):
    for scene, period in [('strip', 91), ('portrait', 129)]:
        for ev in [4, 0]:
            def pair(exe):
                return [render(exe, assets, 768, scene, mode, headroom=ev)
                        for mode in ('whole', 'forced')]
            ref, old = pair(before)
            target, new = pair(after)
            tag = f'{scene}/{ev}EV/'
            compare(tag + 'before_band-vs-whole', old, ref, period)
            if compare(tag + 'after_band-vs-whole', new, target, period) > 1e-4:
                raise RuntimeError('deterministic band regression')
            compare(tag + 'band_change', new, old, period)
            compare(tag + 'whole_change', target, ref, max_de=.1)
            compare(tag + 'after_band-vs-before_whole', new, ref, period, max_de=.1)
        for mode in ['whole', 'forced']:
            a = render(before, assets, 768, scene, mode, fast=0)
            b = render(after, assets, 768, scene, mode, fast=0)
            # Testing just optimised-vs-full SDF in one binary misses changes
            # to fast-math association shared by *both* sides of that test.
            compare(f'{scene}/Exact/{mode}', a, b)
            if not np.array_equal(a.view(np.uint32), b.view(np.uint32)):
                raise RuntimeError(f'{scene}/Exact/{mode}: Exact bits changed')
    for scene in ['lamp', 'sky', 'gradient']:
        n = int(scene == 'sky')
        frame = lambda exe, mode, fast=1: render(exe, assets, 1024, scene, mode, n, fast)
        ref = frame(before, 'whole')
        old = frame(before, 'forced')
        target = frame(after, 'whole')
        new = frame(after, 'forced')
        exact = frame(after, 'whole', 0)
        if not n:
            compare(scene + '/before_band-vs-whole', old, ref, 112)
            if compare(scene + '/after_band-vs-whole', new, target, 112) > 1e-4:
                raise RuntimeError(f'{scene}: deterministic band regression')
            compare(scene + '/before_band-vs-exact_whole', old, exact, 112)
            compare(scene + '/before_whole-vs-exact_whole', ref, exact)
            compare(scene + '/after_band-vs-exact_whole', new, exact, 112)
            compare(scene + '/after_band-vs-before_whole', new, ref, 112, max_de=.1)
        compare(scene + '/band_change', new, old, 112)
        compare(scene + '/whole_change', target, ref, max_de=.1)
        if scene == 'sky':
            if not np.allclose(grain_std(new), grain_std(old), rtol=.01, atol=0):
                raise RuntimeError('flat-sky grain standard deviation moved by >1%')
            emit('sky/8x8_residual_std', before=grain_std(old).tolist(),
                 after=grain_std(new).tolist(), exact=grain_std(exact).tolist(),
                 ratio=(grain_std(new) / grain_std(old)).tolist())
        if scene == 'lamp':
            h, w, _ = new.shape
            yy, xx = np.ogrid[:h, :w]
            radius = np.hypot(xx - w/2, yy - h/2)
            ring = (radius > 55) & (radius < 105)
            def red(a):
                r, g, b = a[ring].astype(np.float64).T
                return float(np.mean(r - .5 * (g + b)))
            if abs(red(new) - red(old)) > 1e-4:
                raise RuntimeError('lamp ring red changed')
            emit('lamp/ring55-105px_red', pixels=int(ring.sum()), before=red(old), after=red(new),
                 whole=red(target), exact=red(exact))


if __name__ == '__main__':
    if not np.isclose(de00((50., 2.6772, -79.7751), (50., 0., -82.7485)), 2.0425, atol=.00005):
        raise RuntimeError('CIEDE2000 self-check')
    parser = argparse.ArgumentParser()
    parser.add_argument('before', type=Path)
    parser.add_argument('after', type=Path)
    parser.add_argument('assets', type=Path)
    parser.add_argument('--large', type=int, nargs='+', help='additional gradient sizes (real RSS required)')
    args = parser.parse_args()
    os.environ.setdefault('SPK_NUM_THREADS', '4')
    if args.large:
        for width in args.large:
            a = render(args.before, args.assets, width, 'gradient', 'auto', 1)
            b = render(args.after, args.assets, width, 'gradient', 'auto', 1)
            compare(f'gradient/{width}/noise/band_change', a, b,
                    {6000: 617, 8192: 840}.get(width), stride=16)
            del a, b
    else:
        suite(args.before, args.after, args.assets)
