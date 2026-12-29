#!/usr/bin/env python3
"""Inspect actual iOS binaries, including the Xcode debug dylib.

A Swift availability guard cannot keep an unavailable global out of dyld.
See Silverphase #134. Argentroom uses LibRaw and needs neither RAW 9 import.
"""
from pathlib import Path
import plistlib
import re
import subprocess
import sys

RAW9 = re.compile(r"\b_?CIRAWDecoderVersion9(?:DNG)?\b")


def check(app):
    with (app / "Info.plist").open("rb") as info:
        executable = app / plistlib.load(info)["CFBundleExecutable"]
    if not executable.is_file():
        raise ValueError(f"missing main executable {executable}")
    files = [executable, *app.rglob("*.dylib")]
    for bundle in [*app.rglob("*.appex"), *app.rglob("*.framework")]:
        with (bundle / "Info.plist").open("rb") as info:
            files.append(bundle / plistlib.load(info)["CFBundleExecutable"])
    for binary in files:
        imports = subprocess.check_output(["xcrun", "nm", "-arch", "all", "-u", str(binary)], text=True)
        if RAW9.search(imports):
            raise ValueError(f"{binary} imports an unsupported Core Image RAW 9 global")
        print(f"RAW linkage OK  {binary.relative_to(app)}")


if __name__ == "__main__":
    check(Path(sys.argv[1]))
