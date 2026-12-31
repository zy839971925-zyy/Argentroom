#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Verify the pinned FlutterJNI native and callback boundary after R8, without another APK."""
import argparse
import pathlib
import re
import subprocess
import tempfile
import zipfile

CLASS = "io.flutter.embedding.engine.FlutterJNI"
DESCRIPTOR = "L" + CLASS.replace(".", "/") + ";"

def expected(javap, embedding):
    lines = subprocess.check_output([javap, "-p", "-s", "-cp", str(embedding), CLASS], text=True).splitlines()
    methods, native = set(), set()
    for line, following in zip(lines, lines[1:]):
        match = re.search(r"([\w.$<>]+)\(", line)
        if not match or not following.strip().startswith("descriptor:"):
            continue
        name = match.group(1)
        if "lambda$" in name:
            continue
        descriptor = following.split(":", 1)[1].strip()
        if not descriptor.startswith("("):
            continue
        member = ("<init>" if name == CLASS else name, descriptor)
        methods.add(member)
        if " native " in line:
            native.add(member)
    if len(methods) < 100 or len(native) < 30:
        raise ValueError("Incomplete pinned FlutterJNI input")
    return methods, native

def actual(dexdump, apk):
    sections = []
    with zipfile.ZipFile(apk) as z, tempfile.TemporaryDirectory() as directory:
        for entry in z.namelist():
            if not re.fullmatch(r"classes[0-9]*\.dex", entry):
                continue
            raw = z.read(entry)
            if DESCRIPTOR.encode() not in raw:
                continue
            path = pathlib.Path(directory) / "probe.dex"
            path.write_bytes(raw)
            # Dexdump may print modified-UTF8 String constants; the JNI descriptors and
            # method symbols below are ASCII. Do not reject unrelated photo/UI strings.
            stream = subprocess.Popen([dexdump, str(path)], text=True, encoding="utf-8",
                                      errors="replace", stdout=subprocess.PIPE)
            active = False
            block = []
            for line in stream.stdout:
                if "Class descriptor" in line:
                    if active:
                        sections.append("".join(block))
                        block = []
                    active = ("'" + DESCRIPTOR + "'") in line
                if active:
                    block.append(line)
            if active:
                sections.append("".join(block))
            if stream.wait() != 0:
                raise ValueError("DEX reader failed")
    if len(sections) != 1:
        raise ValueError("Exactly one FlutterJNI definition is required")
    return set(re.findall(r"name\s+:\s+'([^']+)'\s+type\s+:\s+'(\([^']+)'", sections[0]))

if __name__ == "__main__":
    p = argparse.ArgumentParser()
    p.add_argument("--apk", type=pathlib.Path, required=True)
    p.add_argument("--embedding", type=pathlib.Path, required=True)
    p.add_argument("--dexdump", required=True)
    p.add_argument("--javap", default="javap")
    a = p.parse_args()
    methods, native = expected(a.javap, a.embedding)
    found = actual(a.dexdump, a.apk)
    missing = methods - found
    if missing:
        raise SystemExit("Missing pinned FlutterJNI symbols: " + repr(sorted(missing)))
    print(f"FlutterJNI intact after APK assembly: {len(methods)} declared methods, including {len(native)} native")
