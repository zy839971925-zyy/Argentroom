#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Interleaved CPU-only *between versions* check, not Fast vs Exact.

Compile the same unmodified Classic branch against two isolated trees.
Only the probe's references to newer optional colour-intent enum names are
removed. Reads the published CC0 Oia image; never phones home. See
docs/FILM_LAB_VALIDATION.md for revisions, units and limitations.
"""
import argparse
import csv
import hashlib
import json
import os
from pathlib import Path
from statistics import median
import subprocess
import tempfile

import numpy as np

import film_matrix as fm
import photo_pair as pp

CPP = fm.CPP.relative_to(fm.ROOT)
ASSETS = fm.ASSETS.relative_to(fm.ROOT)
ORDER = ("before", "after", "after", "before")
SIZES = {"uhd": (3840, 2160), "full": (5856, 3909), "smoke": (384, 256)}
FLAGS = ("-std=c++17", "-O3", "-ffast-math", "-fno-finite-math-only", "-pthread")


def common_source():
    body = Path(pp.__file__).with_suffix(".cpp").read_text()
    start = body.index("    using In = spk::InputGamutCompress;")
    stop = body.index("    for (int pass =", start)
    check = '    if (intent != "classic") throw std::runtime_error("Classic required");\n'
    return body[:start] + check + body[stop:]


def build(root, work):
    """Serial builds by design: this operation is not being timed."""
    cpp = root / CPP
    probe = work / "photo_classic.cpp"
    probe.write_text(common_source())
    compiler = os.environ.get("CXX", "c++")
    units = [cpp / "spektra.cpp", probe]
    for folder in ("gpu", "kernels", "io", "model", "profiles", "runtime", "runtime/stages"):
        units.extend(sorted((cpp / folder).glob("*.cpp")))
    objects = []
    for i, source in enumerate(units):
        obj = work / f"{i}.o"
        subprocess.run([compiler, *FLAGS, "-I", cpp, "-I", root / "tools/parity",
                        "-I", Path(pp.__file__).parent, "-c", source, "-o", obj], check=True)
        objects.append(obj)
    binary = work / "classic"
    subprocess.run([compiler, "-pthread", *objects, "-o", binary], check=True)
    return binary


def fingerprint(root):
    """Binaries are also identified separately. Do not hash absolute paths."""
    sha = hashlib.sha256()
    for folder in [CPP, ASSETS]:
        for name in sorted((root / folder).rglob("*")):
            relative = name.relative_to(root)
            if not name.is_file() or "tests" in relative.parts:
                continue
            sha.update(relative.as_posix().encode() + b"\x00" + bytes.fromhex(pp.digest(name)))
    return sha.hexdigest()


def validate(rows):
    fm.require([x["pass"] for x in rows] == [0, 1], "Incomplete cold/warm pair")
    for row in rows:
        trace = row["trace"]
        fm.require(trace["native_outcome"] == "ok" and trace["schema"] == "spk.stage_timings.v1"
                   and row["polls"] > 0 and row["cpu_s"] > 0 and row["wall_s"] > 0,
                   "Unsuccessful render or missing process clock")
        for k, v in trace.items():
            if k.startswith("gpu") and isinstance(v, dict):
                fm.require(not v.get("engaged"), "GPU activity in CPU-only check")
    fm.require(rows[0]["hash"] == rows[1]["hash"], "Unstable seeded cold/warm pair")


def run(args):
    name, identity, raw = pp.decode(args.photo, SIZES[args.size] if args.size != "full" else None)
    shape = identity["height"], identity["width"], 3
    fm.require(name.startswith("oia") and shape[:2][::-1] == SIZES[args.size], "Use the Oia reference")
    identity["box"] = 1
    roots = {"before": args.before.resolve(), "after": fm.ROOT}
    probes = {"before": args.before_probe, "after": args.after_probe}
    out = args.output
    out.mkdir(parents=True, exist_ok=True)
    for tag, base in roots.items():
        fm.require((base / CPP / "spektra.cpp").is_file() and (base / ASSETS).is_dir(), "Missing engine")
        if probes[tag] is None:
            # Isolate the old headers, objects, profile data and lookup tables.
            build_dir = Path(tempfile.mkdtemp(prefix=tag+"-", dir=out))
            probes[tag] = build(base, build_dir)
    meta = dict(photo=identity, texture=args.texture, fast=True, edr=True, boost_ev=.6,
                headroom_ev=4, protect_ev=3.5, boost_range=.35, worker_limit=args.threads,
                film="cinestill_800t", paper="kodak_2383", intent="classic",
                schema=1, order=ORDER, engine={tag: fingerprint(base) for tag, base in roots.items()},
                executable={tag: pp.digest(binary) for tag, binary in probes.items()},
                script=pp.digest(Path(__file__)), header=pp.digest(Path(pp.__file__).with_name("reference_input.h")),
                harness=hashlib.sha256(common_source().encode()).hexdigest())
    # JSON arrays, not tuples, for an exact comparison to a resumed manifest.
    meta = json.loads(json.dumps(meta))
    info = out / "inputs.json"
    if info.exists():
        fm.require(json.loads(info.read_text()) == meta, "Input/build changed; use a fresh output directory")
    else:
        fm.require(not any(out.glob("*.json")), "Unbound checkpoint")
        info.write_text(json.dumps(meta, indent=2) + "\n")
    traces, pixels, digests = [], {}, {}
    for i, tag in enumerate(ORDER):
        frame = out / f"{i}-{tag}.f32"
        marker = frame.with_suffix(".json")
        if marker.exists():
            saved = json.loads(marker.read_text())
            fm.require(saved["index"] == i and saved["tag"] == tag and saved["inputs"] == pp.digest(info)
                       and pp.digest(frame) == saved["sha256"], "Mismatched output checkpoint")
            rows = saved["traces"]
        else:
            cmd = [probes[tag].resolve(), roots[tag] / ASSETS, shape[1], shape[0], 1,
                   meta["film"], meta["paper"], 0, meta["intent"], "fast", args.texture, 2, 2, frame]
            proc = subprocess.run(list(map(str, cmd)), input=raw, stdout=subprocess.PIPE, check=True,
                                  env={**os.environ, "SPK_NUM_THREADS": str(args.threads)})
            rows = [json.loads(row) for row in proc.stdout.splitlines()]
        validate(rows)
        fm.require(frame.stat().st_size == int(np.prod(shape))*4, "Incomplete encoded float frame")
        digest = pp.digest(frame)
        fm.require(digests.setdefault(tag, digest) == digest, "Different pixels after fresh process start")
        if not marker.exists():
            temp = marker.with_suffix(".pending")
            temp.write_text(json.dumps(dict(index=i, tag=tag, inputs=pp.digest(info), traces=rows,
                                            sha256=digest), allow_nan=False) + "\n")
            temp.replace(marker)
        print(i, tag, "cpu_s", *(r["cpu_s"] for r in rows), "peak MiB", rows[-1]["rss_mib"], flush=True)
        traces.append(rows)
        pixels[tag] = frame
        if args.pause_after == i + 1 and i + 1 < len(ORDER):
            return
    del raw

    def mapped(tag):
        return np.memmap(pixels[tag], mode="r", dtype=np.float32, shape=shape)

    quality = pp.measure(mapped("before"), mapped("after"))
    (out / "quality.json").write_text(json.dumps(quality, indent=2, allow_nan=False) + "\n")
    summary = []
    for i, tag in enumerate(ORDER):
        for n, row in enumerate(traces[i]):
            summary.append(dict(width=shape[1], height=shape[0], texture=args.texture,
                                order=i+1, version=tag, state=("cold", "warm")[n],
                                cpu_s=row["cpu_s"], wall_s=row["wall_s"], rss_mib=row["rss_mib"],
                                bands=row["bands"], output=digests[tag]))
    with (out / "runs.csv").open("w", newline="") as f:
        writer = csv.DictWriter(f, fieldnames=list(summary[0]), lineterminator="\n")
        writer.writeheader()
        writer.writerows(summary)
    for state in ("cold", "warm"):
        for metric in ("cpu_s", "wall_s", "rss_mib"):
            values = [median(r[metric] for r in summary if r["state"] == state and r["version"] == tag)
                      for tag in ("before", "after")]
            print(state, metric, *values)
    print("output identical", len(set(digests.values())) == 1, "sample p95 ΔE00", quality["sample_p95_de00"])


if __name__ == "__main__":
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("output", type=Path, help="Fresh directory for this size/texture, including CC0 pixels")
    ap.add_argument("--before", type=Path, required=True, help="Isolated checkout of earlier engine")
    ap.add_argument("--photo", type=Path, required=True)
    ap.add_argument("--threads", type=int, choices=range(1, 17), default=2)
    ap.add_argument("--size", choices=SIZES, default="uhd")
    ap.add_argument("--texture", choices=["clean", "grain"], default="grain")
    ap.add_argument("--before-probe", type=Path, help="Reuse the already compiled old Classic probe")
    ap.add_argument("--after-probe", type=Path, help="Reuse the already compiled new Classic probe")
    ap.add_argument("--pause-after", type=int, choices=(1, 2, 3), help="Checkpoint at this many complete legs")
    run(ap.parse_args())
