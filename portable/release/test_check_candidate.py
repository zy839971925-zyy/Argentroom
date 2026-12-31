"""Offline release identity tests. No signing keys or Android SDK required."""

import hashlib
import io
from pathlib import Path
import struct
import tempfile
import unittest
import zipfile

from tools.release import check_candidate as checks

SOURCE = """
    applicationId = "com.argentroom.app"
    versionCode = 24
    versionName = "1.3.0"
"""
TAG = "v1.3.0"
BADGING = """package: name='com.argentroom.app' versionCode='24' versionName='1.3.0'
minSdkVersion:'24'
targetSdkVersion:'36'
"""


def native_payload(abis, *, omit=None, architecture=None):
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as archive:
        for abi, actual in abis.items():
            for name in checks.LIBRARIES:
                if name == omit:
                    continue
                data = b"\x7fELF\x02\x01" + bytes(12) + struct.pack("<H", architecture or actual)
                archive.writestr(f"lib/{abi}/{name}", data)
    return zipfile.ZipFile(buf)


class CandidateTest(unittest.TestCase):
    def test_source_requires_stable_tag_and_upgrade(self):
        self.assertEqual(checks.Version(TAG, 24), checks.read_version(SOURCE, TAG))
        for src, tag in (
            (SOURCE.replace("24", "23"), TAG),
            (SOURCE.replace("1.3.0", "1.2.0"), "v1.2.0"),
            (SOURCE.replace("1.3.0", "1.1.99"), "v1.1.99"),
            (SOURCE.replace("24", "25"), TAG),
            (SOURCE.replace("1.3.0", "1.3.0-rc1"), None),
            (SOURCE.replace("argentroom.app", "example.app"), TAG),
            (SOURCE, "v1.4.0"),
            (SOURCE + SOURCE, TAG),
        ):
            with self.subTest(tag=tag, src=src), self.assertRaises(ValueError):
                checks.read_version(src, tag)

    def test_compiled_package_version_and_sdk_match_source(self):
        version = checks.read_version(SOURCE, TAG)
        checks.check_badging(BADGING, version)
        for other in (
            BADGING.replace("argentroom.app", "argentroom.app.test"),
            BADGING.replace("versionCode='24'", "versionCode='23'"),
            BADGING.replace("1.3.0", "1.3.1"),
            BADGING.replace("36", "35"),
            BADGING + "application-debuggable\n",
        ):
            with self.subTest(other=other), self.assertRaises(ValueError):
                checks.check_badging(other, version)

    def test_offline_manifest_survives_package_merging(self):
        version = checks.read_version(SOURCE, TAG)
        checks.check_badging(BADGING + "uses-permission: name='android.permission.CAMERA'\n", version)
        for permission in ("INTERNET", "ACCESS_NETWORK_STATE", "REQUEST_INSTALL_PACKAGES"):
            for kind in ("uses-permission", "uses-permission-sdk-23"):
                with self.subTest(permission=permission, kind=kind), self.assertRaises(ValueError):
                    checks.check_badging(BADGING + f"{kind}: name='android.permission.{permission}'\n", version)

    def test_public_certificate_pin_not_just_any_valid_digest(self):
        value = checks.PUBLIC_CERT
        checks.check_certificate(":".join(value[i:i + 2] for i in range(0, 64, 2)).upper())
        for other in ("", "0" * 64, "11:22"):
            with self.assertRaises(ValueError):
                checks.check_certificate(other)

    def test_each_release_abi_needs_real_architecture_and_all_four_modules(self):
        with native_payload(checks.RELEASE_ABIS) as apk:
            checks.check_native(apk, checks.RELEASE_ABIS)
        # The previous dual-ABI or an x86-only build must not ship as v1.3.9.
        self.assertEqual(checks.RELEASE_ABIS, {"arm64-v8a": 183})
        for legacy in ({"arm64-v8a": 183, "x86_64": 62}, {"x86_64": 62}):
            with native_payload(legacy) as apk, self.assertRaises(ValueError):
                checks.check_native(apk, checks.RELEASE_ABIS)
        for apk in (
            native_payload(checks.RELEASE_ABIS, omit="libspektra.so"),
            native_payload(checks.RELEASE_ABIS, architecture=62),
            native_payload(dict(checks.RELEASE_ABIS, x86=3)),
        ):
            with apk, self.assertRaises(ValueError):
                checks.check_native(apk, checks.RELEASE_ABIS)

    def test_public_set_names_and_every_digest_are_exact(self):
        with tempfile.TemporaryDirectory() as tmp:
            directory = Path(tmp)
            names = checks.public_assets(TAG)
            self.assertIn("Argentroom-v1.3.0.apk", names)
            self.assertEqual(1, len([n for n in names if n.endswith(".apk")]))
            sums = ""
            for name in names:
                payload = ("fixture:" + name).encode()
                (directory / name).write_bytes(payload)
                sums += f"{hashlib.sha256(payload).hexdigest()}  {name}\n"
            (directory / "SHA256SUMS.txt").write_text(sums, encoding="utf-8")
            checks.check_distribution(directory, TAG)
            (directory / names[0]).write_bytes(b"changed")
            with self.assertRaises(ValueError):
                checks.check_distribution(directory, TAG)
            (directory / "instrumentation.apk").write_bytes(b"not-public")
            with self.assertRaisesRegex(ValueError, "unexpected"):
                checks.check_distribution(directory, TAG)
