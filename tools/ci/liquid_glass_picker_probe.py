#!/usr/bin/env python3
"""Reuse the official one-tap Save journey on the same disposable draft emulator."""
# SPDX-License-Identifier: GPL-3.0-only
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import secrets
import shlex
import tempfile
import time

from gallery_save_probe import APP, TABLE, call, check_result, fixture, only_rows, require, validate_guest


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--evidence", type=Path, required=True)
    parser.add_argument("--serial", default=os.environ.get("ANDROID_SERIAL"))
    args = parser.parse_args()
    serial = args.serial or call(["adb", "get-serialno"]).decode().strip()

    def adb(*xs, timeout=30):
        return call(["adb", "-s", serial, *map(str, xs)], timeout)

    def shell(*xs, timeout=30):
        return adb("shell", shlex.join(list(map(str, xs))), timeout=timeout).decode().strip()

    def rows(predicate=None):
        more = ("--where", predicate) if predicate else ()
        return only_rows(shell("content", "query", "--uri", TABLE, "--projection", "_id", *more))

    validate_guest(serial, shell("getprop", "ro.boot.qemu") or shell("getprop", "ro.kernel.qemu"),
                   shell("getprop", "ro.build.version.sdk"))
    # The preceding synthetic optics test cleans up its own pictures. Never
    # delete or select unexpected rows in order to make this test pass.
    require(not rows(), "Photo Picker smoke requires an empty disposable gallery")
    picker_result = shell("cmd", "package", "resolve-activity", "--brief", "-a",
                          "android.provider.action.PICK_IMAGES", "-t", "image/*")
    picker = picker_result.splitlines()[-1].split("/")[0]
    require(re.fullmatch(r"[A-Za-z][\w.]*", picker) and picker not in (APP, "android") and
            "package:" + picker in shell("pm", "list", "packages", "-s", picker).splitlines(),
            "No unique native Android photo picker")
    args.evidence.mkdir(parents=True, exist_ok=True)
    # Real system picker: the runner doesn't own the newly imported photo.
    payload = fixture()
    name = f"LiquidGalleryQA-{secrets.token_hex(8)}.png"
    path = f"/sdcard/Pictures/{name}"
    where = f"_display_name='{name}' AND relative_path='Pictures/'"
    with tempfile.TemporaryDirectory(prefix="liquid-preview-picker-") as tmp:
        source = Path(tmp) / name
        source.write_bytes(payload)
        adb("push", source, path)
    shell("am", "broadcast", "-a", "android.intent.action.MEDIA_SCANNER_SCAN_FILE", "-d", f"file://{path}")
    until = time.monotonic() + 30
    while not rows(where) and time.monotonic() < until:
        time.sleep(.3)
    original = rows(where)
    require(len(original) == 1 and rows() == original, "Expected exactly one external synthetic fixture")

    raw = shell("am", "instrument", "-w", "-r", "-e", "gallery_save_picker_package", picker,
                f"{APP}.draftpreview.test/{APP}.DraftLiquidGlassInstrumentation", timeout=430)
    (args.evidence / "liquid-first-save-instrumentation.txt").write_text(raw + "\n", encoding="utf-8")
    exported = str(check_result(raw))
    require(exported != original[0] and set(rows()) == {original[0], exported},
            "Export did not publish exactly one distinct output")
    require(adb("exec-out", "cat", path) == payload, "The original photo's bytes changed")
    (args.evidence / "liquid-first-save-report.json").write_text(json.dumps({
        "result": "PASS",
        "scope": "Liquid Glass Debug app, Android 35 emulator; not formal signature or physical phone",
        "originalSha256Unchanged": hashlib.sha256(payload).hexdigest(),
        "singleRotatedJpeg": True,
    }, indent=2) + "\n", encoding="utf-8")
    print("LIQUID_FIRST_SAVE: PASS (real picker, rotate, first Save/Export, one verified JPEG, original untouched)")


if __name__ == "__main__":
    main()
