#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Read-only, offline ARM64 payload check for a specified local Argentroom APK.

A pass only describes ZIP/ELF layout. It is not a signature, legal-asset, install,
page-size runtime or release decision. Run the separate product gates too.
"""
from __future__ import annotations

import argparse
import hashlib
import json
from pathlib import Path
import re
import stat
import struct
import sys
from typing import BinaryIO
import zipfile
import zlib

ABI = "arm64-v8a"
MACHINE = 183  # EM_AARCH64
REQUIRED = {"libspektra.so", "libsfraw.so", "libsfpng.so", "libsftiff.so"}
PAGE = 16 * 1024
MIB = 1024 * 1024
HEADER = struct.Struct("<16sHHIQQQIHHHHHH")
PROGRAM = struct.Struct("<IIQQQQQQ")
LOCAL = struct.Struct("<4s5H3I2H")


def require(condition: bool, message: str) -> None:
    if not condition:
        raise ValueError(message)


def check_elf(data: bytes) -> dict:
    require(len(data) >= HEADER.size, "Truncated ELF header")
    ident, kind, machine, version, _, start, _, _, size, stride, count, *_ = HEADER.unpack_from(data)
    require(ident[:7] == b"\x7fELF\x02\x01\x01", "Expected little-endian ELF64")
    require(kind == 3 and machine == MACHINE and version == 1, "Expected ARM64 ET_DYN")
    require(size == HEADER.size and stride == PROGRAM.size, "Invalid ELF header size")
    require(0 < count <= 1024 and start >= size and start + count * stride <= len(data),
            "Invalid program-header table")
    aligns = []
    executable = False
    for offset in range(start, start + count * stride, stride):
        ptype, flags, pos, va, _, stored, memory, alignment = PROGRAM.unpack_from(data, offset)
        if ptype != 1:  # PT_LOAD
            continue
        require(stored <= memory and pos + stored <= len(data) and va + memory <= 1 << 64,
                "PT_LOAD outside file or memory")
        require(alignment >= PAGE and alignment & (alignment - 1) == 0,
                "PT_LOAD alignment below 16 KiB or not a power of two")
        require((pos - va) % alignment == 0, "PT_LOAD file and virtual offset mismatch")
        aligns.append(alignment)
        executable |= bool(flags & 1 and stored > 0)
    require(executable, "No file-backed executable PT_LOAD")
    return dict(loads=len(aligns), minimum_alignment=min(aligns), bytes=len(data),
                sha256=hashlib.sha256(data).hexdigest())


def payload_offset(stream: BinaryIO, member: zipfile.ZipInfo) -> int:
    stream.seek(member.header_offset)
    raw = stream.read(LOCAL.size)
    require(len(raw) == LOCAL.size, "Incomplete ZIP header")
    magic, _, flags, method, _, _, crc, packed, size, names, extra = LOCAL.unpack(raw)
    require(magic == b"PK\x03\x04" and flags == member.flag_bits and method == member.compress_type,
            "Local and central ZIP headers disagree")
    if not flags & 8:  # no trailing data descriptor
        require((crc, packed, size) == (member.CRC, member.compress_size, member.file_size),
                "Local and central ZIP sizes or CRC disagree")
    # Native paths have an ASCII contract; ZipFile.open also checks every local name.
    return member.header_offset + LOCAL.size + names + extra


def digest(stream: BinaryIO) -> str:
    stream.seek(0)
    h = hashlib.sha256()
    for block in iter(lambda: stream.read(MIB), b""):
        h.update(block)
    return h.hexdigest()


def inspect(stream: BinaryIO, expected: str | None = None) -> dict:
    """Inspect the uncompressed, direct-load packaging used by this app."""
    length = stream.seek(0, 2)
    require(22 <= length <= 256 * MIB, "APK size outside preflight limits")
    # Keep memory bounded before ZipFile loads members. Our normal builds are
    # single-disk ZIP32 without comments; do not guess unsupported variants.
    stream.seek(-22, 2)
    end, disk, central_disk, here, total, size, start, comment = struct.unpack("<4s4H2IH", stream.read(22))
    require(end == b"PK\x05\x06" and (disk, central_disk, comment) == (0, 0, 0)
            and here == total and 0 < total <= 20000 and 0 < size <= 8 * MIB and start + size == length - 22,
            "Unsupported central directory (expected one ordinary ZIP32 APK)")
    actual = digest(stream)
    if expected is not None:
        require(bool(re.fullmatch("[0-9a-fA-F]{64}", expected)) and actual == expected.lower(), "APK SHA-256 mismatch")

    with zipfile.ZipFile(stream) as archive:
        members = archive.infolist()
        paths = {entry.filename for entry in members}
        require(len(paths) == len(members) == total and archive.start_dir == start, "Duplicate or ambiguous ZIP entries")
        require({"AndroidManifest.xml", "classes.dex"} <= paths, "Missing manifest or primary classes.dex")
        require(sum(item.file_size for item in members) <= 512 * MIB, "Expanded APK exceeds preflight limit")
        libraries = {}
        for item in members:
            name = item.filename
            require(name == item.orig_filename and "\\" not in name
                    and not {".", "..", ""}.intersection(name.removesuffix("/").split("/"))
                    and not stat.S_ISLNK(item.external_attr >> 16), "Non-canonical ZIP path")
            require(not item.flag_bits & 1 and item.compress_type in (zipfile.ZIP_STORED, zipfile.ZIP_DEFLATED),
                    "Encrypted or unsupported ZIP entry")
            pos = payload_offset(stream, item)
            require(pos + item.compress_size <= start and item.file_size <= 128 * MIB, "Invalid ZIP member size")
            if item.is_dir():
                require(item.file_size == 0 and archive.read(item) == b"", "Directory has a payload")
                continue
            if item.compress_type == zipfile.ZIP_STORED:
                require(item.file_size == item.compress_size and pos % 4 == 0, "Invalid uncompressed layout")
            native = name.startswith("lib/") or name.endswith(".so")
            if native:
                match = re.fullmatch(r"lib/arm64-v8a/(lib[A-Za-z0-9_.+\-]+\.so)", name)
                require(match is not None, "Unexpected ABI or nonstandard native path")
                require(item.compress_type == zipfile.ZIP_STORED and pos % PAGE == 0,
                        "Expected uncompressed 16 KiB-aligned native library")
                require(0 < item.file_size <= 64 * MIB, "Native library size outside preflight limits")
                try:
                    facts = check_elf(archive.read(item))
                except ValueError as error:
                    raise ValueError(f"{name}: {error}") from error
                libraries[match[1]] = dict(offset=pos, **facts)
            else:
                consumed = 0
                with archive.open(item) as f:
                    for block in iter(lambda: f.read(MIB), b""):
                        consumed += len(block)
                require(consumed == item.file_size, "Incomplete ZIP entry")
                if name in ("AndroidManifest.xml", "classes.dex"):
                    require(consumed > 0, "Empty manifest or DEX")
        require(REQUIRED <= libraries.keys(), "Missing core library: " + ", ".join(sorted(REQUIRED - libraries.keys())))
    require(actual == digest(stream), "APK changed during preflight")
    return dict(scope="read-only host ZIP/ELF only", sha256=actual, bytes=length, entries=total, abi=ABI,
                libraries=libraries, unchecked=["package/version", "signature", "assets/notices", "install/upgrade",
                                               "real ARM64 JNI", "16 KiB runtime", "publication"])


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", type=Path, required=True, help="An explicit local, regular .apk build output")
    parser.add_argument("--expected-sha256", help="Optional independently recorded APK digest")
    args = parser.parse_args(argv)
    try:
        path = args.apk
        require(path.suffix.lower() == ".apk" and stat.S_ISREG(path.lstat().st_mode), "Expected regular local APK")
        with path.open("rb") as stream:
            result = inspect(stream, args.expected_sha256)
        print(json.dumps(result, indent=2, sort_keys=True))
    except (ValueError, OSError, EOFError, struct.error, zipfile.BadZipFile, NotImplementedError, zlib.error) as exc:
        print(f"ARM64 host preflight failed: {exc}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
