#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Assert fixture, app catalogue mappings, immutable artwork and real chip bitmaps."""
from __future__ import annotations
from collections import Counter
from hashlib import sha256
import json
from pathlib import Path
import re
import subprocess
from PIL import Image, ImageChops, ImageOps

ROOT = Path(__file__).resolve().parents[2]
ASSETS = ROOT / "app/src/main/assets/silverphase"
OLD_PATH = ASSETS / "covers"
NEW_PATH = ASSETS / "package-studies"
OLD = "79ac0145398f0be1026ddd84af25bcb2cf41aef6"
BASE = ROOT / "app/src/main/java/com/argentroom/app/silverphase"


def main():
    stocks = json.loads((ASSETS / "stock_catalog.json").read_text())["stocks"]
    spec = json.loads((ROOT / "tools/artwork/package_studies.json").read_text())["stocks"]
    by_id = {r["id"]:r for r in spec}
    assert len(stocks) == 138
    assert len(by_id) == len(spec) == 105
    pack_ids = {x["id"] for x in stocks if x["id"] in by_id and not x["id"].startswith("lab_")}
    labs = {x["id"] for x in stocks if x["id"].startswith("lab_")}
    assert len(pack_ids) == 92 and len(labs) == 12
    refs = Counter(x["evidence"] for x in spec)
    assert set(by_id) == pack_ids | labs | {"lc_standard"}
    assert {p.stem for p in NEW_PATH.glob("*.webp")} == set(by_id)
    assert all(r["sources"] or r["evidence"] in {"lab","derived"} for r in spec)
    assert all(u.startswith("https://") for r in spec for u in r["sources"])
    ids = set(re.findall(r'"([a-z0-9]+_[a-z0-9_]+)"', (BASE / "stock" / "SpBoxLabels.kt").read_text()))
    assert ids - {"lc_standard"} == pack_ids
    shared = {"kodak_portra_800_push1", "kodak_portra_800_push2"}
    assert set(x["id"] for x in stocks) - (pack_ids | labs | shared) == {
        p.stem for p in OLD_PATH.glob("*.webp") if not p.stem.startswith("workflow_")
    }
    old = sorted(OLD_PATH.glob("*.webp"))
    assert len(old) == 34
    for p in old:
        before = subprocess.check_output(["git","show",f"{OLD}:{p.relative_to(ROOT)}"], cwd=ROOT)
        assert p.read_bytes() == before, p
    hashes = {dims:set() for dims in ((96,54),(92,42))}
    chips = {dims:{} for dims in hashes}
    greys = {dims: [255, 0] for dims in hashes}
    for p in sorted(NEW_PATH.glob("*.webp")):
        with Image.open(p) as im:
            assert im.size == (384,216) and im.format=="WEBP" and im.mode == "RGB", p
            for dims, valid in hashes.items():
                # Approximate the decoder's bounded inSampleSize then actual camera center crop.
                chip = ImageOps.fit(im.resize((96,54), Image.Resampling.BOX), dims, Image.Resampling.LANCZOS)
                h = sha256(chip.tobytes()).hexdigest()
                light = chip.convert("L").getextrema()
                diff = light[1] - light[0]
                assert h not in valid and diff >= 100, (p,dims,light)
                chips[dims][p.stem] = chip
                valid.add(h)
                greys[dims][0]=min(greys[dims][0],diff)
                greys[dims][1]=max(greys[dims][1],diff)
    print("OK: 34 legacy assets byte-identical; 138 stock mappings; 105 new WebP assets")
    print("Evidence:",dict(sorted(refs.items())))
    print("Unique preview hashes:", {dims:len(h) for dims,h in hashes.items()},
          "gray spans:", {dims: tuple(r) for dims,r in greys.items()})
    # Unique hashes alone can be faked by the paper grain. Count pixels with
    # a real (>32/255 RGB level) difference at each final rail size, across
    # all C(105,2)=5,460 pairs, including two nearly identical VISION 500T
    # stocks whose film negative numbers 5279 / 5263 must remain separate.
    for dims, group in chips.items():
        best = (dims[0]*dims[1]+1, "", "")
        items = sorted(group.items())
        for i, (a, im) in enumerate(items):
            for b, other in items[i+1:]:
                rr, gg, bb = ImageChops.difference(im,other).split()
                h = ImageChops.lighter(rr,ImageChops.lighter(gg,bb)).histogram()
                best = min(best,(sum(h[33:]),a,b))
        assert best[0] >= 8, (dims, best)
        print("Minimum substantial pixel difference (not mere grain) at", dims, ":", best)
    print("New package asset bytes:",sum(p.stat().st_size for p in NEW_PATH.glob("*.webp")))


if __name__ == "__main__":
    main()
