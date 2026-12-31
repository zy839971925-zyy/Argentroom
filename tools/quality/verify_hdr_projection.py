#!/usr/bin/env python3
"""Check the low-resolution *luminance* proxy, not a new film PSF. GPL-3.0-only.

Read the actual signed native mixture and compute the constrained least-squares
energy split between two non-negative kernels of radii 2d and 5d. No downloaded
data or third-party Python needed. This checks a continuous optical target;
Android's discrete box passes have a separate impulse test.
"""
import argparse
import math
from pathlib import Path
import re


def read_header(root):
    text = (root / 'engine/spektra-core/src/main/cpp/model/halation_psf.h').read_text()

    def table(name, count):
        body = text.split(' kBackReflection' + name, 1)[1].split('=', 1)[1].split(';', 1)[0]
        values = [float(v) for v in re.findall(r'[+-]?[0-9]+\.[0-9]+', body)]
        if len(values) != count:
            raise ValueError(f'{name}: expected {count} constants, found {len(values)}')
        return values

    sigmas = table('SigmaOverBase', 12)
    weights = table('Weight', 12)
    if any(abs(sum(weights[c::3]) - 1.) > 1.e-6 for c in range(3)):
        raise ValueError('Reflection energy is not normalized per channel')
    return sigmas, weights, table('Strength', 3), table('BaseThicknessUm', 1)[0]


def enclosed(radius, sigma):
    """Encircled energy in a unit-mass isotropic Gaussian."""
    return -math.expm1(-.5 * (radius / sigma) ** 2)


def project(root):
    sigmas, weights, strength, depth = read_header(root)
    if depth != 120. or strength != [.30, .03, .003]:
        raise ValueError('Review native strength or depth before updating the proxy')
    # Log spacing gives the shoulder and near-axis response comparable votes.
    radii = [.02 * (32. / .02) ** (i / 255.) for i in range(256)]
    y = (.2880402, .7118741, .0000857)  # SceneHighlightTap: ProPhoto, D50
    layers = [[sum(weights[i] * enclosed(r, sigmas[i]) for i in range(c, 12, 3))
               for c in range(3)] for r in radii]

    def target(renorm):
        # renorm = amount for the normalized case, zero for additive.
        e = [k * a / (1. + a * renorm) for k, a in zip(y, strength)]
        return [sum(k * u for k, u in zip(e, t)) / sum(e) for t in layers]

    outer = [enclosed(r, 5.) for r in radii]
    delta = [enclosed(r, 2.) - b for r, b in zip(radii, outer)]
    split = sum(g * (t - b) for g, t, b in zip(delta, target(1.), outer)) / sum(g*g for g in delta)
    print(f'computed near/far: {split:.8f} / {1.-split:.8f}')
    impl = (root / 'app/src/main/java/com/argentroom/app/render/preview/SceneHighlightTap.kt').read_text()
    actual = float(re.search(r'BACKING_NEAR_WEIGHT\s*=\s*(\d+\.\d+)f', impl).group(1))
    if abs(split - actual) > 1.e-5 or not 0. < actual < 1.:
        raise ValueError('Refit the gain-map projection; do not modify the native PSF')
    proxy = [b + actual * g for b, g in zip(outer, delta)]
    print('amount normalized old_peak new_peak')
    peak = 0.
    for i in range(1, 81):
        amount = i / 20.
        # The old still/no tap used three Gaussian bounces at 65um, independent of amount.
        old = [sum(w * enclosed(r, 65. / depth * math.sqrt(k / amount))
                   for k, w in ((1, 4.), (2, 2.), (3, 1.))) / 7. for r in radii]
        for normalized in (False, True):
            ref = target(amount if normalized else 0.)
            diff = max(abs(v - f) for v, f in zip(proxy, ref))
            peak = max(peak, diff)
            if i in (2, 10, 20, 40, 80):
                prev = max(abs(v - f) for v, f in zip(old, ref))
                print(f'{amount:.2f} {int(normalized)} {prev:.5f} {diff:.5f}')
    if peak > .05:
        raise ValueError(f'Peak absolute encircled-energy error: {peak}')


if __name__ == '__main__':
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument('--root', type=Path, default=Path(__file__).resolve().parents[2])
    project(cli.parse_args().root)
