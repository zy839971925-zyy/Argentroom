#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Check and summarize completed history_pair.py runs. Never compare a GPU leg to a CPU leg."""
import argparse
import csv
import hashlib
import json
import math
import statistics
from pathlib import Path


def require(ok, message):
    if not ok:
        raise ValueError(message)


def read(path):
    return json.loads(path.read_bytes())


def digest(path):
    sha = hashlib.sha256()
    with path.open("rb") as f:
        for buf in iter(lambda: f.read(1 << 20), b""):
            sha.update(buf)
    return sha.hexdigest()


def checked(run, pixels):
    data = read(run / "inputs.json")
    identity = digest(run / "inputs.json")
    photo = data["photo"]
    w, h = int(photo["width"]), int(photo["height"])
    require(data["schema"] == 1 and data["fast"] and data["intent"] == "classic", "Need Fast Classic")
    require(data["order"] == ["before", "after", "after", "before"], "Need fresh processes A-B-B-A")
    require(photo["box"] == 1, "Not an unscaled crop")
    require(data["texture"] in ("clean", "grain"), "Unknown texture")
    require(data["worker_limit"] > 0, "Worker count missing")
    outputs, traces, stages = {}, [], []
    for i, tag in enumerate(data["order"]):
        saved = read(run / f"{i}-{tag}.json")
        require((saved["inputs"], saved["index"], saved["tag"]) == (identity, i, tag),
                "Trace from another run")
        require(outputs.setdefault(tag, saved["sha256"]) == saved["sha256"],
                "Unstable output across processes")
        if pixels:
            raw = run / f"{i}-{tag}.f32"
            require(raw.stat().st_size == 12*w*h and digest(raw) == outputs[tag],
                    f"Unexpected image bytes: {raw}")
        pair = saved["traces"]
        require([p["pass"] for p in pair] == [0, 1] and pair[0]["hash"] == pair[1]["hash"],
                "Missing or inconsistent cold and warm pair")
        bands_at_start = 0
        for p in pair:
            # spk_band_render_bands() counts the entire process. A warm
            # render does not repeat the bands used by the cold render.
            require(type(p["bands"]) is int and p["bands"] >= bands_at_start, "Invalid process band count")
            bands = p["bands"] - bands_at_start
            bands_at_start = p["bands"]
            trace = p["trace"]
            require(trace["native_outcome"] == "ok" and trace["schema"] == "spk.stage_timings.v1"
                    and p["polls"] > 0, "Incomplete traces")
            for name, value in trace.items():
                if name.startswith("gpu") and isinstance(value, dict):
                    require(not value.get("engaged"), "GPU leg detected")
            route = trace["film_route"]
            require(route["gpu_engaged"] == 0, "GPU film route detected")
            timing = trace["stages_ms"]
            nested = trace["nested_stages"]
            require(all(math.isfinite(v) and v >= 0 for v in timing.values()), "Invalid stage")
            require(all(child in timing and parent in timing and child != parent and parent not in nested
                        for child, parent in nested.items()), "Invalid timing hierarchy")
            top = sum(v for k, v in timing.items() if k not in nested)
            require(abs(top - trace["top_level_ms"]) <= .001 * len(timing), "Nested stages counted twice")
            # Wall times are inclusive of child timers, not CPU seconds. Do
            # not assign elapsed time outside timed scopes to a named stage.
            stages.append(dict(width=w, height=h, texture=data["texture"], version=tag, order=i + 1,
                               state=("cold", "warm")[p["pass"]], bands=bands,
                               wall_ms=trace["wall_ms"], top_level_ms=trace["top_level_ms"],
                               **{k + "_ms": v for k, v in timing.items() if k not in nested},
                               **{parent + "_includes_" + k + "_ms": timing[k] for k, parent in nested.items()}))
            require(all(math.isfinite(p[k]) and p[k] > 0 for k in ("cpu_s", "wall_s", "rss_mib")),
                    "Invalid measurement")
            require(abs(trace["wall_ms"] * .001 - p["wall_s"]) < .1, "Wall clock mismatch")
        traces.append(pair)
    image = read(run / "quality.json")
    require(image["full_n"] == w*h and image["sample_pixels"] == min(65536, w*h),
            "Wrong colour comparison dimensions")
    quality = {k: image[k] for k in ("sample_pixels", "sample_p95_de00", "sample_max_de00",
               "block16_p95_de00", "clip_changes", "max_abs_rgb", "rgb_rmse")}
    require(all(math.isfinite(v) and v >= 0 for v in quality.values()), "Bad comparison result")
    require(quality["clip_changes"] <= w*h, "Implausible clipping count")
    energies = [{k: row[k] for k in ("cpu_s", "wall_s", "rss_mib", "bands")}
                for pair in traces for row in pair]
    with (run / "runs.csv").open(newline="") as f:
        announced = list(csv.DictReader(f))
    require(len(announced) == 8, "Need exactly eight measured frames")
    for j, (row, measure) in enumerate(zip(announced, energies)):
        tag = data["order"][j // 2]
        require(row["version"] == tag and int(row["order"]) == 1+j//2 and
                row["state"] == ("cold", "warm")[j % 2] and row["output"] == outputs[tag] and
                row["texture"] == data["texture"] and int(row["width"]) == w and int(row["height"]) == h and
                all(float(row[k]) == v for k, v in measure.items()), f"CSV/trace drift in row {j+1}")
    report = []
    for i, state in enumerate(("cold", "warm")):
        row = dict(width=w, height=h, texture=data["texture"], state=state, workers=data["worker_limit"])
        for label, idxs in [("before", (0, 3)), ("after", (1, 2))]:
            # Expose BOTH readings. Two observations are not a distribution.
            for key in ("cpu_s", "wall_s", "rss_mib"):
                vals = [traces[j][i][key] for j in idxs]
                row[label + "_1_" + key], row[label + "_2_" + key] = vals
                row[label + "_mean_" + key] = round(statistics.mean(vals), 6)
            row[label + "_sha256"] = outputs[label]
        row.update(quality)
        report.append(row)
    # The source scene, binaries, harness and recipe must be identical
    # across the grid. Only the unscaled crop and grain state may vary.
    common = {k: v for k, v in data.items() if k not in ("photo", "texture")}
    # photo_pair.decode adds the parent digest and origin only when cropping.
    # Never substitute a crop's digest for its missing parent.
    is_full = (w, h) == (5856, 3909)
    if is_full:
        require("crop_left" not in photo and "crop_top" not in photo and
                photo.get("full_decoded_sha256", photo["decoded_sha256"]) == photo["decoded_sha256"],
                "Invalid full-frame identity")
        parent = photo["decoded_sha256"]
    else:
        require((w, h) in {(3840, 2160), (384, 256)} and
                (photo.get("crop_left"), photo.get("crop_top")) == ((5856-w)//2, (3909-h)//2),
                "Not the recorded centre crop")
        parent = photo.get("full_decoded_sha256")
    for token in (photo["source_sha256"], parent, photo["decoded_sha256"]):
        require(isinstance(token, str) and len(token) == 64 and
                all(c in "0123456789abcdef" for c in token), "Malformed image identity")
    common.update(source_sha256=photo["source_sha256"], decoded=parent, space=photo["colour_space"])
    return report, common, photo["decoded_sha256"], stages


def write_table(output, rows):
    require(rows and all(row.keys() == rows[0].keys() for row in rows), "Inconsistent columns")
    with output.open("w", newline="", encoding="utf-8") as f:
        writer = csv.DictWriter(f, fieldnames=list(rows[0]), lineterminator="\n")
        writer.writeheader()
        writer.writerows(rows)


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("runs", type=Path, nargs="+")
    cli.add_argument("--output", type=Path, required=True)
    cli.add_argument("--stages", type=Path, help="also write per-pass inclusive stage timings, milliseconds")
    cli.add_argument("--pixels", action="store_true", help="re-hash all retained raw output pixels")
    args = cli.parse_args()
    rows, reference, sizes, keys, timings = [], None, {}, set(), []
    if args.stages:
        require(args.stages.resolve() != args.output.resolve(), "Output paths must be distinct")
    for run in args.runs:
        for out in (args.output, args.stages):
            if out:
                require(out.resolve().parent != run.resolve(), "Keep summaries outside raw data directories")
        records, recipe, source, stages = checked(run, args.pixels)
        if reference is None:
            reference = recipe
        require(reference == recipe, "Cannot aggregate unrelated measurements")
        r = records[0]
        dims = (r["width"], r["height"])
        key = (*dims, r["texture"])
        require(key not in keys and sizes.setdefault(dims, source) == source,
                "Duplicate key or nonidentical crop")
        keys.add(key)
        rows.extend(records)
        timings.extend(stages)
    write_table(args.output, rows)
    if args.stages:
        write_table(args.stages, timings)
    print(f"{len(keys)} paired conditions, {len(rows)*4} measured frames; two repeats per state/version.")


if __name__ == "__main__":
    main()
