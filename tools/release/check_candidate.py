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
RELEASE_ABIS = {"arm64-v8a": 183}  # ELF e_machine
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


UPDATE_PERMISSIONS = frozenset({
    "android.permission.INTERNET", "android.permission.ACCESS_NETWORK_STATE",
    "android.permission.REQUEST_INSTALL_PACKAGES",
})
# Published 1.3.9 ARM64 permission inventory. The official GitHub overlay
# may add only UPDATE_PERMISSIONS; the base SDK-capped storage grants stay capped.
BASE_PERMISSIONS = frozenset({
    *(f"android.permission.{permission}" for permission in (
        "FOREGROUND_SERVICE", "FOREGROUND_SERVICE_DATA_SYNC", "FOREGROUND_SERVICE_MEDIA_PROCESSING",
        "POST_NOTIFICATIONS", "WRITE_EXTERNAL_STORAGE", "ACCESS_MEDIA_LOCATION", "READ_MEDIA_IMAGES",
        "READ_MEDIA_VISUAL_USER_SELECTED", "READ_EXTERNAL_STORAGE", "CAMERA")),
    APPLICATION_ID + ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
})
UPDATE_MARKER = APPLICATION_ID + ".GITHUB_UPDATES"


def check_badging(badging: str, version: Version, update_channel: str = "offline") -> None:
    lines = badging.splitlines()
    packages = [line for line in lines if line.startswith("package: ")]
    require(len(packages) == 1, "Missing or ambiguous Android package")
    for key, value in (("name", APPLICATION_ID), ("versionName", version.tag[1:]),
                       ("versionCode", str(version.code))):
        require(re.findall(rf"(?:^|\s){key}='([^']*)'", packages[0]) == [value],
                f"Unexpected APK {key}")
    require(not any(s.startswith(("application-debuggable", "application-testOnly")) for s in lines),
            "Debuggable or test-only application")
    require(update_channel in ("offline", "github"), "Unknown update channel")
    permissions = [line for line in lines if line.startswith("uses-permission")]
    declared = {permission for line in permissions
                for permission in re.findall(r"\bname='([^']+)'", line)}
    if update_channel == "offline":
        require(declared.isdisjoint(UPDATE_PERMISSIONS), "Release must preserve the offline permission contract")
    else:
        # Require actual plain, unconditional uses-permission declarations;
        # duplicated, sdk-23-only, capped or differently typed grants are not equivalent.
        allowed = declared <= BASE_PERMISSIONS | UPDATE_PERMISSIONS
        require(allowed and UPDATE_PERMISSIONS <= declared,
                "GitHub update permissions differ from the approved original-plus-three set")
        for name in UPDATE_PERMISSIONS:
            matching = [line for line in permissions if f"name='{name}'" in line]
            require(matching == [f"uses-permission: name='{name}'"],
                    "Missing, duplicated or qualified GitHub update permission: " + name)
        for name, maximum in (("WRITE_EXTERNAL_STORAGE", 28), ("READ_EXTERNAL_STORAGE", 32)):
            full = "android.permission." + name
            if full in declared:
                require([s for s in permissions if f"name='{full}'" in s]
                        == [f"uses-permission: name='{full}' maxSdkVersion='{maximum}'"],
                        "GitHub updates must not widen legacy storage: " + name)
    require(any(s in ("sdkVersion:'24'", "minSdkVersion:'24'") for s in lines)
            and "targetSdkVersion:'36'" in lines, "Unexpected min or target SDK")


def check_shipping_permission_inventory(badging: str) -> None:
    """Unlike the link-only overlay fixture, complete app APKs include AndroidX's
    package-scoped signature permission. Detect lost base functionality as well as extra access."""
    declared = {n for line in badging.splitlines() if line.startswith("uses-permission")
                for n in re.findall(r"\bname='([^']+)'", line)}
    require(declared == BASE_PERMISSIONS | UPDATE_PERMISSIONS,
            "Official app permission inventory must equal published 1.3.9 plus three update permissions")


def check_channel_marker(xmltree: str, update_channel: str) -> None:
    """Inspect AndroidManifest.xml INSIDE the candidate. aapt2 badging flattens
    app/service meta-data; a marker in a service is not ApplicationInfo.metaData."""
    require(update_channel in ("offline", "github"), "Unknown update channel")
    nodes: list[tuple[tuple[str, ...], dict[str, str]]] = []
    stack: list[tuple[int, str]] = []
    current: dict[str, str] | None = None
    elements = re.compile(r"^( *)E: ([^ (]+)(?: \(line=[0-9]+\))?\s*$")
    attributes = re.compile(r"^ *A: http://schemas.android.com/apk/res/android:([A-Za-z0-9_]+)"
                            r"\(0x[0-9a-fA-F]+\)=(.*)$")
    for line in xmltree.splitlines():
        elem = elements.fullmatch(line)
        if elem:
            depth = len(elem[1])
            while stack and stack[-1][0] >= depth:
                stack.pop()
            stack.append((depth, elem[2]))
            current = {}
            nodes.append((tuple(n for _, n in stack), current))
            continue
        attr = attributes.fullmatch(line)
        if attr and current is not None:
            require(attr[1] not in current, "Duplicate binary manifest attribute: " + attr[1])
            # Values are compiled AAPT2 values; in particular, string "true"
            # and a resource reference are NOT an android:boolean true.
            current[attr[1]] = attr[2].partition(" (Raw: ")[0]
    require(sum(path == ("manifest",) for path, _ in nodes) == 1 and
            sum(path == ("manifest", "application") for path, _ in nodes) == 1,
            "No unambiguous compiled manifest/application")
    markers = [(path, a) for path, a in nodes if path[-1] == "meta-data"
               and a.get("name") == f'"{UPDATE_MARKER}"']
    if update_channel == "offline":
        require(not markers, "Offline build contains the GitHub update marker")
    else:
        require(len(markers) == 1 and markers[0][0] == ("manifest", "application", "meta-data") and
                markers[0][1].get("value") == "true" and "resource" not in markers[0][1],
                "GitHub update marker must be a unique application-level literal boolean true")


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


def check_apk(path: Path, aapt: Path, version: Version, abis: dict[str, int],
              update_channel: str = "offline") -> None:
    require(path.is_file() and not path.is_symlink() and 0 < path.stat().st_size <= APK_LIMIT,
            "Missing or oversized APK")
    badging = subprocess.check_output([aapt, "dump", "badging", path], text=True)
    check_badging(badging, version, update_channel)
    if update_channel == "github":
        check_shipping_permission_inventory(badging)
    manifest = subprocess.check_output([aapt, "dump", "xmltree", path, "--file", "AndroidManifest.xml"], text=True)
    check_channel_marker(manifest, update_channel)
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
    parser.add_argument("--update-channel", choices=("offline", "github"), default="offline",
                        help="Explicit expected distribution; local checks default to no networking or installer")
    parser.add_argument("--certificate")
    parser.add_argument("--public-dir", type=Path)
    args = parser.parse_args()
    try:
        version = read_version((ROOT / "app/build.gradle.kts").read_text(encoding="utf-8"), args.tag)
        if args.certificate is not None:
            check_certificate(args.certificate)
        require(args.update_channel == "offline" or not args.optimized,
                "Optimized test builds must preserve the offline channel")
        if args.public_dir is not None:
            require(args.update_channel == "github", "Public Github asset verification requires its explicit distribution")
            require(not args.optimized, "Test builds must never be published")
            check_distribution(args.public_dir, version.tag)
            require(args.apk == args.public_dir / f"Argentroom-{version.tag}.apk",
                    "Publication must verify the canonical APK in the asset set")
        if args.apk is not None:
            require(args.aapt is not None, "Provide Android aapt2 with --apk")
            check_apk(args.apk, args.aapt, version, TEST_ABIS if args.optimized else RELEASE_ABIS, args.update_channel)
    except (ValueError, KeyError, OSError, zipfile.BadZipFile, subprocess.CalledProcessError) as exc:
        print(f"Argentroom candidate: {exc}", file=sys.stderr)
        return 1
    print(f"Argentroom identity OK: {version.tag} / {version.code}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
