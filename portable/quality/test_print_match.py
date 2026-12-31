# SPDX-License-Identifier: GPL-3.0-only
from copy import deepcopy
import json
import unittest
from unittest.mock import patch

import numpy as np

import print_match as m


class ReflectionEvidence(unittest.TestCase):
    def setUp(self):
        self.data = json.loads(m.exercise())
        self.obs = dict(self.data, evidence=m.REPORTED)

    def test_synthetic_is_not_an_instrument_record(self):
        with self.assertRaises(ValueError):
            m.parse(m.exercise())
        with self.assertRaises(ValueError):
            m.parse(json.dumps(self.obs).encode(), synthetic=True)
        self.assertEqual(m.parse(m.exercise(), synthetic=True), self.data)

    def test_mismatched_routes_and_measurement_conditions(self):
        for key, value in (
            ("paper", "kodak_2383"), ("paper", "lab_print_2302"),
            ("film", "ilford_hp5_plus_400"), ("film", "lab_prism_64"),
            ("film", "../../x"), ("film", "kodak_portra_endura"),
            ("intent", "punchy"), ("headroom", 1), ("illuminant", "D65"), ("source", "sRGB"),
            ("observer", "10"), ("geometry", "d:8"), ("backing", "black"),
            ("mode", "M0"), ("reading", "relative"), ("record_sha256", "blank"),
            ("unknown", 1),
        ):
            with self.subTest(key=key, value=value), self.assertRaises(ValueError):
                m.parse(json.dumps(dict(self.obs, **{key: value})).encode())
        with self.assertRaises(ValueError):
            m.parse(json.dumps(self.obs).replace("{", '{"mode":"M1",', 1).encode())

    def test_chart_requires_matching_groups_repeats_and_domain(self):
        for key, value in (
            ("id", "green1"), ("id", "a/b"), ("id", "=SUM(123)"),
            ("group", "yellow"), ("group", "red"),
            ("linear", [1.01, .5, .5]), ("linear", [.4, 0, float("nan")]),
            ("linear", [.4, False, 0]), ("lab", [[90, 2, 3]]),
            ("lab", [[90, 2, 3]]*3), ("lab", [[90, 2]]*2), ("lab", [[90, 1, 900]]*2),
        ):
            d = deepcopy(self.obs)
            d["patches"][0][key] = value
            with self.subTest(key=key, value=value), self.assertRaises(ValueError):
                m.parse(json.dumps(d).encode())
        self.assertEqual(m.parse(json.dumps(self.obs).encode()), self.obs)

    def test_signed_hue_and_patch_weight(self):
        d = deepcopy(self.obs)
        for p in d["patches"]:
            val = [50, -30, 30] if p["group"] == "green" else [50, 0, 0]
            p["lab"] = [val]*3
        prediction = np.array([[50., -10, 30], [50, -50, 30]] + [[50, 0, 2]]*6)
        groups, rows = m.compare(d, prediction, np.zeros(8))
        self.assertEqual(groups["all"]["count"], 8)
        self.assertEqual(groups["all"]["repeat_pair_count"], 24)
        self.assertEqual(groups["all"]["repeat_de00_max"], 0)
        self.assertEqual(groups["all"]["valid_hues"], 2)
        self.assertIsNone(groups["grey"]["hue_degrees"])
        self.assertEqual(groups["grey"]["db"], 2)
        self.assertLess(rows[0]["hue_degrees"], 0)
        self.assertGreater(rows[1]["hue_degrees"], 0)
        self.assertGreater(groups["green"]["absolute_hue_degrees"],
                           abs(groups["green"]["hue_degrees"]))
        json.dumps([groups, rows], allow_nan=False)

    def test_report_does_not_invent_grade_or_discard_over_unity(self):
        values = np.array([[50., 0, 0]]*8)
        with patch.object(m, "predict", return_value=(values, np.arange(8), {})):
            d = m.report(None, json.dumps(self.obs).encode())
        self.assertEqual(d["evidence"], m.REPORTED)
        self.assertEqual(d["patches"][7]["above_unity"], 7)
        self.assertEqual(d["groups"]["all"]["de00_median"], 0)
        self.assertNotIn("grade", d)
        self.assertNotIn("pass", d)
        self.assertEqual(m.PATHS["balanced"], m.PATHS["studio"])


if __name__ == "__main__":
    unittest.main()
