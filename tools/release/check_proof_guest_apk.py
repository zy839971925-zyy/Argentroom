#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Fail if the signed-candidate build does not contain the actual source-built guest."""
import argparse
import pathlib
import zipfile
import subprocess
import gzip
import re

def check(apk, aar, aapt, root):
    with zipfile.ZipFile(apk) as host, zipfile.ZipFile(aar) as guest:
        assert host.testzip() is None and guest.testzip() is None
        assert set(n.split("/")[1] for n in host.namelist() if n.startswith("lib/") and n.endswith(".so")) == {"arm64-v8a"}
        assert host.getinfo("lib/arm64-v8a/libflutter.so").file_size > 0
        for original, packed in (
            ("jni/arm64-v8a/libapp.so", "lib/arm64-v8a/libapp.so"),
            ("assets/flutter_assets/NOTICES.Z",)*2,
            ("assets/flutter_assets/FontManifest.json",)*2,
            ("assets/flutter_assets/fonts/MaterialIcons-Regular.otf",)*2,
        ):
            assert guest.read(original) == host.read(packed), packed
        notices = gzip.decompress(host.read("assets/flutter_assets/NOTICES.Z"))
        for key in (b"prism_ui", b"material_ui", b"Flutter Authors"):
            assert key in notices, key
        for name in ("LICENSE", "NOTICE"):
            rel = "legal/prism-ui/" + name
            assert host.read("assets/" + rel) == (root / "app/src/prismProof/assets" / rel).read_bytes()
        # Both APK manifest and the actual source-built AOT payload matter: a library without a
        # reachable private component is not the intended user interaction.
    manifest = subprocess.check_output([aapt, "dump", "xmltree", str(apk), "--file", "AndroidManifest.xml"], text=True)
    lines = manifest.splitlines()
    anchor = [i for i,line in enumerate(lines) if "com.argentroom.app.lab.ProofTableActivity" in line]
    assert len(anchor) == 1, "missing/duplicate proof Activity"
    i = anchor[0]
    start = next(j for j in range(i-1,-1,-1) if lines[j].lstrip().startswith("E: activity "))
    # AAPT2 prints the attribute ID even for exported=true. Match the compiled
    # value only, and stop before any child element or following component.
    end = next((j for j in range(start+1, len(lines)) if lines[j].lstrip().startswith("E: ")), len(lines))
    attrs = lines[start+1:end]
    exported = [line.strip() for line in attrs if "android:exported(" in line]
    if i >= end or len(exported) != 1 or not re.fullmatch(
        r"A: http://schemas.android.com/apk/res/android:exported\(0x[0-9a-fA-F]+\)=false", exported[0]
    ):
        raise ValueError("ProofTableActivity must have android:exported=false")
    print("Verified private native-hosted AOT proof Activity, ARM64 Flutter, exact guest payload and notices")

if __name__ == "__main__":
    p = argparse.ArgumentParser()
    p.add_argument("--apk", type=pathlib.Path, required=True)
    p.add_argument("--aar", type=pathlib.Path, required=True)
    p.add_argument("--aapt", required=True)
    p.add_argument("--root", type=pathlib.Path, default=pathlib.Path("."))
    a = p.parse_args()
    check(a.apk, a.aar, a.aapt, a.root)
