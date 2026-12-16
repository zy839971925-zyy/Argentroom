#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Measure actual photographic spatial passes, not just a colour table.

Offline. Accepts only the two published CC0 JPEGs documented under
docs/images/darkroom. Never writes photographs or EXIF to the report.
Optional --leg-cache DIR stores the rendered CC0 pixels as .f32 files
in a separate local scratch directory for interruption-safe long runs.
"""
from __future__ import annotations

import argparse
import csv
import hashlib
import io
import json
import math
import os
from pathlib import Path
import platform
import statistics
import subprocess
import tempfile

import colour
import numpy as np
from PIL import Image, ImageCms, __version__ as PIL_VERSION

import film_matrix as fm
import spectral_audit as spectral


def srgb(values):
    return np.where(values <= .0031308, values*12.92, 1.055*values**(1./2.4)-.055)


def linear(values):
    return np.where(values <= .04045, values/12.92, ((values+.055)/1.055)**2.4)


def excursions(ref, test, exhaustive):
    """Full, exact 16-pixel frame and interior. No full-size Lab or mask plane.

    The edge is distance <16 to the nearest boundary pixel; corners count
    once. A small image can have an empty interior; don't call that zero error.
    """
    h, width = ref.shape[:2]
    pairs = [arr.reshape(-1, 3) for arr in (ref, test)]
    size = h * width
    enabled = exhaustive or size <= 1024 * 1024
    inside = max(h - 32, 0) * max(width - 32, 0)
    sizes = {"full": size, "edge16": size - inside, "inner": inside}
    worst = {name: (-1., 0) for name in sizes}
    counts = {name: [0, 0, 0] for name in sizes}
    if enabled:
        for offset in range(0, size, 65536):
            a, b = [spectral.lab(rows[offset:offset+65536]) for rows in pairs]
            errors = colour.delta_E(a, b, method="CIE 2000")
            fm.require(np.isfinite(errors).all(), "Non-finite ΔE00")
            ids = np.arange(offset, offset + len(errors))
            y, x = np.divmod(ids, width)
            edge = (y < 16) | (x < 16) | (y >= h - 16) | (x >= width - 16)
            for name, keep in (("full", slice(None)), ("edge16", edge), ("inner", ~edge)):
                e = errors[keep]
                if not e.size:
                    continue
                peak = int(np.argmax(e))
                if e[peak] > worst[name][0]:
                    worst[name] = float(e[peak]), int(ids[keep][peak])
                for i, threshold in enumerate((1., 2., 5.)):
                    counts[name][i] += int(np.count_nonzero(e > threshold))
    result = {}
    for name, n in sizes.items():
        value, index = worst[name]
        result[name + "_n"] = n
        measured = enabled and n > 0
        for k, v in (("max_de00", value), ("max_x", index % width), ("max_y", index // width),
                     ("gt1", counts[name][0]), ("gt2", counts[name][1]), ("gt5", counts[name][2])):
            result[name + "_" + k] = v if measured else None
    return result


def measure(ref, test, exhaustive=False):
    """All pixels for encoded error, clipping and block means. Lab sample + optional full tails.

    Pixel noise is not colour error. Also measure linear-light block averages
    and the two images' within-block Y' residual energy. Edge fragments that
    cannot form a complete block contribute to full-resolution metrics only.
    """
    fm.require(ref.shape == test.shape and ref.ndim == 3 and ref.shape[-1] == 3, "Shape mismatch")
    height, width, _ = ref.shape
    fm.require(min(width, height) >= 16, "Insufficient pixels for a block")
    peak, changes, total = 0., 0, 0.
    energies = [0., 0.]
    blocks = [[], []]
    for y in range(0, height, 64):
        rows = [v[y:y+64] for v in (ref, test)]
        delta = np.abs(rows[0] - rows[1])
        fm.require(np.isfinite(delta).all(), "Non-finite sample")
        peak = max(peak, float(delta.max()))
        total += float(np.square(delta).sum(dtype=np.float64))
        changes += int(np.count_nonzero(spectral.clipped(rows[0]) ^ spectral.clipped(rows[1])))
        for j, piece in enumerate(rows):
            nr, nc = piece.shape[0] // 16, width // 16
            if not nr:
                continue
            pixels = piece[:nr*16, :nc*16].reshape(nr, 16, nc, 16, 3)
            blocks[j].append(srgb(linear(pixels).mean(axis=(1, 3), dtype=np.float64)))
            luma = pixels @ np.array([.2126, .7152, .0722], dtype=np.float32)
            residual = luma - luma.mean(axis=(1, 3), keepdims=True)
            energies[j] += float(np.square(residual).sum(dtype=np.float64))
    size = width * height
    result = dict(max_abs_rgb=peak, rgb_rmse=math.sqrt(total / (size * 3)),
                  clip_changes=changes, clip_fraction=changes / size,
                  psnr_db=-10*math.log10(total / (size * 3)) if total else None)
    result.update(excursions(ref, test, exhaustive))
    # Use the same stratified subset for every intent on a given frame.
    take = min(size, 65536)
    indices = np.floor((np.arange(take)+.5)*(size/take)).astype(np.int64)
    result["sample_pixels"] = take
    samples = [v.reshape(-1, 3)[indices] for v in (ref, test)]
    result.update(spectral.paired(*samples, "sample"))
    a, b = [np.concatenate(x, axis=0).reshape(-1, 3) for x in blocks]
    result["blocks"] = len(a)
    result.update(spectral.paired(a, b, "block16"))
    for tag, energy in zip(("ref", "test"), energies):
        result[tag+"_detail_rms"] = math.sqrt(energy / (len(a) * 256))
    return result


def digest(path):
    result = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(2 ** 20), b""):
            result.update(chunk)
    return result.hexdigest()


def centre(width, height, rgba, crop):
    """Centre cut only; no resizing, interpolation, orientation or gamma changes."""
    w, h = crop
    fm.require(16 <= w <= width and 16 <= h <= height, "Crop outside the original")
    left, top = (width - w) // 2, (height - h) // 2
    array = np.frombuffer(rgba, dtype=np.uint8).reshape(height, width, 4)
    return array[top:top+h, left:left+w].tobytes(), (left, top)


def decode(image, crop=None):
    name, (width, height), box, source_digest, raw = fm.reference_photo(image)
    with Image.open(io.BytesIO(raw)) as im:
        fm.require(im.size == (width, height) and im.mode == "RGB", "Unexpected JPEG")
        fm.require(im.getexif().get(274, 1) == 1, "Non-canonical orientation")
        icc = ImageCms.ImageCmsProfile(io.BytesIO(im.info["icc_profile"]))
        title = ImageCms.getProfileDescription(icc).strip()
        fm.require(title == "sRGB IEC61966-2.1", "Reference must be encoded sRGB")
        rgba = im.convert("RGBA").tobytes()
    identity = raw_identity(width, height, box, source_digest, rgba, title)
    if crop is not None:
        rgba, origin = centre(width, height, rgba, crop)
        w, h = crop
        name += f"-centre{w}x{h}"
        identity.update(width=w, height=h, box=1, full_decoded_sha256=identity["decoded_sha256"],
                        crop_left=origin[0], crop_top=origin[1],
                        decoded_sha256=hashlib.sha256(rgba).hexdigest())
    return name, identity, rgba


def raw_identity(width, height, box, source_digest, rgba, title):
    return dict(width=width, height=height, box=box, source_sha256=source_digest,
                decoded_sha256=hashlib.sha256(rgba).hexdigest(), colour_space=title)


def render(binary, root, raw, meta, leg, cache=False):
    target = root / (leg+".f32")
    cmd = [binary, fm.ASSETS, meta["width"], meta["height"], meta["box"], meta["film"],
           meta["paper"], meta["direct"], meta["intent"], leg, meta["texture"], meta["passes"],
           meta["halo"], target]
    if "dir_percent" in meta:
        cmd.append(meta["dir_percent"])
        if meta.get("without_sharpening"):
            cmd.append("no-sharpen")
    manifest = root / (leg+".json")
    if cache and manifest.exists():
        obj = json.loads(manifest.read_text())
        fm.require(obj["protocol"] == meta and obj["leg"] == leg, f"Unmatched {leg} checkpoint")
        fm.require(digest(target) == obj["sha256"], f"Damaged {leg} checkpoint")
        results = obj["traces"]
    else:
        proc = subprocess.run(list(map(str, cmd)), input=raw, stdout=subprocess.PIPE, check=True)
        results = [json.loads(row) for row in proc.stdout.splitlines()]
    fm.require([r["pass"] for r in results] == list(range(meta["passes"])), "Missing render")
    for entry in results:
        fm.require(entry["trace"]["schema"] == "spk.stage_timings.v1" and
                   entry["trace"]["native_outcome"] == "ok" and entry["polls"] > 0,
                   "Missing or unsuccessful trace")
    stable = len({r["hash"] for r in results}) == 1
    fm.require(stable or meta["texture"] == "grain", "Unstable deterministic render")
    shape = (meta["height"] // meta["box"], meta["width"] // meta["box"], 3)
    fm.require(target.stat().st_size == 4*math.prod(shape), "Incomplete frame")
    if cache and not manifest.exists():
        marker = manifest.with_suffix(".pending")
        marker.write_text(json.dumps(dict(protocol=meta, leg=leg, sha256=digest(target),
                                          traces=results), allow_nan=False) + "\n")
        marker.replace(manifest)
    recorded = {leg+"_cold_s": results[0]["wall_s"], leg+"_cold_cpu_s": results[0]["cpu_s"],
                leg+"_rss_mib": results[-1]["rss_mib"],
                leg+"_identical": stable if len(results) > 1 else None,
                leg+"_bands": results[0]["bands"],
                leg+"_fft_fallbacks": sum(r["trace"]["fft_fallbacks"] for r in results)}
    for key in ("wall_s", "cpu_s"):
        recorded[leg+"_warm_"+key] = (statistics.median(v[key] for v in results[1:])
                                       if len(results) > 1 else None)
    return np.memmap(target, mode="r", dtype=np.float32, shape=shape), results, recorded


def pair(binary, raw, meta, order, cache=None):
    summary = {k: meta[k] for k in ("name", "film", "paper", "direct", "intent", "texture", "halo",
                                     "threads", "passes", "box")}
    summary.update(width=meta["width"] // meta["box"], height=meta["height"] // meta["box"])
    with tempfile.TemporaryDirectory() as tmp:
        images, traces = {}, {}
        scratch = cache or Path(tmp)
        scratch.mkdir(parents=True, exist_ok=True)
        for leg in order:
            images[leg], traces[leg], recorded = render(binary, scratch, raw, meta, leg, cache is not None)
            summary.update(recorded)
        for tag, ref, test in (("pair", "exact", "fast"), ("display", "fast", "preview")):
            if test in images:
                summary.update({tag+"_"+k: v for k, v in measure(
                    images[ref], images[test], meta["exhaustive"]).items()})
        for image in images.values():
            image._mmap.close()
        for tag in ("cold_s", "warm_wall_s", "cold_cpu_s", "warm_cpu_s"):
            if summary["fast_"+tag]:
                summary["speedup_"+tag] = summary["exact_"+tag]/summary["fast_"+tag]
    return dict(protocol=meta, order=order, summary=summary, traces=traces)


def main(args):
    fm.require(args.threads > 0 and args.jobs > 0, "Positive worker counts required")
    fm.require(args.box is None or 1 <= args.box <= 64, "Invalid box")
    for items in (args.film, args.photo, args.intent or [], args.texture or []):
        fm.require(len(items) == len(set(items)), "Duplicate case")
    os.environ["SPK_NUM_THREADS"] = str(args.threads)
    by_id, matrix, selected = fm.routes()
    default = {v[0]: v[1:3] for v in selected}
    args.output.mkdir(exist_ok=True, parents=True)
    with tempfile.TemporaryDirectory() as tmp:
        binary = args.probe.resolve(strict=True) if args.probe else fm.compile_probe(
            Path(tmp), args.jobs, True, "photo_pair")
        common = dict(schema=1, probe=digest(binary), script=digest(Path(__file__)),
                      assets=digest(fm.ROOT / "tools/lab/catalogue.csv"),
                      profiles=digest(fm.ROOT / "tools/upstream/upstream_pin.json"),
                      threads=args.threads, machine=platform.machine(),
                      renderer="CPU; auto-export flags; Vulkan not linked",
                      python=platform.python_version(), numpy=np.__version__,
                      colour=colour.__version__, pillow=PIL_VERSION,
                      passes=args.passes, halo=args.halo, preview=args.preview, exhaustive=args.exhaustive)
        records = []
        for path in args.photo:
            name, identity, rgba = decode(path, args.crop)
            if args.box:
                identity.update(box=args.box)
            fm.require(min(identity["width"], identity["height"]) >= identity["box"] * 16,
                       "Need at least one complete 16x16 comparison block")
            for film in args.film:
                fm.require(film in default, "Unknown film")
                paper, direct = default[film]
                if args.paper:
                    paper, direct = args.paper, 0
                    fm.require(any(r[:3] == (film, paper, direct) for r in matrix), "Invalid print")
                for intent in args.intent or ["classic"]:
                    fm.require(intent != "observer" or by_id[film]["channelModel"] == "color",
                               "Observer needs a colour film")
                    for texture in args.texture or ["clean"]:
                        meta = dict(**common, **identity, name=name, film=film, paper=paper,
                                    direct=direct, intent=intent, texture=texture)
                        order = ["fast", "exact"] if bool(len(records) % 2) != args.fast_first else ["exact", "fast"]
                        meta["order"] = order
                        if args.preview:
                            order.append("preview")
                        key = f"{name}-{film}-{paper}-{intent}-{texture}-{identity['box']}-h{args.halo}"
                        report = args.output / (key+".json")
                        if report.is_file():
                            record = json.loads(report.read_text())
                            fm.require(record["protocol"] == meta and record["order"] == order,
                                       f"Mismatched cached case: choose a new output directory for {key}")
                        else:
                            checkpoint = (args.leg_cache / key if args.leg_cache else None)
                            record = pair(binary, rgba, meta, order, checkpoint)
                            part = report.with_suffix(".tmp")
                            part.write_text(json.dumps(record, allow_nan=False, indent=2)+"\n")
                            part.replace(report)
                        records.append(record["summary"])
                        result = records[-1]
                        print(key, "sample / 16×16 p95 ΔE00 (exact vs fast):",
                              "%.4f / %.4f" % (result["pair_sample_p95_de00"], result["pair_block16_p95_de00"]),
                              flush=True)
        with (args.output / "summary.csv").open("w", newline="") as f:
            writer = csv.DictWriter(f, list(records[0]))
            writer.writeheader()
            writer.writerows(records)
        print("CPU render only: no decode, encoding, gallery I/O or device claims.")


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("output", type=Path)
    cli.add_argument("--photo", type=Path, required=True, action="append")
    cli.add_argument("--film", action="append", required=True)
    cli.add_argument("--paper")
    cli.add_argument("--intent", choices=("classic", "balanced", "observer", "studio"), action="append")
    cli.add_argument("--texture", choices=("clean", "grain"), action="append")
    cli.add_argument("--halo", type=int, choices=(0, 1, 2), default=1,
                     help="0: off; 1: ordinary 4 EV headroom; 2: add 0.6 EV boost")
    cli.add_argument("--preview", action="store_true", help="Also run the same-size native preview")
    cli.add_argument("--crop", nargs=2, type=int, metavar=("WIDTH", "HEIGHT"),
                     help="Centre cut before any --box reduction; 3840 2160 for UHD (Oia only)")
    cli.add_argument("--fast-first", action="store_true",
                     help="Start alternating paired runs with Fast instead of Exact")
    cli.add_argument("--leg-cache", type=Path,
                     help="Keep raw rendered CC0 pixels and per-leg manifests in this scratch directory")
    cli.add_argument("--exhaustive", action="store_true",
                     help="Count all ΔE00 excursions also on images larger than 1 MiPixel")
    cli.add_argument("--passes", type=int, choices=range(1, 13), default=4)
    cli.add_argument("--box", type=int, help="Linear-light integer box downsample (1 for full size)")
    cli.add_argument("--threads", type=int, default=2)
    cli.add_argument("--jobs", type=int, default=2)
    cli.add_argument("--probe", type=Path, help="Use a prebuilt host photo_pair")
    main(cli.parse_args())
