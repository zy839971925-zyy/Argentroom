#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Read-only asset check against the published v1.3.7 APK.

Read an authenticated local release and either the checked-out asset roots
or the prospective install file. No extraction, network or photo access.
This does NOT authenticate the new signer or run Android migrations.
"""
import argparse
import hashlib
import json
from contextlib import ExitStack
from pathlib import Path
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[2]
PREVIOUS = "6601464cd5390154b738b3c9d50ac7e120516a1fa926c4979a7cf975143d6a88"
PROFILES = "assets/spektra/profiles/"
ASSETS = (
    ("assets/spektra/presets.json", "presets", 117),
    ("assets/silverphase/stock_catalog.json", "stocks", 126),
)


def fail(message):
    raise SystemExit("upgrade-assets: " + message)


def asset_names(apk):
    names = [name for name in apk.namelist() if name.startswith("assets/")]
    if len(names) != len(set(names)):
        fail("duplicate asset name")
    return set(names)


def tree_read(name):
    module = "engine/spektra-core" if name.startswith("assets/spektra/") else "app"
    return (ROOT / module / "src/main" / name).read_bytes()


def indexed(data, key):
    rows = json.loads(data)[key]
    by_id = {row["id"]: row for row in rows}
    if len(rows) != len(by_id):
        fail(f"duplicate ID in {key}")
    return by_id


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("previous", type=Path, help="Argentroom-v1.3.7.apk")
    cli.add_argument("--candidate", type=Path, help="new APK (default: source assets)")
    args = cli.parse_args()
    with ExitStack() as stack:
        stream = stack.enter_context(args.previous.open("rb"))
        digest = hashlib.sha256()
        for block in iter(lambda: stream.read(1 << 20), b""):
            digest.update(block)
        if digest.hexdigest() != PREVIOUS:
            fail("v1.3.7 file does not match the published SHA256SUMS.txt")
        stream.seek(0)
        old = stack.enter_context(ZipFile(stream))
        names = asset_names(old)
        read = tree_read
        if args.candidate:
            new = stack.enter_context(ZipFile(args.candidate))
            asset_names(new)
            read = new.read
        profiles = sorted(k for k in names if k.startswith(PROFILES) and k.endswith(".json"))
        if len(profiles) != 126:
            fail("unexpected v1.3.7 profile count")
        for profile in profiles:
            if old.read(profile) != read(profile):
                fail(f"changed spectral data: {profile}")
        print("126 v1.3.7 profiles: byte-identical")
        for name, key, count in ASSETS:
            before = indexed(old.read(name), key)
            after = indexed(read(name), key)
            if len(before) != count:
                fail(f"unexpected v1.3.7 {key} count")
            for ident, row in before.items():
                if after.get(ident) != row:
                    fail(f"changed or missing {key} row {ident}")
            print(f"{key}: {count} unchanged, {len(after)-count} added")


if __name__ == "__main__":
    main()
