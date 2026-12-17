#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Compare two trusted, already-compiled MaskRaster builds. No APK, photographs, SDK or network needed."""
import argparse
import hashlib
import json
import math
import os
from pathlib import Path
import re
from statistics import median
import subprocess
from tempfile import TemporaryDirectory


CASES = ("axis", "tilt", "gradient", "blend")
ORDER = ("before", "after", "after", "before")


def require(condition, message):
    if not condition:
        raise ValueError(message)


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def kernels(root):
    package = root / "com/argentroom/app/masks"
    return {name: digest(package / f"{name}.class")
            for name in ("Mask", "MaskComponent$Linear", "MaskComponent$Radial", "MaskRaster")}


def parse(stdout):
    rows = stdout.splitlines()
    require(len(rows) == len(CASES) * 3, "Wrong number of rows")
    results = {}
    for i, name in enumerate(CASES):
        case = results[name] = dict(cpu_ms=[], wall_ms=[])
        for j, line in enumerate(rows[3*i:3*i+3]):
            tag, seed, cpu, wall, sha = line.split()
            require(tag == name and re.fullmatch("[0-9a-f]{8}", seed), "Wrong shape or sample")
            require(case.setdefault("seed", seed) == seed, "Nonrepeatable samples")
            if j == 0:
                require(re.fullmatch("[0-9a-f]{64}", sha), "Missing alpha checksum")
                case["sha256"] = sha
                continue  # Never count the frame pass containing the digest.
            require(sha == "-", "Timed sample includes checksum work")
            for key, val in (("cpu_ms", float(cpu)), ("wall_ms", float(wall))):
                require(math.isfinite(val) and val > 0, "Invalid timing")
                case[key].append(val)
    return results


def compare(legs):
    require([p["tag"] for p in legs] == list(ORDER), "Expected ABBA")
    report = {}
    for shape in CASES:
        frames = [leg["data"][shape] for leg in legs]
        for key in ("sha256", "seed"):
            require(len({f[key] for f in frames}) == 1, f"{shape}: mismatched {key}")
        stats = report[shape] = {"sha256": frames[0]["sha256"]}
        for metric in ("cpu_ms", "wall_ms"):
            stats[metric] = {
                tag: median(x for leg in legs if leg["tag"] == tag for x in leg["data"][shape][metric])
                for tag in ("before", "after")
            }
    return report


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path, help="New JSON report; existing files are not overwritten")
    for flag in ("--before", "--after"):
        parser.add_argument(flag, type=Path, required=True, help="Classpath root containing com/argentroom")
    parser.add_argument("--stdlib", required=True, type=Path, help="Matching Kotlin stdlib JAR")
    args = parser.parse_args()
    require(not args.output.exists(), "Choose a new output path")
    roots = {k: getattr(args, k).resolve(strict=True) for k in ("before", "after")}
    sha = {k: kernels(root) for k, root in roots.items()}
    require(sha["before"] != sha["after"], "Both kernel class sets are identical")
    stdlib = args.stdlib.resolve(strict=True)
    probe = Path(__file__).with_name("MaskRowProbe.java")
    legs = []
    with TemporaryDirectory() as out:
        build_cp = os.pathsep.join(map(str, (roots["before"], stdlib)))
        subprocess.run(["javac", "-proc:none", "-J-Xmx240m", "-J-XX:ActiveProcessorCount=1",
                        "-cp", build_cp, "-d", out, str(probe)], check=True)
        for tag in ORDER:
            print("JVM mask row probe:", tag, flush=True)
            cp = os.pathsep.join(map(str, (roots[tag], out, stdlib)))
            cmd = ["java", "-Xms64m", "-Xmx256m", "-XX:ActiveProcessorCount=1",
                   "-XX:+UseSerialGC", "-cp", cp, "MaskRowProbe"]
            leg = subprocess.run(cmd, capture_output=True, text=True)
            require(leg.returncode == 0, f"Probe failed: {leg.stderr[-500:]}")
            require(kernels(roots[tag]) == sha[tag], "Classes changed during measurement")
            legs.append({"tag": tag, "data": parse(leg.stdout)})
    result = compare(legs)
    report = dict(classes=sha, stdlib=digest(stdlib), probe=digest(probe), width=5856, height=3909,
                  parts=legs, medians=result)
    with args.output.open("x", encoding="utf-8") as output:
        json.dump(report, output, indent=2, allow_nan=False)
        output.write("\n")
    for name, values in result.items():
        print(name, "thread CPU (ms):", values["cpu_ms"], "wall (ms):", values["wall_ms"])


if __name__ == "__main__":
    main()
