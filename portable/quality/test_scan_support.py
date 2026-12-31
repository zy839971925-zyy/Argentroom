# SPDX-License-Identifier: GPL-3.0-only
import copy
import csv
import json
import unittest

import numpy as np

import film_matrix as fm
import scan_holdout as ho
import scan_support as ss


class OpticalSupport(unittest.TestCase):
    def test_stock_table_matches_finite_cells_not_exposure_sensitivity(self):
        rows = {r["stock"]: r for r in ss.catalogue()}
        self.assertEqual(146, len(rows))
        with (fm.ROOT / "docs/data/scan_support.csv").open(encoding="utf-8", newline="") as src:
            self.assertEqual([{k: str(v) for k, v in row.items()} for row in rows.values()],
                             list(csv.DictReader(src)))
        lumen, parent = rows["lab_lumen_40"], rows["kodak_ultra_endura"]
        self.assertEqual(dict(parent, stock="lab_lumen_40"), lumen)
        self.assertEqual((405, 695, 22), (lumen["first_nm"], lumen["last_nm"], lumen["missing"]))
        self.assertEqual(112, sum(r["missing"] > 0 for r in rows.values()))
        self.assertFalse(any(r["internal_missing"] for r in rows.values()))
        gold = rows["kodak_royal_gold_100"]
        self.assertEqual((440, 700, 28), (gold["first_nm"], gold["last_nm"], gold["missing"]))
        self.assertAlmostEqual(19.195391, float(gold["absent_white_z_pct"]), places=5)
        self.assertEqual(0, rows["lab_double_x_240s"]["missing"])

    def test_accumulator_uses_neither_invented_zeros_nor_clipped_light(self):
        for lamp in ("D50", "K75P"):
            data = ss.Scan("test", "", dict(viewing_illuminant=lamp),
                           np.tile([1., 0., 0.], (81, 1)), np.zeros(81))
            a, too_high = data.xyz([[0, 1, 1], [1, 0, 0], [-.1, 0, 0]])
            self.assertAlmostEqual(a[0, 1], 1, places=6)
            np.testing.assert_allclose(a[1], a[0] * .1)
            self.assertEqual([0, 0, 81], too_high.tolist())
            data.dye[11, 2] = np.nan
            # A missing dye still invalidates the row even if its coefficient is zero.
            b, _ = data.xyz([[0, 0, 0]])
            np.testing.assert_allclose(a[0] - b[0], data.table[11])
        with self.assertRaises(ValueError):
            data.xyz([[float("nan"), .1, 0]])
        with self.assertRaises(ValueError):
            ss.weights("unknown")

    def test_hidden_samples_cannot_change_the_candidate(self):
        for gap in ho.GAPS:
            fixture = dict(
                wavelengths=list(range(380, 781, 5)),
                base_density=[v / 100 for v in range(81)],
                channel_density=[[i / 100, .2, .3] for i in range(81)],
            )
            poisoned = copy.deepcopy(fixture)
            for i in range(ho.START, gap.index):
                for j in gap.columns:
                    ho.assign(poisoned, j, i, 42.)
            for mode in ho.HOLD:
                left, right = copy.deepcopy(fixture), copy.deepcopy(poisoned)
                ho.ablate(left, gap, "held_out", mode)
                ho.ablate(right, gap, "held_out", mode)
                self.assertEqual(left == right, mode != "reference")
                self.assertEqual(left["base_density"][gap.index:], fixture["base_density"][gap.index:])
                self.assertEqual(left["channel_density"][gap.index:], fixture["channel_density"][gap.index:])
            ho.assign(poisoned, gap.columns[0], ho.START, None)
            self.assertIsNone(ho.status(poisoned, gap))
            with self.assertRaises(ValueError):
                ho.ablate(poisoned, gap, "held_out", "constant")

    def test_route_labels_do_not_make_a_silver_film_colour(self):
        routes = ho.originals()
        self.assertEqual(27, sum(r[2] for r in routes))
        self.assertEqual(72, sum(not r[2] for r in routes))
        self.assertFalse(any(r[0].startswith("lab_") for r in routes))

    def test_real_gaps_are_not_a_ground_truth_comparison(self):
        for gap, name in zip(ho.GAPS, ("kodak_kodachrome_25", "kodak_royal_gold_100", "kodak_vision2_50d")):
            file = fm.ASSETS / "profiles" / (name + ".json")
            data = json.loads(file.read_bytes())["data"]
            self.assertEqual(ho.status(data, gap), "unknown")
            with self.assertRaises(ValueError):
                ho.ablate(data, gap, "held_out", "missing")
            original = copy.deepcopy(data)
            ho.ablate(data, gap, "unknown", "reference")
            self.assertEqual(data, original)
            ho.ablate(data, gap, "unknown", "constant")
            for channel in gap.columns:
                for i in range(ho.START, gap.index):
                    self.assertEqual(ho.read(data, channel, i), ho.read(original, channel, gap.index))
