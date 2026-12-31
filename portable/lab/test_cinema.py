# SPDX-License-Identifier: GPL-3.0-only
"""Timing selection, exposure curves, anchor tests and redistribution controls."""
from product_checkout import PRODUCT_ROOT
from bisect import bisect_right
import hashlib
from pathlib import Path
import re
import sys
import unittest
import tempfile

sys.path.insert(0, str((PRODUCT_ROOT / 'tools' / 'lab')))
import build_profiles as lab
import cinema
from sensitometry import ASSETS, ROOT


def interp(x, axis, curve):
    j = bisect_right(axis, x)
    if not 0 < j < len(axis):
        raise ValueError("No extrapolation")
    t = (x - axis[j - 1]) / (axis[j] - axis[j - 1])
    return curve[j - 1] * (1 - t) + curve[j] * t


def installed(stock, t):
    leaf = cinema.asset_id(stock, t)
    return lab.read(ASSETS / ("profiles" if leaf == stock else "processes") / (leaf + ".json"))


def control(stock, t):
    d = installed(stock, t)["data"]
    axis = d["log_exposure"]
    density = [row[0] for row in d["density_curves"]]
    # 2302 pp. 2 and 4: Dmin + 0.95 to +0.50 log E. Here we have the
    # *model*'s silver densities, not Status A lab densitometer readings.
    # For acquisition stocks use a diagnostic slope centred about log E = 0,
    # NOT an attempt to match a particular manufacturer's gamma definition.
    x = interp(.95, density, axis) if stock == cinema.PRINT else -.25
    return (interp(x + .5, axis, density) - interp(x, axis, density)) / .5


class CinemaTest(unittest.TestCase):
    def test_wrong_source_directory_identifies_the_data_revision_without_writing(self):
        with tempfile.TemporaryDirectory() as path:
            root = Path(path)
            with self.assertRaisesRegex(ValueError, "kodak_doublex.json.*" + cinema.COMMIT):
                cinema.convert(root)
            self.assertEqual([], list(root.iterdir()))

    def test_sources_and_attribution(self):
        self.assertEqual(hashlib.sha256(cinema.FILE.read_bytes().replace(b"\r\n", b"\n")).hexdigest(),
                         "93dc00fb62dd251d0df6309d36aff9c3ca620a36050ffa2855a1ef0f9f26a102")
        compact = lab.read(cinema.FILE)
        self.assertEqual(compact["attribution"], cinema.CREDIT)
        for key, (profile, _, times) in cinema.INPUTS.items():
            for t in times:
                data = installed(key, t)
                m = data["metadata"]
                self.assertEqual(m["source_profile"], profile)
                self.assertEqual(m["development_seconds"], t)
                self.assertEqual(m["film_lab"]["grade"], "B")
                self.assertIn(cinema.ORIGIN, m["license"])
                self.assertIn("CC BY-SA 4.0", m["license"])
                self.assertIn("Andrea Volpato", m["copyright"])
                self.assertEqual(m["modifications"], cinema.CREDIT)
                for n, value in compact["families"][key]["metadata"].items():
                    self.assertEqual(value, m[n])

    def test_native_asset_set(self):
        variants = {cinema.asset_id(s, t) for s, (_, _, times) in cinema.INPUTS.items()
                    for t in times if t != cinema.default(s)}
        self.assertEqual(len(variants), 8)
        self.assertEqual(variants, {f.stem for f in (ASSETS / "processes").glob("*.json")})
        native = (ROOT / "engine/spektra-core/src/main/cpp/spektra.cpp").read_text(encoding="utf-8")
        self.assertEqual(variants, set(re.findall(r'id == "(lab_\w+_\d+s)"', native)))
        for key, (_, _, times) in cinema.INPUTS.items():
            self.assertEqual(cinema.asset_id(key, cinema.default(key)), key)
            for t in times:
                data = installed(key, t)
                self.assertEqual(data["info"]["stock"], key)
            for bad in (0, 241, -600, 999999):
                with self.assertRaises(ValueError):
                    cinema.build(key, "invalid", bad)

    def test_layers_are_a_single_neutral_emulsion_not_three_silver_images(self):
        families = lab.read(cinema.FILE)["families"]
        for key, (_, _, times) in cinema.INPUTS.items():
            fog = set()
            family = families[key]
            for i, t in enumerate(times):
                d = installed(key, t)["data"]
                fit = family["fits"][i]
                for k in cinema.CDFS:
                    self.assertEqual(d["density_curves_model"][k], cinema.canonical([fit[k]] * 3))
                base = d["base_density"]
                self.assertEqual(base, [cinema.canonical(fit["base"])] * 81)
                fog.add(base[0])
                self.assertEqual(d["log_sensitivity"], cinema.canonical([[v] * 3 for v in family["log_sensitivity"]]))
                for row in d["channel_density"]:
                    self.assertAlmostEqual(sum(row), 1., delta=2e-9)
                for j, (curve, row) in enumerate(zip(d["density_curves"], d["density_curves_layers"])):
                    expected = cinema.layers(family, i, cinema.AXIS[j])
                    for k in range(3):
                        self.assertAlmostEqual(sum(expected), curve[k], delta=6e-9)
                        self.assertAlmostEqual(sum(layer[k] for layer in row), curve[k], delta=2e-8)
            self.assertEqual(len(fog), len(times))

    def test_later_development_builds_contrast_separately(self):
        for key in (cinema.NEGATIVE, cinema.PRINT):
            slopes = [control(key, t) for t in cinema.INPUTS[key][2]]
            self.assertTrue(all(0 < a < b for a, b in zip(slopes, slopes[1:])), slopes)
        self.assertLess(control(cinema.REVERSAL, 60), -1)
        self.assertAlmostEqual(control(cinema.PRINT, 300), 2.51024, places=4)
        self.assertEqual(installed(cinema.NEGATIVE, 390)["info"]["target_print"], cinema.PRINT)
        self.assertEqual(installed(cinema.PRINT, 300)["info"]["reference_illuminant"], "TH-KG3")


if __name__ == "__main__":
    unittest.main()
