#!/usr/bin/env python3
"""Spatial checks of a frozen paper proof or a Pro development series. GPL-3.0-only.

Only accepts the byte-pinned CC0 JPEG in FILM_LAB_VALIDATION.md. No image
is redistributed. The optional out/ directory holds only local test data.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path
import tempfile

import numpy as np
from PIL import Image

import colour_intents as ci
import film_matrix as fm
import photo_pair as photo
import proof_strip as proof
import spectral_audit as a

LEAF_SHA256 = "aff932284173102832e104d02acc0b898935f657aad830a30512bb2e6a2869e3"


def reference(path, box):
    fm.require(path.is_file() and path.stat().st_size < 4 << 20 and photo.digest(path) == LEAF_SHA256,
               "Use the unchanged CC0 Many green leaves.JPG")
    with Image.open(path) as src:
        exif = src.getexif()
        fm.require(src.size == (4000, 2248) and src.mode == "RGB" and exif.get(274) == 1 and
                   exif.get_ifd(34665).get(40961) == 1 and "icc_profile" not in src.info,
                   "Expected a landscape, EXIF-tagged sRGB JPEG")
        rgba = src.convert("RGBA").tobytes()
    return rgba, source_rgb(rgba, 4000, 2248, box)


def source_rgb(rgba, w, h, box):
    """Box in linear light, not gamma-encoded sRGB. One strip, not a full double frame."""
    fm.require(w % box == 0 and h % box == 0, "Partial boxes")
    values = a.SRGB.cctf_decoding(np.arange(256, dtype=float) / 255)
    result = np.empty((h // box, w // box, 3), dtype=float)
    pixels = np.frombuffer(rgba, dtype=np.uint8).reshape(h, w // box, box, 4)
    for y in range(len(result)):
        strip = pixels[y * box:(y + 1) * box, :, :, :3]
        result[y] = values[strip].mean(axis=(0, 2))
    return a.SRGB.cctf_encoding(result)


def summarize(ref, outputs):
    """A shared mask; count clips on the whole source-defined green population."""
    lab = a.lab(ref)
    angle = np.degrees(np.arctan2(lab[..., 2], lab[..., 1])) % 360
    selected = ((angle >= 108) & (angle < 173) & (np.linalg.norm(lab[..., 1:], axis=-1) > 9)
                & (lab[..., 0] >= 15) & (lab[..., 0] <= 95) & ~a.clipped(ref))
    control = ref[selected]
    fm.require(len(control) > 0, "No source greens")
    m = proof.summarize(np.full(len(control), "green"), control,
                        {k: v[selected] for k, v in outputs.items()}, ("green",))
    return len(control), m


def development(probe, output, args, film, intent, paper, rgba, ref):
    """Four strengths, one paper, a common mask across all twelve renders."""
    levels = ("100", "75", "50", "off")
    legs = ("exact", "fast", "preview")
    images = {}
    for pct in levels:
        suffix = "-soft" if args.without_sharpening else ""
        dest = output / f"{film}-{paper}-{intent}-dir-{pct}{suffix}"
        dest.mkdir(exist_ok=True)
        meta = dict(width=4000, height=2248, box=args.box, film=film, paper=paper, direct=0,
                    intent=intent, texture="clean", passes=1, halo=1, probe=photo.digest(probe),
                    source=LEAF_SHA256, threads=args.threads, dir_percent=pct,
                    without_sharpening=args.without_sharpening,
                    decoded=hashlib.sha256(rgba).hexdigest(),
                    catalogue=photo.digest(fm.ROOT / "tools/lab/catalogue.csv"))
        for leg in legs:
            image, _, _ = photo.render(probe, dest, rgba, meta, leg, cache=args.keep is not None)
            images[pct, leg] = image
    count, stats = summarize(ref, images)
    for pct in levels:
        exact = images[pct, "exact"]
        attrs = {leg + "_" + k: v for leg in legs for k, v in stats[pct, leg].items()}
        for leg in legs[1:]:
            diff = photo.excursions(exact, images[pct, leg], True)
            attrs[leg + "_max_de00"] = diff["full_max_de00"]
            attrs[leg + "_over1"] = diff["full_gt1"]
        print(film, intent, "DIR", pct, "green support", attrs["exact_green_n"], "/", count,
              "median", attrs["exact_green_h"], flush=True)
        yield dict(film=film, intent=intent, dir_percent=pct, paper=paper, box=args.box,
                   sharpening=int(not args.without_sharpening),
                   source_green=count, **attrs)


def main(args):
    fm.require(args.development or not args.without_sharpening, "Use --development for scanner controls")
    book = json.loads(proof.BOOK.read_text())
    fm.require(book["schema"] == proof.SCHEME, "Unsupported proof book")
    rows = []
    rgba, ref = reference(args.photo, args.box)
    os.environ["SPK_NUM_THREADS"] = str(args.threads)
    with tempfile.TemporaryDirectory() as tmp:
        work = Path(tmp)
        output = args.keep or work
        output.mkdir(exist_ok=True, parents=True)
        probe = args.probe or fm.compile_probe(work, 1, True, "photo_pair")
        for film in args.film or ("cinestill_800t", "kodak_portra_400"):
            pair = book["films"].get(film)
            fm.require(pair is not None, "No pairing for stock")
            for intent in args.intent or ("balanced",):
                if args.development:
                    rows.extend(development(probe, output, args, film, intent, pair["stock"], rgba, ref))
                    continue
                fm.require(intent + "_edr" in pair, "No registered EDR proof for that intent")
                media = {"stock": pair["stock"], "alt": pair[intent + "_edr"]}
                images = {}
                for key, paper in media.items():
                    dest = output / (film + "-" + paper + "-" + intent)
                    dest.mkdir(exist_ok=True)
                    meta = dict(width=4000, height=2248, box=args.box, film=film, paper=paper, direct=0,
                                intent=intent, texture="clean", passes=1, halo=1, probe=photo.digest(probe),
                                source=LEAF_SHA256, threads=args.threads)
                    for leg in ("exact", "fast"):
                        image, _, _ = photo.render(probe, dest, rgba, meta, leg, cache=args.keep is not None)
                        images[key + "_" + leg] = image
                n, stats = summarize(ref, images)
                for key, paper in media.items():
                    exact, fast = (images[key + "_" + leg] for leg in ("exact", "fast"))
                    fidelity = photo.excursions(exact, fast, True)
                    result = {leg + "_" + field: val for leg in ("exact", "fast")
                              for field, val in stats[key + "_" + leg].items()}
                    rows.append(dict(film=film, intent=intent, type=key, paper=paper, box=args.box,
                                     source_green=n, **result, **fidelity))
                    print(film, intent, key, "of", n, "common", result["exact_green_n"],
                          "signed/absolute median Δh:", result["exact_green_h"], result["exact_green_abs"],
                          "Fast vs Exact ΔE00 peak", fidelity["full_max_de00"], flush=True)
    ci.write_rows(args.csv, rows)


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("csv", type=Path)
    cli.add_argument("--photo", required=True, type=Path)
    cli.add_argument("--film", action="append")
    cli.add_argument("--development", action="store_true",
                     help="Compare 100, 75, 50 and bypass on the original print rather than swapping papers")
    cli.add_argument("--without-sharpening", action="store_true",
                     help="Diagnostic control: keep DIR series and scanner blur, disable only unsharp gain")
    cli.add_argument("--intent", choices=("balanced", "studio", "observer"), action="append")
    cli.add_argument("--box", type=int, choices=(4, 8), default=8)
    cli.add_argument("--threads", type=int, choices=range(1, 33), default=1)
    cli.add_argument("--probe", type=Path)
    cli.add_argument("--keep", type=Path, help="Keep local raw proof images and stage traces for inspection/resume")
    main(cli.parse_args())
