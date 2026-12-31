# SPDX-License-Identifier: GPL-3.0-only
"""Memory ZIPs below are layout witnesses, not installable or signed apps."""
from product_checkout import PRODUCT_ROOT
import ast
import contextlib
import hashlib
import io
import json
from pathlib import Path
import struct
import tempfile
import unittest
import warnings
import zipfile

import arm64_preflight as check


def elf(**fields):
    # ELF64 and program-table offsets fixed here rather than reusing the parser.
    spec = dict(machine=183, bits=2, endian=1, kind=3, table=64, stride=56, rows=1,
                ptype=1, flags=5, pos=0, va=0, disk=120, memory=120, align=16384)
    spec.update(fields)
    h = struct.pack("<16sHHIQQQIHHHHHH", b"\x7fELF" + bytes([spec["bits"], spec["endian"], 1]),
                    spec["kind"], spec["machine"], 1, 0, spec["table"], 0, 0,
                    64, spec["stride"], spec["rows"], 0, 0, 0)
    segment = struct.pack("<II6Q", spec["ptype"], spec["flags"], spec["pos"], spec["va"],
                          0, spec["disk"], spec["memory"], spec["align"])
    return h + segment


def fixture(replace=None, omit="", duplicate="", step=16384, compress=False):
    payload = {"AndroidManifest.xml": b"manifest", "classes.dex": b"dex"}
    for library in ("libspektra.so", "libsfraw.so", "libsfpng.so", "libsftiff.so", "libc++_shared.so"):
        payload["lib/arm64-v8a/" + library] = elf()
    payload.update(replace or {})
    if omit:
        del payload[omit]
    out = io.BytesIO()
    with warnings.catch_warnings(), zipfile.ZipFile(out, "w") as apk:
        if duplicate:
            warnings.filterwarnings("ignore", "Duplicate name:")
        for name in list(payload) + ([duplicate] if duplicate else []):
            info = zipfile.ZipInfo(name)
            native = name.startswith("lib/")
            if not native or compress:
                info.compress_type = zipfile.ZIP_DEFLATED
            else:
                pad = -(out.tell() + 30 + len(name)) % step
                if pad:
                    if pad < 4:
                        pad += step
                    info.extra = struct.pack("<HH", 0xBEEF, pad - 4) + bytes(pad - 4)
            apk.writestr(info, payload[name])
    return out.getvalue()


class ArmPreflightTest(unittest.TestCase):
    def test_layout_only_reports_offsets_hash_and_unverified_gates(self):
        data = fixture()
        sha = hashlib.sha256(data).hexdigest()
        info = check.inspect(io.BytesIO(data), sha.upper())
        self.assertEqual(info["abi"], "arm64-v8a")
        self.assertEqual(info["sha256"], sha)
        self.assertEqual(info["bytes"], len(data))
        self.assertEqual(len(info["libraries"]), 5)
        self.assertIn("signature", info["unchecked"])
        self.assertIn("real ARM64 JNI", info["unchecked"])
        for entry in info["libraries"].values():
            self.assertEqual(entry["offset"] % 16384, 0)
            self.assertEqual(entry["minimum_alignment"], 16384)
            self.assertEqual(entry["sha256"], hashlib.sha256(elf()).hexdigest())

    def test_realistic_nonzero_segment_offset_and_larger_alignment(self):
        data = elf(pos=8, disk=112, va=65544, align=65536)
        self.assertEqual(check.check_elf(data)["minimum_alignment"], 65536)

    def test_truncated_or_wrong_architecture(self):
        for data in (b"", elf()[:99], elf(bits=1), elf(machine=62), elf(endian=2), elf(kind=2),
                     elf(rows=0), elf(rows=4000), elf(stride=55), elf(table=0), elf(table=65)):
            with self.subTest(header=data[:20]), self.assertRaises(ValueError):
                check.check_elf(data)

    def test_invalid_segments(self):
        for fields in [dict(ptype=2), dict(align=4096), dict(align=32767), dict(va=4),
                       dict(disk=121, memory=121), dict(disk=0), dict(memory=112), dict(flags=4),
                       dict(memory=(1 << 64) - 1, va=16384)]:
            with self.subTest(fields=fields), self.assertRaises(ValueError):
                check.check_elf(elf(**fields))

    def test_checks_every_load_even_after_an_executable_segment(self):
        first = elf(rows=2)
        extra = elf(align=4096)[64:]
        with self.assertRaisesRegex(ValueError, "alignment"):
            check.check_elf(first + extra)

    def test_requires_uncompressed_and_actually_aligned_bytes(self):
        for data in (fixture(step=4096), fixture(compress=True)):
            with self.assertRaisesRegex(ValueError, "16 KiB"):
                check.inspect(io.BytesIO(data))

    def test_inventory_missing_repeated_or_mislabelled(self):
        first = "lib/arm64-v8a/libspektra.so"
        for params in (dict(omit=first), dict(omit="classes.dex"), dict(duplicate=first),
                       dict(replace={first: elf(machine=62)}), dict(replace={"lib/x86_64/libx.so": elf(machine=62)}),
                       dict(replace={"assets/libx.so": elf()}), dict(replace={"lib/arm64-v8a/extra/libx.so": elf()}),
                       dict(replace={"assets/../manifest": b"bad"})):
            with self.subTest(names=list(params)), self.assertRaises(ValueError):
                check.inspect(io.BytesIO(fixture(**params)))

    def test_crc_local_header_swaps_and_digest(self):
        data = fixture()
        with self.assertRaisesRegex(ValueError, "SHA-256"):
            check.inspect(io.BytesIO(data), "0" * 64)
        for pos in (8, 16384 + 108):
            damaged = bytearray(data)
            damaged[pos] ^= 1
            with self.assertRaises((ValueError, zipfile.BadZipFile)):
                check.inspect(io.BytesIO(damaged))

    def test_required_libraries_follow_the_existing_optimized_gate(self):
        path = (PRODUCT_ROOT / 'tools') / "release" / "check_candidate.py"
        # Inspect constants only. The publishing helper is never executed here.
        values = {n.targets[0].id: ast.literal_eval(n.value)
                  for n in ast.parse(path.read_text(encoding="utf-8")).body
                  if isinstance(n, ast.Assign) and isinstance(n.targets[0], ast.Name)
                  and n.targets[0].id in {"LIBRARIES", "TEST_ABIS"}}
        self.assertEqual(check.REQUIRED, values["LIBRARIES"])
        self.assertEqual({check.ABI: check.MACHINE}, values["TEST_ABIS"])

    def test_truncated_archive_and_unknown_layout_fail_closed(self):
        data = fixture()
        for bad in (b"", data[:-1], data + b"not an APK end"):
            with self.assertRaises(ValueError):
                check.inspect(io.BytesIO(bad))

    def test_cli_never_changes_the_input_or_emits_an_apk(self):
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / "layout.apk"
            before = fixture()
            path.write_bytes(before)
            with contextlib.redirect_stdout(io.StringIO()) as out:
                self.assertEqual(check.main(["--apk", str(path)]), 0)
            self.assertEqual(json.loads(out.getvalue())["abi"], "arm64-v8a")
            with contextlib.redirect_stderr(io.StringIO()):
                self.assertEqual(check.main(["--apk", str(path), "--expected-sha256", "invalid"]), 1)
                self.assertEqual(check.main(["--apk", folder]), 1)
            self.assertEqual(path.read_bytes(), before)
            self.assertEqual(list(Path(folder).iterdir()), [path])


if __name__ == "__main__":
    unittest.main()
