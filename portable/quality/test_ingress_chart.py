# SPDX-License-Identifier: GPL-3.0-only
from product_checkout import PRODUCT_ROOT
import base64
import io
from pathlib import Path
import re
import tempfile
import unittest

import numpy as np

import ingress_chart as chart

try:
    from PIL import Image, ImageCms
except ImportError:
    Image = ImageCms = None


class IngressChartTest(unittest.TestCase):
    def test_not_same_codes_and_not_same_colours(self):
        a, b, c = chart.tiles()
        self.assertTrue(np.array_equal(a, c))
        self.assertFalse(np.array_equal(a, b))
        p3 = chart.rgb_to_xyz("Display P3")
        srgb = chart.rgb_to_xyz("sRGB")
        projected = chart.linear(b) @ np.linalg.solve(srgb, p3).T
        self.assertLess(abs(projected[:18] - chart.linear(a[:18])).max(), .005)
        self.assertTrue((projected[18:, [0, 2]] < 0).all())
        self.assertTrue((projected[18:, 1] > 1).all())
        self.assertEqual(6, len(np.unique(b[18:], axis=0)))
        self.assertTrue((b[18:] > 0).all() and (b[18:] < 255).all())

    def test_bounds_are_checked_before_raster_allocation(self):
        tile = chart.tiles()[0]
        for side in (0, 1, 641, 32768):
            with self.assertRaises(ValueError):
                chart.png("sRGB", tile, side)
        for bad in (tile.astype(np.float32), tile[:5], tile.ravel()):
            with self.assertRaises(ValueError):
                chart.png("sRGB", bad, 8)

    @unittest.skipIf(ImageCms is None, "Pillow plus LittleCMS required")
    def test_phone_fixture_uses_the_same_chart_and_an_independent_icc_reader(self):
        p = (PRODUCT_ROOT /
             "qa/android/java/com/argentroom/app/BitmapInputProfileTest.kt")
        block = p.read_text().split("fun independentP3Chart", 1)[1].split("val bytes =", 1)[0]
        payload = base64.b64decode("".join(re.findall(r'"([A-Za-z0-9+/=]+)"', block)), validate=True)
        chart.verify(payload, "Display P3", chart.tiles()[1], 8)
        # Compression bytes may differ between zlib releases; profile and
        # every pixel must agree, not just the sampled centres.
        generated = chart.png("Display P3", chart.tiles()[1], 8)
        with Image.open(io.BytesIO(payload)) as x, Image.open(io.BytesIO(generated)) as y:
            self.assertEqual(x.info["icc_profile"], y.info["icc_profile"])
            self.assertEqual(x.tobytes(), y.tobytes())

    @unittest.skipIf(ImageCms is None, "Pillow plus LittleCMS required")
    def test_chart_builder_checks_profiles_and_does_not_overwrite(self):
        with tempfile.TemporaryDirectory() as root:
            target = Path(root) / "new"
            manifest = chart.build(target, 8)
            self.assertEqual(set(chart.NAMES), set(manifest["sha256"]))
            self.assertLessEqual(manifest["control_srgb_peak_codes"], 2)
            self.assertGreater(manifest["same_codes_peak"], 10)
            with self.assertRaises(FileExistsError):
                chart.build(target, 8)


if __name__ == "__main__":
    unittest.main()
