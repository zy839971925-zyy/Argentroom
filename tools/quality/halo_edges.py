#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Measure clipped-light profiles without treating a real scene edge as a halo.

The source is a neutral linear ProPhoto field. Each sample starts a new native
process. Only the outward half of the central row is recorded. Noise, scanner
glare and AE are off; the scan, paper, DIR and optional unsharp remain real.
Do not use this chart to infer that an emulsion is physically accurate.
"""
import argparse
import csv
from dataclasses import asdict, dataclass
import hashlib
import json
import os
from pathlib import Path
import subprocess
import tempfile

import numpy as np

import film_matrix as fm


@dataclass(frozen=True)
class Case:
    name: str
    width: int = 768
    level: float = 1.
    floor: float = .003
    radius: float = .04
    ramp: float = 0.
    centre: float = .32
    step: bool = False
    film: str = "cinestill_800t"
    route: str = "fast"
    ev: int = 4  # -1 switches off all halation, including scatter
    amount: int = 100  # 0 leaves the separate scatter control on
    boost: int = 1
    edr: int = 1
    sharpen: int = 1
    dir: int = 1
    direct: int = 0

    @property
    def shape(self):
        return self.width * 2 // 3, self.width

    @property
    def origin(self):
        h, w = self.shape
        return round(w * self.centre), h // 2, round(w * self.radius)


def cases(extended=False, large=False, sweep=False):
    for ev in (0, 1, 4):
        for sharp in (0, 1):
            yield Case(f"ev{ev}-usm{sharp}", ev=ev, sharpen=sharp)
    yield Case("off", ev=-1)
    yield Case("strength-zero", amount=0, ev=0)
    yield Case("strength-zero-4ev", amount=0, ev=4)
    yield Case("500t", film="kodak_vision3_500t")
    for route in ("exact", "preview"):
        for ev in (0, 4):
            yield Case(f"{route}-{ev}", route=route, ev=ev)
    for name, args in (
        ("soft", dict(ramp=.014)), ("black", dict(floor=0.)), ("point", dict(radius=0.)),
        ("step", dict(step=True)), ("grey", dict(floor=.18)), ("unclipped", dict(level=4.)),
        ("no-boost", dict(boost=0)), ("no-dir", dict(dir=0)), ("no-edr", dict(edr=0)),
    ):
        yield Case(name, **args)
    if extended:
        for ev in (0, 4):
            for pct in (1, 25, 200, 400):
                yield Case(f"amount{pct}-{ev}", ev=ev, amount=pct)
            for level in (.2, .48, .60, .78, .90, 1.1, 2.):
                yield Case(f"level{level}-{ev}", ev=ev, level=level)
            for x, r in ((.04, .02), (.04, .04), (.45, .008), (.74, .08)):
                yield Case(f"disc{x}-{r}-{ev}", ev=ev, centre=x, radius=r)
            for width in (384, 1536, 2304):
                for sharp in (0, 1):
                    yield Case(f"w{width}-{ev}-usm{sharp}", width=width, ev=ev, sharpen=sharp)
            for ramp in (.007, .035, .08):
                yield Case(f"ramp{ramp}-{ev}", ramp=ramp, ev=ev)
    if sweep:
        # Probe activation continuously enough to catch the notch migrating
        # from the first flat pixel to the second as strength rises. Keep
        # the clipped and headroom cases at different *fixed* lamp levels.
        for ev, level in ((0, 1.), (4, .2)):
            for pct in (5, 8, 10, 12, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 26, 28, 30, 34, 36):
                yield Case(f"weak{pct}-{ev}", ev=ev, level=level, amount=pct)
    if large:
        for width in (4096, 6144):
            for ev in (0, 4):
                yield Case(f"w{width}-{ev}", width=width, ev=ev)


def generate(file, case):
    """Stream strips to disk: a 6K chart doesn't need another in-memory frame."""
    h, w = case.shape
    x, y, r = case.origin
    dx = np.arange(w) - x
    digest = hashlib.sha256()
    for top in range(0, h, 64):
        dy = np.arange(top, min(top + 64, h)) - y
        distance = np.broadcast_to(dx, (len(dy), w)) if case.step else (
            np.sqrt(dy[:, None] ** 2 + dx ** 2) - r)
        fill = ((distance <= 0) if not case.ramp else
                np.clip(.5 - distance / (case.ramp * w), 0., 1.))
        value = case.floor + (case.level - case.floor) * fill
        block = np.repeat(value[:, :, None].astype(np.float32), 3, axis=2)
        file.write(block)
        digest.update(block)
    file.seek(0)
    return digest.hexdigest()


def execute(binary, case):
    h, w = case.shape
    x, y, r = case.origin
    edge = x + (0 if case.step else r)
    args = [w, h, case.film, "kodak_2383", case.route, case.ev, case.boost,
            case.edr, case.sharpen, case.dir, case.direct, case.amount]
    env = dict(os.environ, SPK_NUM_THREADS="2")
    with tempfile.TemporaryFile() as raw, tempfile.TemporaryFile() as frame:
        source = generate(raw, case)
        run = subprocess.run([binary, fm.ASSETS, *map(str, args)], stdin=raw,
                             stdout=frame, stderr=subprocess.PIPE, env=env)
        fm.require(run.returncode == 0, run.stderr.decode(errors="replace")[-512:])
        trace = json.loads(run.stderr.splitlines()[-1])
        fm.require(trace["native_outcome"] == "ok" and trace["status_code"] == 0, "Render failed")
        for key, value in trace.items():
            if key.startswith("gpu") and isinstance(value, dict):
                fm.require(not value.get("engaged") and not value.get("calls"), "Expected CPU probe")
        fm.require(frame.tell() == h*w*12, "Short frame")
        first, end = max(0, edge - 4), min(w, edge + w // 6 + 1)
        frame.seek((y*w + first)*12)
        row = np.fromfile(frame, np.float32, (end-first)*3).reshape(-1, 3).astype(float)
    # The first sample must be on flat ground, not the last bright ramp pixel.
    foot = max(1, int(np.ceil(case.ramp * w / 2)))
    return source, np.arange(first, end) - edge, row * 255., foot


def measure(offset, rgb, foot):
    field = rgb[offset >= foot]
    fm.require(len(field) >= 6 and np.isfinite(rgb).all(), "Bad profile")
    red = field[:, 0]
    excess = red - .5 * (field[:, 1] + field[:, 2])
    # An outward rise beside a falling source edge is a candidate undershoot,
    # not proof by itself: compare the same trial with USM off and at other EVs.
    return dict(r1=red[0], r2=red[1], r3=red[2],
                inner_rise=max(0., float(np.max(np.diff(red[:5])))),
                peak_excess=np.max(excess), outer_dR=np.max(np.abs(np.diff(red[1:]))),
                red_only_px=int(np.sum((red > 10) & (field[:, 1] < .5) & (field[:, 2] < .5))))


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("out", type=Path, help="Fresh directory")
    cli.add_argument("--probe", type=Path, help="Optional prebuilt halo_profile")
    cli.add_argument("--extended", action="store_true")
    cli.add_argument("--sweep", action="store_true", help="Additional low-strength transitions")
    cli.add_argument("--large", action="store_true", help="Additional 4K and 6K Fast tests")
    cli.add_argument("--select", nargs="+", help="Explicit case names within this suite")
    args = cli.parse_args()
    suite = list(cases(args.extended, args.large, args.sweep))
    if args.select:
        suite = [case for case in suite if case.name in args.select]
        fm.require(len(suite) == len(set(args.select)), "Unknown case")
    args.out.mkdir(parents=True, exist_ok=False)
    with tempfile.TemporaryDirectory() as work:
        binary = (args.probe.resolve(strict=True) if args.probe else
                  fm.compile_probe(Path(work), 1, True, "halo_profile"))
        identity = {"executable": hashlib.sha256(binary.read_bytes()).hexdigest(),
                    "tests": {case.name: asdict(case) for case in suite}}
        (args.out / "cases.json").write_text(json.dumps(identity, indent=2) + "\n")
        with (args.out / "summary.csv").open("w", newline="") as sf, \
                (args.out / "profiles.csv").open("w", newline="") as pf:
            writer, points = None, csv.writer(pf, lineterminator="\n")
            points.writerow(["name", "distance_px", "r", "g", "b"])
            for case in suite:
                digest, d, rgb, foot = execute(binary, case)
                result = dict(name=case.name, first_flat=foot,
                              **measure(d, rgb, foot), source_sha256=digest)
                if writer is None:
                    writer = csv.DictWriter(sf, fieldnames=list(result), lineterminator="\n")
                    writer.writeheader()
                writer.writerow(result)
                points.writerows((case.name, int(i), *v) for i, v in zip(d, rgb))
                sf.flush()
                pf.flush()
                print(case.name, "inner rise", round(result["inner_rise"], 3), flush=True)


if __name__ == "__main__":
    main()
