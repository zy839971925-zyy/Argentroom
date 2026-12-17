#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Trace actual Vulkan dispatch on 800T; do not treat silent CPU fallback as a GPU check."""

import argparse
from dataclasses import asdict
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile

import numpy as np

from halo_edges import Case, fm, generate


def backend(log):
    fm.require(not re.search(r"Validation Error|VUID-|SYNC-HAZARD-|\[FAIL\]|Synchronization Error", log),
               "Vulkan validation reported an error")
    fm.require(re.search(r"Insert(?:ed)? (?:instance|device) layer .*VK_LAYER_KHRONOS_validation", log),
               "Khronos validation layer did not load")
    records = [line for line in log.splitlines() if line.startswith('{"schema"')]
    fm.require(len(records) == 1, "Expected one engine trace per invocation")
    trace = json.loads(records[0])
    fm.require(trace["native_outcome"] == "ok" and trace["status_code"] == 0, "Render failed")
    active = [k for k, v in trace.items() if k.startswith("gpu_") and isinstance(v, dict)
              and (v.get("engaged") or v.get("calls"))]
    fm.require(trace["gpu_submissions"] > 0 and {"gpu_halation", "gpu_dir_diffusion"} <= set(active),
               "Halation or DIR did not engage Vulkan")
    return active, trace["gpu_submissions"]


def profile(case, binary, source, folder, label):
    h, w = case.shape
    x, y, radius = case.origin
    args = [binary, fm.ASSETS, w, h, case.film, "kodak_2383", case.route, case.ev, case.boost,
            case.edr, case.sharpen, case.dir, case.direct, case.amount]
    source.seek(0)
    run = subprocess.run(list(map(str, args)), stdin=source, capture_output=True, env=dict(
        os.environ, VK_INSTANCE_LAYERS="VK_LAYER_KHRONOS_validation",
        VK_VALIDATION_VALIDATE_SYNC="1", VK_LOADER_DEBUG="error,warn,layer",
        VK_LAYER_ENABLES="VK_VALIDATION_FEATURE_ENABLE_SYNCHRONIZATION_VALIDATION_EXT",
    ))
    logfile = folder / f"{case.name}-{label}.log"
    logfile.write_bytes(run.stderr)
    fm.require(run.returncode == 0 and len(run.stdout) == w * h * 12, f"See {logfile}")
    active, submissions = backend(run.stderr.decode(errors="replace"))
    rgb = np.frombuffer(run.stdout, np.float32).reshape(h, w, 3)
    fm.require(np.isfinite(rgb).all(), "Non-finite sRGB output")
    taps = rgb[y, x + radius + 1:x + radius + 4] * 255.
    print(case.name, label, "R", taps[:, 0].round(3).tolist(), active, submissions)
    return dict(output=hashlib.sha256(run.stdout).hexdigest(), taps=taps.tolist(),
                stages=active, submissions=submissions)


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("out", type=Path)
    for flag in ("--before", "--after"):
        cli.add_argument(flag, required=True, type=Path, help="Vulkan-enabled halo_profile executable")
    args = cli.parse_args()
    probes = {"before": args.before.resolve(strict=True), "after": args.after.resolve(strict=True)}
    fingerprints = {key: hashlib.sha256(p.read_bytes()).hexdigest() for key, p in probes.items()}
    fm.require(fingerprints["before"] != fingerprints["after"], "Expected two distinct binaries")
    args.out.mkdir(parents=True)
    report = []
    for case in [Case("bright", ev=0), Case("low", level=.2), Case("high")]:
        with tempfile.TemporaryFile() as source:
            row = dict(case=asdict(case), input=generate(source, case))
            for label, binary in probes.items():
                row[label] = profile(case, binary, source, args.out, label)
            report.append(row)
    (args.out / "report.json").write_text(json.dumps(dict(binaries=fingerprints, cases=report),
                                                     indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
