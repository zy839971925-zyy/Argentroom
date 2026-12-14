#!/usr/bin/env python3
"""Offline identity checks for Argentroom APKs and the small public release set.

The signing job verifies the APKs cryptographically with Android's apksigner.
This module checks the public certificate identity, package metadata, actual
native payload, notices, and which assets the publisher may see. No key access.
SPDX-License-Identifier: GPL-3.0-only
"""
from __future__ import annotations

import argparse
import hashlib
import re
import struct
import subprocess
import sys
import zipfile
from dataclasses import dataclass
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
APPLICATION_ID = "com.argentroom.app"
# Argentroom v1.3.0 signing identity after the owner-approved 2026-12-13 rotation.
# The v1.2.0 production key material was unavailable in GitHub/workspace, so v1.3.0
# cannot cover-install v1.2.0; users must uninstall v1.2.0 first.
PUBLIC_CERT = "9e872928865be610c16c5eae357ef37d167074bb368882df122ebb6c487592e4"
RELEASE_ABIS = {"arm64-v8a": 183, "x86_64": 62}  # ELF e_machine
TEST_ABIS = {"arm64-v8a": 183}
LIBRARIES = {"libspektra.so", "libsfraw.so", "libsfpng.so", "libsftiff.so"}
STABLE = re.compile(r"v(?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*)")
APK_LIMIT = 256 * 1024 * 1024  # AppUpdater.MAX_APK_BYTES


def require(ok: bool, detail: str) -> None:
    if not ok:
        raise ValueError(detail)


@dataclass(frozen=True)
class Version:
    tag: str
    code: int


def read_version(text: str, expected: str | None) -> Version:
    def one(key: str, token: str) -> str:
        values = re.findall(rf"^\s*{key}\s*=\s*{token}\s*$", text, re.MULTILINE)
        require(len(values) == 1, f"Expected exactly one literal {key}")
        return values[0]

    require(one("applicationId", r'"([^"]+)"') == APPLICATION_ID, "Wrong application ID")
    version = Version("v" + one("versionName", r'"([^"]+)"'), int(one("versionCode", r"([1-9]\d*)")))
    require(STABLE.fullmatch(version.tag) is not None, "Expected a stable release version")
    require(expected is None or version.tag == expected, "Source and release tag disagree")
    require(tuple(map(int, version.tag[1:].split("."))) > (1, 2, 0),
            "Version name must upgrade v1.2.0")
    require(23 < version.code <= 2_100_000_000, "Invalid upgrade version code")
    require(version.tag != "v1.3.0" or version.code == 24, "v1.3.0 uses versionCode 24")
    return version


def check_certificate(value: str) -> None:
    require(re.sub(r"[:\s]", "", value).lower() == PUBLIC_CERT,
            "Certificate does not match Argentroom's published signing identity")


def check_badging(badging: str, version: Version, package: str = APPLICATION_ID) -> None:
    lines = badging.splitlines()
    packages = [line for line in lines if line.startswith("package: ")]
    require(len(packages) == 1, "Missing or ambiguous Android package")
    for key, value in (("name", package), ("versionName", version.tag[1:]),
                       ("versionCode", str(version.code))):
        require(re.findall(rf"(?:^|\s){key}='([^']*)'", packages[0]) == [value],
                f"Unexpected APK {key}")
    require(not any(s.startswith(("application-debuggable", "application-testOnly")) for s in lines),
            "Debuggable or test-only application")
    declared = {permission for line in lines if line.startswith("uses-permission")
                for permission in re.findall(r"\bname='([^']+)'", line)}
    offline = {"android.permission.INTERNET", "android.permission.ACCESS_NETWORK_STATE",
               "android.permission.REQUEST_INSTALL_PACKAGES"}
    require(declared.isdisjoint(offline), "Release must preserve the offline permission contract")
    require(any(s in ("sdkVersion:'24'", "minSdkVersion:'24'") for s in lines)
            and "targetSdkVersion:'36'" in lines, "Unexpected min or target SDK")


def check_native(archive: zipfile.ZipFile, abis: dict[str, int]) -> None:
    names = archive.namelist()
    require(len(names) == len(set(names)), "Duplicate APK entries")
    found: dict[str, set[str]] = {}
    for name in names:
        if not name.startswith("lib/") or not name.endswith(".so"):
            continue
        parts = name.split("/")
        require(len(parts) == 3 and parts[1] in abis, "Unexpected native ABI")
        _, abi, lib = parts
        with archive.open(name) as stream:
            header = stream.read(20)
        require(len(header) == 20 and header[:6] == b"\x7fELF\x02\x01"
                and struct.unpack_from("<H", header, 18)[0] == abis[abi],
                f"Not the declared 64-bit architecture: {name}")
        found.setdefault(abi, set()).add(lib)
    require(set(found) == set(abis), "Missing required ABI")
    for abi, libs in found.items():
        require(LIBRARIES.issubset(libs), f"Missing shipping libraries for {abi}")
    require(len({frozenset(libs) for libs in found.values()}) == 1,
            "Native library inventories differ across shipping ABIs")


def check_legal(archive: zipfile.ZipFile, root: Path) -> None:
    for module, relative in (("app", "legal"), ("lib/libraw", "third_party/libraw")):
        source = root / module / "src/main/assets"
        files = [path for path in (source / relative).rglob("*") if path.is_file()]
        require(bool(files), f"Missing legal assets under {module}")
        for path in files:
            name = "assets/" + path.relative_to(source).as_posix()
            require(archive.read(name) == path.read_bytes(), f"Mismatched legal notice: {name}")


def check_apk(path: Path, aapt: Path, version: Version, abis: dict[str, int]) -> None:
    require(path.is_file() and not path.is_symlink() and 0 < path.stat().st_size <= APK_LIMIT,
            "Missing or oversized APK")
    badging = subprocess.check_output([aapt, "dump", "badging", path], text=True)
    check_badging(badging, version, APPLICATION_ID + ".speed" if abis == TEST_ABIS else APPLICATION_ID)
    with zipfile.ZipFile(path) as archive:
        check_native(archive, abis)
        check_legal(archive, ROOT)


def public_assets(tag: str) -> list[str]:
    require(STABLE.fullmatch(tag) is not None, "Expected vMAJOR.MINOR.PATCH")
    prefix = "Argentroom-" + tag
    return sorted([prefix + suffix for suffix in (
        ".apk", "-libraw-source-relink.zip", "-app.spdx.json", "-libraw.spdx.json",
    )])


def check_distribution(directory: Path, tag: str) -> None:
    required = public_assets(tag)
    paths = list(directory.iterdir())
    require(sorted(p.name for p in paths) == sorted(required + ["SHA256SUMS.txt"]),
            "Missing or unexpected release asset")
    require(all(p.is_file() and not p.is_symlink() and p.stat().st_size > 0 for p in paths),
            "Expected non-empty regular release files")
    manifest = ""
    for name in required:
        with (directory / name).open("rb") as stream:
            sha256 = hashlib.file_digest(stream, "sha256").hexdigest()
        manifest += f"{sha256}  {name}\n"
    require((directory / "SHA256SUMS.txt").read_bytes() == manifest.encode(),
            "Release checksums or names disagree")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--tag")
    parser.add_argument("--aapt", type=Path)
    parser.add_argument("--apk", type=Path)
    parser.add_argument("--optimized", action="store_true", help="Test-only ARM64 APK")
    parser.add_argument("--certificate")
    parser.add_argument("--public-dir", type=Path)
    args = parser.parse_args()
    try:
        version = read_version((ROOT / "app/build.gradle.kts").read_text(encoding="utf-8"), args.tag)
        if args.certificate is not None:
            check_certificate(args.certificate)
        if args.public_dir is not None:
            require(not args.optimized, "Test builds must never be published")
            check_distribution(args.public_dir, version.tag)
            require(args.apk == args.public_dir / f"Argentroom-{version.tag}.apk",
                    "Publication must verify the canonical APK in the asset set")
        if args.apk is not None:
            require(args.aapt is not None, "Provide Android aapt2 with --apk")
            check_apk(args.apk, args.aapt, version, TEST_ABIS if args.optimized else RELEASE_ABIS)
    except (ValueError, KeyError, OSError, zipfile.BadZipFile, subprocess.CalledProcessError) as exc:
        print(f"Argentroom candidate: {exc}", file=sys.stderr)
        return 1
    print(f"Argentroom identity OK: {version.tag} / {version.code}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
