# SPDX-License-Identifier: GPL-3.0-only
"""Offline invariants. Run with python3 tools/qa/portable_suite.py lab."""
from product_checkout import PRODUCT_ROOT
import json
import math
from pathlib import Path
import sys
import unittest

sys.path.insert(0, str((PRODUCT_ROOT / 'tools' / 'lab')))

import build_profiles as lab
import catalogue
import cinema
import calibrate
import sensitometry
import silver_grades


# Source: zy839971925-zyy/Argentroom a3d8a0e3937d5a26bd4bb26f93bad7e228375442.
# SHA-256 per source normalized to LF, then hashed as an id -> digest map.
FROZEN = {
    "presets.json": "f8fee73e450fa5cd11de2f29058aec4dffbe6ebd86e85f3a51937006b5dce04b",
    "profiles": "6adc72b46d3336d4e69e6d9441bdf3fc00a6db2aafd8326704b8344a36ac84ae",
    "stock_catalog.json": "6b2ed8b1f7c167312ca3b8a2df73e9cd8e33a0b21e1ec856abe535e20cb90ba1",
    "catalog.json": "c115f42587f43e63e7236157efa8fa6cb5efead89c48d144b917ccc445a2f4a2",
    "neutral_print_filters.json": "1058c4f150c4b84377550f8b6e8f2dc83b6f795685425719632f5f620b1d63ad",
}


def digest(items):
    return lab.sha(json.dumps(items, sort_keys=True, separators=(",", ":"),
                               ensure_ascii=True, allow_nan=False).encode())


def original(data):
    return {k: v for k, v in data.items() if not k.startswith("lab_")}


def installed(key):
    return lab.read(lab.ASSETS / "profiles" / f"{key}.json")


class CatalogueTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.rows = catalogue.audit()

    def test_every_curve_including_process_variants_has_one_current_binding(self):
        body = catalogue.curve_sources(self.rows)
        self.assertEqual(body, catalogue.CURVE_SOURCES.read_bytes().replace(b"\r\n", b"\n"))
        cards = json.loads(body)["profiles"]
        files = {f.stem: f for folder in ("profiles", "processes")
                 for f in (lab.ASSETS / folder).glob("*.json")}
        self.assertEqual(set(files), set(cards))
        for key, path in files.items():
            row = cards[key]
            self.assertEqual(row["sha256"], lab.sha(path.read_bytes().replace(b"\r\n", b"\n")))
            self.assertEqual(row["grade"] == "U", row["lineage"] != "film-lab")
        self.assertEqual(cards["cinestill_800t"]["reference"], "Kodak VISION3 500T")
        self.assertNotEqual(cards["lab_double_x"]["sha256"], cards["lab_double_x_300s"]["sha256"])

    def test_ledger_complete_and_current(self):
        self.assertEqual(catalogue.encode(self.rows),
                         catalogue.LEDGER.read_bytes().replace(b"\r\n", b"\n"))
        self.assertEqual(len(catalogue.REFIT), 28)
        self.assertFalse(catalogue.REFIT & catalogue.SILVER)
        self.assertEqual(sum(r["grade"] == "U" for r in self.rows), 126)
        self.assertFalse(any(r["grade"] == "A" for r in self.rows))
        self.assertEqual(set(cinema.INPUTS), {r["id"] for r in self.rows if r["grade"] == "B"})

    def test_no_mutations_or_removal_of_original_inventory(self):
        self.assertEqual(digest(original({r["id"]: r["sha256"] for r in self.rows})), FROZEN["profiles"])
        looks = lab.read(lab.ASSETS / "presets.json")
        new = [p for p in looks["presets"] if p["id"].startswith("stock_lab_")]
        self.assertEqual({p["params"]["filmProfile"] for p in new},
                         {r["id"] for r in self.rows if r["stage"] == "filming" and r["grade"] != "U"})
        self.assertTrue(all(p["group"] == "Film Lab" for p in new))
        looks["presets"] = [p for p in looks["presets"] if p not in new]
        self.assertEqual(digest(looks), FROZEN["presets.json"])
        phone = lab.read(lab.PHONE)
        phone["stocks"] = [s for s in phone["stocks"] if not s["id"].startswith("lab_")]
        self.assertEqual(digest(phone), FROZEN["stock_catalog.json"])
        wide = lab.read(lab.ASSETS / "catalog.json")
        wide["stocks"] = original(wide["stocks"])
        self.assertEqual(digest(wide), FROZEN["catalog.json"])
        colour = original(lab.read(lab.ASSETS / calibrate.FILTER))
        for table in colour.values():
            table["TH-KG3"] = original(table["TH-KG3"])
        self.assertEqual(digest(colour), FROZEN["neutral_print_filters.json"])

    def test_models_are_reproducible_from_manifest(self):
        for path, generated in lab.build().items():
            self.assertEqual(path.read_bytes().replace(b"\r\n", b"\n"), generated, str(path))

    def test_derivatives_keep_source_credit_and_change_density_not_input(self):
        references = lab.settings()["sources"]
        children = [r for r in self.rows if r["grade"] == "D" and r["parent"]]
        self.assertEqual(len(children), 5)
        for row in children:
            if row["id"] == "lab_quartz_25":
                self.assertEqual("GPL-3.0-only", row["terms"])
                continue  # separate parent and grant, checked below
            old, new = installed(row["parent"]), installed(row["id"])
            for key, value in old["metadata"].items():
                self.assertEqual(value, new["metadata"][key])
            self.assertIn(lab.LICENSE, new["metadata"]["modifications"])
            self.assertIn(row["parent"], new["metadata"]["modifications"])
            self.assertEqual(row["terms"], "CC-BY-SA-4.0")
            self.assertEqual(old["data"]["log_sensitivity"], new["data"]["log_sensitivity"])
            if row["id"] == lab.lumen.KEY:
                self.assertNotEqual(old["data"]["density_curves"], new["data"]["density_curves"])
                self.assertEqual(old["data"]["channel_density"], new["data"]["channel_density"])
            else:
                self.assertEqual(old["data"]["density_curves"], new["data"]["density_curves"])
                self.assertNotEqual(old["data"]["channel_density"], new["data"]["channel_density"])
            for source in row["sources"].split(";"):
                self.assertTrue(references[source]["url"].startswith("https://"))
        # 800T's different halation is not a separate measured dye spectrum.
        self.assertEqual(installed("cinestill_800t")["data"], installed("kodak_vision3_500t")["data"])

    def test_lumen_keeps_the_dyes_and_gives_every_negative_its_own_filter_pack(self):
        l = lab.lumen
        a, b = (installed(stock)["data"] for stock in (l.PARENT, l.KEY))
        self.assertEqual(a["channel_density"], b["channel_density"])
        self.assertEqual([None if x is None else .5*x for x in a["base_density"]], b["base_density"])
        self.assertEqual(l.fit_curve(a["density_curves"]), b["density_curves"])
        for old, new, g in zip(zip(*a["density_curves"]), zip(*b["density_curves"]), l.GAINS):
            self.assertTrue(all(u <= v for u, v in zip(new, new[1:])))
            self.assertLess(min(new), 0)
            self.assertLess(max(abs(x*g-y) for x, y in zip(old, new)), .0016)
            # Equal-weight isotonic least squares preserves the sum, unlike
            # upward-only clamping. Check idempotence on all three layers.
            self.assertAlmostEqual(sum(old)*g, sum(new), places=10)
            self.assertEqual(l.monotone(new), list(new))
        for old_row, new_row in zip(a["density_curves_layers"], b["density_curves_layers"]):
            for x, y in zip(old_row, new_row):
                self.assertEqual([v*g for v, g in zip(x, l.GAINS)], y)
        for i, (x, y) in enumerate(zip(a["density_curves_model"]["amplitudes"],
                                       b["density_curves_model"]["amplitudes"])):
            self.assertEqual([v*l.GAINS[i] for v in x], y)
        packs = lab.read(l.FILE)["packs"][l.KEY]
        records = {r["id"] for r in self.rows if r["stage"] == "filming"
                   and r["process"] == "color" and r["type"] == "negative"}
        self.assertEqual(set(packs), records)
        db = lab.read(lab.ASSETS / calibrate.FILTER)
        for film, pack in db[l.PARENT]["TH-KG3"].items():
            self.assertEqual(packs.get(film, pack), db[l.KEY]["TH-KG3"][film])

    def test_equal_weight_paper_projection_can_lower_or_raise_a_sample(self):
        project = lab.lumen.monotone
        self.assertEqual(project([-1, 4, 2, 0, 3]), [-1, 2, 2, 2, 3])
        self.assertEqual(project([2, 1, 0, -3]), [0., 0., 0., 0.])
        for invalid in ([], [float("nan")], [2., float("inf")]):
            with self.assertRaises(ValueError):
                project(invalid)

    def test_lumen_highlight_expansion_is_monotone_and_protects_its_middle(self):
        d = installed(lab.lumen.KEY)["data"]
        edr = d["edr_tone_map"]
        self.assertEqual(lab.lumen.edr(d), edr)
        out = edr["target_log2_y"]
        lo, hi = edr["domain_log2_y"]
        self.assertEqual(len(out), 256)
        self.assertLess(out[0], lo)
        self.assertGreater(out[-1], hi)
        self.assertAlmostEqual(2**out[-1], .965, places=9)
        self.assertLess(edr["toe_y"], .18)
        self.assertGreater(edr["shoulder_y"], .18)
        self.assertTrue(all(a < b for a, b in zip(out, out[1:])))
        for i, mapped in enumerate(out):
            x = lo + (hi-lo)*i/255
            if edr["toe_y"] <= 2**x <= edr["shoulder_y"]:
                self.assertAlmostEqual(x, mapped, places=9)

    def test_quartz_transfers_residual_without_disturbing_supported_log_exposures(self):
        parent = installed("kodak_kodachrome_25")
        result = installed("lab_quartz_25")
        self.assertEqual(parent["metadata"], result["metadata"]["parent_metadata"])
        self.assertIn("GPL-3.0-only", result["metadata"]["license"])
        self.assertIn("Hanze Qiu", result["metadata"]["copyright"])
        self.assertIn("2026-12-16", result["metadata"]["modifications"])
        self.assertEqual("D", result["metadata"]["film_lab"]["grade"])
        a, b = parent["data"], result["data"]
        self.assertNotIn("density_curves_model", b)
        for name in ("wavelengths", "channel_density", "log_exposure", "log_sensitivity",
                     "hanatos2025_adaptation_window_params", "hanatos2025_adaptation_surface_params"):
            self.assertEqual(a[name], b[name], name)
        info = result["metadata"]["film_lab"]["constraints"]
        k = info["knot_index"]
        self.assertGreater(a["log_exposure"][k], .85)
        self.assertLess(a["log_exposure"][k], .9)
        self.assertEqual(b["density_curves"][-1], [0., 0., 0.])
        for i, layer in enumerate(b["density_curves_layers"]):
            for j in range(3):
                self.assertAlmostEqual(b["density_curves"][i][j], sum(r[j] for r in layer), places=10)
                for r in range(3):
                    self.assertGreaterEqual(layer[r][j], 0)
                    if i:
                        self.assertLessEqual(layer[r][j], b["density_curves_layers"][i-1][r][j]+1e-10)
        for i, dye in enumerate(a["channel_density"]):
            if None in dye:
                self.assertEqual(a["base_density"][i], b["base_density"][i])
                continue
            self.assertGreaterEqual(min(dye), 0)
            self.assertGreaterEqual(b["base_density"][i], info["floor_D"] - 1e-7)
            for step in range(k+1):
                old = a["base_density"][i] + sum(v*(a["density_curves"][step][j] -
                                                    a["density_curves"][-1][j]) for j,v in enumerate(dye))
                new = b["base_density"][i] + sum(v*b["density_curves"][step][j]
                                                for j,v in enumerate(dye))
                self.assertAlmostEqual(old, new, places=10)
        presets = {p["id"]: p["params"] for p in lab.read(lab.ASSETS / "presets.json")["presets"]}
        self.assertEqual(dict(presets["stock_kodak_kodachrome_25"], filmProfile="lab_quartz_25"),
                         presets["stock_lab_quartz_25"])
        filters = lab.read(lab.ASSETS / "filters/neutral_print_filters.json")
        for paper in filters.values():
            packs = paper["TH-KG3"]
            if "kodak_kodachrome_25" in packs:
                self.assertEqual(packs["kodak_kodachrome_25"], packs["lab_quartz_25"])

    def test_prism_only_infers_the_four_underconstrained_dye_bands(self):
        old, new = installed("kodak_kodachrome_64"), installed("lab_prism_64")
        before = old["data"].pop("channel_density")
        after = new["data"].pop("channel_density")
        self.assertEqual(old["data"], new["data"])
        bands = old["data"]["wavelengths"]
        self.assertEqual([bands[i] for i, (a, b) in enumerate(zip(before, after)) if a != b],
                         [405, 410, 415, 420])
        for i in range(5, 9):
            self.assertEqual(before[i], [None] * 3)
            self.assertTrue(all(0 < d < 2 for d in after[i]))
        self.assertEqual(new["metadata"]["film_lab"]["grade"], "D")
        presets = lab.read(lab.ASSETS / "presets.json")["presets"]
        source = next(p["params"] for p in presets if p["id"] == "kodachrome_64")
        prism = next(p["params"] for p in presets if p["id"] == "stock_lab_prism_64")
        self.assertEqual(dict(source, filmProfile="lab_prism_64"), prism)

    def test_grade_and_pack_coverage(self):
        rows = silver_grades.validate_table()
        variants = {cinema.asset_id(cinema.NEGATIVE, t) for t in cinema.INPUTS[cinema.NEGATIVE][2]}
        self.assertEqual(set(rows), {r["id"] for r in self.rows if r["stage"] == "filming" and
                                     r["process"] == "bw" and r["type"] == "negative"} | variants)
        for scales in rows.values():
            self.assertEqual(len(scales), len(silver_grades.GRID))
            self.assertEqual(scales[3], 1.)
            self.assertTrue(all(.05 < v < 10 for v in scales))
        packs = lab.read(calibrate.FILE)["packs"]
        self.assertEqual(set(packs), {r["id"] for r in self.rows if r["stage"] == "printing" and
                                      r["process"] == "color" and r["grade"] == "U"})
        for values in packs.values():
            self.assertEqual(set(values), set(calibrate.NEGATIVES))
            for c, m, y in values.values():
                self.assertEqual(c, 0)
                self.assertTrue(0 < y < 200 and 0 < m < 200)

    def test_broken_data_are_not_silently_normalized(self):
        bad = installed("lab_blue_hour")["data"]
        bad["wavelengths"][0] = 381
        with self.assertRaisesRegex(ValueError, "spectral grid"):
            catalogue.check_grid("test", bad)
        bad["wavelengths"][0] = 380
        bad["log_sensitivity"][3][0] = math.nan
        with self.assertRaisesRegex(ValueError, "log_sensitivity"):
            catalogue.check_grid("test", bad)
        with self.assertRaises(ValueError):
            sensitometry.fit_channel(.3, .4, 1.)
        with self.assertRaises(ValueError):
            calibrate.residual([0.] * 9)


class SensitometryTest(unittest.TestCase):
    def test_layer_sign_density_slope_and_closure(self):
        for polarity, sign in ((False, 1), (True, -1)):
            for gamma in (.78, 1.1):
                x0 = -.34
                centres, amplitudes, widths = sensitometry.fit_channel(2.3, .7, gamma, polarity, x0)

                def density(x):
                    return sum(a * .5 * math.erfc(sign * (c - x) / (math.sqrt(2) * s))
                               for c, a, s in zip(centres, amplitudes, widths))

                self.assertAlmostEqual(density(x0), .7, places=9)
                h = 1e-5
                self.assertAlmostEqual((density(x0+h) - density(x0-h)) / (2*h), sign*gamma, places=8)
        for stock in ("lab_silver_r", "lab_altitude_d", "lab_blue_hour", "lab_umber_fibre"):
            data = installed(stock)["data"]
            curve = data["density_curves"]
            sign = -1 if stock == "lab_silver_r" else 1
            for values in zip(*curve):
                self.assertTrue(all(sign * (y - x) >= -1e-9 for x, y in zip(values, values[1:])))
            for row, parts in zip(curve, data["density_curves_layers"]):
                for y, layers in zip(row, zip(*parts)):
                    self.assertAlmostEqual(y, sum(layers), delta=2e-8)


if __name__ == "__main__":
    unittest.main()
