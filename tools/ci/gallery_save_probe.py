#!/usr/bin/env python3
"""First-save regression, on an empty disposable API 35 emulator only. No installs or libraries."""
# SPDX-License-Identifier: GPL-3.0-only
from __future__ import annotations

import argparse
import base64
import binascii
import hashlib
import json
import os
from pathlib import Path
import re
import secrets
import shlex
import struct
import subprocess
import tempfile
import time
import zlib

APP = "com.argentroom.app"
GATE = APP + ".test"
CERT = "9e872928865be610c16c5eae357ef37d167074bb368882df122ebb6c487592e4"
TABLE = "content://media/external_primary/images/media"
W, H = 1280, 768
SHADES = (32, 89, 157, 223)


def require(condition, message):
    if not condition:
        raise ValueError(message)


def fixture():
    """Asymmetric, orientation-free RGB test chart. Android does the final JPEG decode."""
    def chunk(tag, payload):
        return (struct.pack(">I", len(payload)) + tag + payload
                + struct.pack(">I", binascii.crc32(tag + payload) & 0xffffffff))
    halves = [bytes([v]) * (3 * W // 2) for v in SHADES]
    rows = b"".join((b"\x00" + halves[2 * side] + halves[2 * side + 1]) * (H // 2)
                    for side in range(2))
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", W, H, 8, 2, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(rows, 9)) + chunk(b"IEND", b""))


def digest(path):
    with open(path, "rb") as f:
        return hashlib.file_digest(f, "sha256").hexdigest()


def call(argv, timeout=30):
    return subprocess.run(argv, check=True, stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=timeout).stdout


def validate_guest(serial, qemu, sdk):
    require(re.fullmatch(r"emulator-[0-9]+", serial) and qemu.strip() == "1" and sdk.strip() == "35",
            "Refusing personal devices: use a clean, directly connected API 35 Android Emulator")


def only_rows(output):
    """Fail closed on query/transport errors, alternate user/profile, unexpected columns or null cursor."""
    if output.strip() == "No result found.":
        return []
    result = []
    for line in output.strip().splitlines():
        m = re.fullmatch(r"Row:\s*[0-9]+\s+_id=([0-9]+)", line.strip())
        require(m is not None and m[1] not in result, "Invalid or duplicate MediaStore row: " + line[:100])
        result.append(m[1])
    require(result, "MediaStore returned no verifiable response")
    return result


def official(path, apksigner):
    certs = call([str(apksigner), "verify", "--print-certs", str(path)], 90).decode().splitlines()
    signers = [line.partition(": ")[2].lower() for line in certs
               if re.match(r"^Signer #[0-9]+ certificate SHA-256 digest: ", line)]
    require(signers == [CERT], "Not an officially signed Argentroom artifact")


def check_result(transcript):
    require(len(re.findall(r"(?m)^GALLERY_SAVE_USER_JOURNEY: PASS[ \t]*$", transcript)) == 1 and
            re.findall(r"(?m)^INSTRUMENTATION_CODE: (-?\d+)[ \t]*$", transcript) == ["-1"] and
            ": FAIL" not in transcript and "INSTRUMENTATION_FAILED" not in transcript,
            "No verified gallery journey; see instrumentation transcript")
    steps = re.findall(r"(?m)^(?:INSTRUMENTATION_RESULT: stream=)?GALLERY_SAVE: \[([^\r\n]+)\][ \t]*$",
                       transcript)
    require(len(steps) == 1, "Missing or ambiguous real user-journey attestation")
    steps = steps[0].split(", ")
    required = ("Library: Add photos", "single-photo action", "unique system-picker thumbnail",
                "system picker used one touch on the verified thumbnail", "visible Composition panel",
                "Rotate 90°", "first Save", "new export sheet with render controls",
                "opened export file format menu", "selected JPEG in the export form",
                "verified JPEG on the original export sheet", "single export confirmation",
                "decoded completed app-owned MediaStore JPEG")
    recorded_required = [step for step in steps if step in required]
    require(recorded_required == list(required) and steps[-1] == required[-1],
            "Missing, repeated or out-of-order actual gallery actions")
    lesson = [i for i, step in enumerate(steps) if step.startswith("Android full-screen help acknowledged (")]
    stable = [i for i, step in enumerate(steps) if step == "editor focus stabilized after Android full-screen help"]
    picker_touch = steps.index("system picker used one touch on the verified thumbnail")
    before_edit = steps.index("Rotate 90°")
    require((not lesson and not stable) or (len(lesson) == len(stable) == 1
            and re.fullmatch(r"Android full-screen help acknowledged \((?:android|com\.android\.systemui)"
                             r"/(?:lesson IDs|window title \+ lesson IDs)\)", steps[lesson[0]])
            and picker_touch < lesson[0] < stable[0] < before_edit),
            "Missing or misplaced editor focus stability after the Android full-screen lesson")
    touches = re.findall(r"(?m)^GALLERY_SAVE_EDITOR_TOUCHES: \[([^\r\n]*)\][ \t]*$", transcript)
    require(touches == ["ar_composition_rotate, ar_editor_export"],
            "Missing, repeated, or out-of-order physical editor taps")
    pixels = re.findall(rf"(?m)^GALLERY_SAVE_PIXELS: {H}x{W} TL,TR,BL,BR=\[(\d{{1,3}}), (\d{{1,3}}), (\d{{1,3}}), (\d{{1,3}})\][ \t]*$",
                        transcript)
    require(len(pixels) == 1, "Missing or ambiguous baked clockwise JPEG pixel evidence")
    tl, tr, bl, br = map(int, pixels[0])
    require(max(tl, tr, bl, br) <= 255 and tr + 3 < br and br + 3 < tl and tl + 3 < bl,
            "Unexpected quadrant luminances in the exported JPEG")
    stages = re.findall(r"(?m)^GALLERY_SAVE_STAGES_OBSERVED: (\S[^\r\n]*)$", transcript)
    require(len(stages) == 1, "Missing or ambiguous on-screen export stage witness")
    rows = re.findall(r"(?m)^GALLERY_SAVE_ROW: ([0-9]+)[ \t]*$", transcript)
    require(len(rows) == 1, "Missing or ambiguous verified result ID")
    return rows[0]


def read_jpeg_witness(transcript):
    parts = re.findall(
        rf"(?m)^INSTRUMENTATION_STATUS: gallery_output_verified=row=([0-9]+) JPEG {H}x{W} "
        r"TL,TR,BL,BR=\[(\d{1,3}), (\d{1,3}), (\d{1,3}), (\d{1,3})\][ \t]*$", transcript)
    if len(parts) != 1:
        return None
    row, *values = parts[0]
    tl, tr, bl, br = map(int, values)
    if not (max(tl, tr, bl, br) <= 255 and tr + 3 < br and br + 3 < tl and tl + 3 < bl):
        return None
    return row, [tl, tr, bl, br]


def durable_diagnostics(transcript, rows, original_bytes, expected, source_where, source_id):
    # Test-only synthetic artifact. This cannot replace a failed UI gate or
    # produce a gallery-save-report.json PASS marker.
    durable = {"scope": "diagnostic-only; gallery acceptance did not pass",
               "syntheticJpegValidated": False, "sourceRowRetained": None,
               "sourceBytesUnchanged": None, "onlyFixtureAndVerifiedJpeg": None}
    try:
        durable["sourceRowRetained"] = rows(source_where) == [source_id]
    except (ValueError, subprocess.SubprocessError, OSError):
        pass
    try:
        durable["sourceBytesUnchanged"] = original_bytes() == expected
        if durable["sourceBytesUnchanged"]:
            durable["sourceSha256Unchanged"] = hashlib.sha256(expected).hexdigest()
    except (ValueError, subprocess.SubprocessError, OSError):
        pass
    witness = read_jpeg_witness(transcript)
    if witness is not None and witness[0] != source_id:
        row, quadrants = witness
        try:
            owned = rows(f"_id={row} AND owner_package_name='{APP}' AND is_pending=0 AND "
                         "relative_path IN ('Pictures/Argentroom/', 'Pictures/Argentroom') AND mime_type='image/jpeg'")
            durable["syntheticJpegValidated"] = owned == [row]
            durable["onlyFixtureAndVerifiedJpeg"] = set(rows(None)) == {source_id, row}
            if durable["syntheticJpegValidated"]:
                durable.update({"jpegMagic": "ffd8ff", "width": H, "height": W,
                                "clockwiseQuadrantLuma": quadrants})
        except (ValueError, subprocess.SubprocessError, OSError):
            pass
    return durable


def read_gallery_diagnostics(rows, source_id):
    # This is read-only and called on the disposable guest iff the real journey
    # failed. Never include display names, paths, row IDs, or command stderr in
    # the artifact, and never turn diagnostic counts into a pass.
    owner = f"owner_package_name='{APP}'"
    destination = "relative_path IN ('Pictures/Argentroom/', 'Pictures/Argentroom')"
    post_import = f"_id<>{source_id} AND is_pending=0"
    queries = {
        "new_public_images": post_import,
        "new_app_owned": f"{post_import} AND {owner}",
        "new_app_owned_export_jpeg": f"{post_import} AND {owner} AND {destination} AND mime_type='image/jpeg'",
        "new_app_owned_export_png": f"{post_import} AND {owner} AND {destination} AND mime_type='image/png'",
    }
    result = {}
    for key, predicate in queries.items():
        try:
            result[key] = len(rows(predicate))
        except (ValueError, subprocess.SubprocessError, OSError):
            result[key] = "unavailable"
    return result


def filter_modal_capture(raw, allowed):
    tag = "INSTRUMENTATION_STATUS: gallery_failure_modal_png="
    payloads, lines = [], []
    for line in raw.splitlines():
        if line.startswith(tag):
            payloads.append(line.removeprefix(tag))
        else:
            lines.append(line)
    cleaned = "\n".join(lines)
    # Never retain the raw encoding, and never accept an image unless this is
    # the explicit synthetic-emulator observation run.
    if not allowed or len(payloads) != 1 or len(payloads[0]) > 131072:
        return cleaned, None
    try:
        png = base64.b64decode(payloads[0], validate=True)
    except ValueError:
        return cleaned, None
    if (len(png) < 46 or len(png) > 96 * 1024
            or not png.startswith(b"\x89PNG\r\n\x1a\n\x00\x00\x00\x0dIHDR")
            or not png.endswith(b"\x00\x00\x00\x00IEND\xaeB`\x82")):
        return cleaned, None
    w, h = struct.unpack(">II", png[16:24])
    if not (120 <= w <= 1120 and 100 <= h <= 850):
        return cleaned, None
    return cleaned, png


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--apk", type=Path, required=True)
    p.add_argument("--gate-apk", type=Path, required=True)
    p.add_argument("--apksigner", type=Path, required=True)
    p.add_argument("--serial", default=os.environ.get("ANDROID_SERIAL"))
    p.add_argument("--evidence", type=Path, required=True)
    p.add_argument("--capture-synthetic-modal", action="store_true",
                   help="only for a blank disposable diagnostic guest; save a bounded system-dialog crop on failure")
    args = p.parse_args()
    serial = args.serial or call(["adb", "get-serialno"]).decode().strip()
    require(re.fullmatch(r"emulator-[0-9]+", serial), "Not a directly connected emulator")
    def adb(*xs, timeout=30):
        return call(["adb", "-s", serial, *map(str, xs)], timeout)
    def shell(*xs, timeout=30):
        return adb("shell", shlex.join(list(map(str, xs))), timeout=timeout).decode().strip()
    def rows(where=None, timeout=30):
        extra = ("--where", where) if where else ()
        return only_rows(shell("content", "query", "--uri", TABLE, "--projection", "_id", *extra,
                               timeout=timeout))
    validate_guest(serial, shell("getprop", "ro.boot.qemu") or shell("getprop", "ro.kernel.qemu"),
                   shell("getprop", "ro.build.version.sdk"))
    require(not rows(), "Nonempty public image collection: refusing to select, inspect or delete unrelated images")
    props = shell("dumpsys", "package", APP)
    require(re.search(r"(?m)^\s*primaryCpuAbi=arm64-v8a\s*$", props), "App not running as ARM64")
    picker_resolution = shell("cmd", "package", "resolve-activity", "--brief", "-a",
                              "android.provider.action.PICK_IMAGES", "-t", "image/*")
    picker = picker_resolution.splitlines()[-1].split("/")[0]
    require(re.fullmatch(r"[A-Za-z][\w.]*", picker) and picker not in (APP, "android") and
            "package:" + picker in shell("pm", "list", "packages", "-s", picker).splitlines(),
            "No unique system photo-picker package on the test guest")
    args.evidence.mkdir(parents=True, exist_ok=True)
    marker = args.evidence / "gallery-save-report.json"
    transcript = args.evidence / "gallery-save-instrumentation.txt"
    require(not marker.exists() and not transcript.exists(), "Use a fresh evidence directory for each run")

    with tempfile.TemporaryDirectory(prefix="argentroom-gallery-") as t:
        tmp = Path(t)
        hashes = {}
        for package, candidate in ((APP, args.apk), (GATE, args.gate_apk)):
            official(candidate, args.apksigner)
            paths = shell("pm", "path", package).splitlines()
            require(len(paths) == 1 and paths[0].startswith("package:/") and paths[0].endswith("/base.apk"),
                    "Expected one installed base APK for " + package)
            pulled = tmp / (package + ".apk")
            adb("pull", paths[0][8:], pulled, timeout=120)
            hashes[package] = digest(pulled)
            require(hashes[package] == digest(candidate), package + ": installed bytes differ from candidate")

        name = "ArgentroomGalleryQA-" + secrets.token_hex(8) + ".png"
        path = "/sdcard/Pictures/" + name
        where = "_display_name='" + name + "' AND relative_path='Pictures/'"
        chart = tmp / name
        chart.write_bytes(fixture())
        adb("push", chart, path)
        shell("am", "broadcast", "-a", "android.intent.action.MEDIA_SCANNER_SCAN_FILE", "-d", "file://" + path)
        end = time.monotonic() + 45
        while not rows(where) and time.monotonic() < end:
            time.sleep(.4)
        source_ids = rows(where)
        require(len(source_ids) == 1 and rows() == source_ids, "Did not find exactly the one seeded test image")
        source_id = source_ids[0]
        # ADB/MediaScanner, not the app under test, supplies the public original.
        require(not rows("_id=" + source_id + " AND owner_package_name='" + APP + "'"),
                "The test original must not be owned by Argentroom")
        capture_args = ("-e", "gallery_capture_synthetic_modal", "true") if args.capture_synthetic_modal else ()
        raw = shell("am", "instrument", "-w", "-r", "-e", "gallery_save_picker_package", picker,
                    *capture_args, GATE + "/" + APP + ".ReleaseCandidateSmokeInstrumentation", timeout=430)
        raw, modal = filter_modal_capture(raw, args.capture_synthetic_modal)
        transcript.write_text(raw + "\n", encoding="utf-8")
        try:
            restored_id = check_result(raw)
        except ValueError:
            if modal is not None:
                (args.evidence / "synthetic-blocking-system-dialog.png").write_bytes(modal)
            summary = read_gallery_diagnostics(lambda predicate: rows(predicate, timeout=6), source_id)
            (args.evidence / "gallery-counts-on-failure.json").write_text(
                json.dumps(summary, indent=2) + "\n", encoding="utf-8")
            durable = durable_diagnostics(raw, lambda predicate: rows(predicate, timeout=6),
                                          lambda: adb("exec-out", "cat", path, timeout=8),
                                          chart.read_bytes(), where, source_id)
            (args.evidence / "gallery-durable-output-on-failure.json").write_text(
                json.dumps(durable, indent=2) + "\n", encoding="utf-8")
            raise
        require(restored_id != source_id and rows(where) == [source_id] and
                set(rows()) == {source_id, restored_id}, "Fixture replaced or duplicate public output")
        stage_line = re.search(r"(?m)^GALLERY_SAVE_STAGES_OBSERVED: (.+)$", raw)
        require(stage_line is not None, "No actual on-screen phase evidence")
        original_again = adb("exec-out", "cat", path)
        require(original_again == chart.read_bytes(), "Editing changed the original bytes")
        evidence = {
            "result": "PASS", "scope": "official signed APK on disposable API 35 emulator, not a phone",
            "systemPickerPackage": picker, "arm64NativeBridge": shell("getprop", "ro.dalvik.vm.native.bridge"),
            "installedSha256": hashes, "signingCertSha256": CERT, "sourceSha256Unchanged": digest(chart),
            "sourceWidth": W, "sourceHeight": H, "resultWidth": H, "resultHeight": W,
            "observedStageLabels": stage_line[1].split(" | "),
            "pubRowCountBefore": 1, "pubRowCountAfter": 2,
        }
        marker.write_text(json.dumps(evidence, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
        print(json.dumps(evidence, ensure_ascii=False))
        # No rm, pm clear or content delete: caller discards the disposable AVD.
        # The default signed gates remain independent and must still run.


if __name__ == "__main__":
    main()
