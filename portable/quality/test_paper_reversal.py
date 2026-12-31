# SPDX-License-Identifier: GPL-3.0-only
"""Freeze the negative, change one factor at a time, preserve legacy paper."""
from product_checkout import PRODUCT_ROOT
import csv
import itertools
import json
from pathlib import Path
import unittest

import numpy as np

import paper_reversal as probe


class PaperIsolationTest(unittest.TestCase):
    def test_components_and_mutation(self):
        study = probe.panel.PAPERS[1]
        tables = {}
        for material in (probe.FILMS[0], *probe.panel.PAPERS):
            payload = json.loads((probe.fm.ASSETS / f"profiles/{material}.json").read_bytes())
            tables[material] = np.array(payload["data"]["density_curves"])
            tables[material].flags.writeable = False
        old = probe.curve(tables, study, "original")
        new = probe.curve(tables, study, "paper")
        self.assertGreater(np.max(np.abs(new - old)), .001)
        self.assertLess(np.max(np.abs(new - old)), .0016)
        self.assertTrue(np.all(np.diff(new, axis=0) >= 0.))
        np.testing.assert_allclose(new, tables[study], atol=1.e-12, rtol=0.)
        np.testing.assert_array_equal(probe.curve(tables, study, "negative"), old)
        np.testing.assert_array_equal(probe.curve(tables, probe.FILMS[0], "paper"),
                                      tables[probe.FILMS[0]])
        bad = tables.copy()
        bad[study] = bad[study] + .01
        with self.assertRaises(ValueError):
            probe.curve(bad, study, "original")
        with self.assertRaises(ValueError):
            probe.curve(tables, study, "auto")
        with self.assertRaises(ValueError):
            probe.project(np.full((256, 3), np.nan))

    def test_no_lost_pair_or_conflated_control(self):
        path = PRODUCT_ROOT / "docs/data/paper-reversal.csv"
        with path.open(encoding="utf-8", newline="") as fh:
            rows = list(csv.DictReader(fh))
        self.assertEqual(len(rows), 128)
        panel = {(r["film"], r["paper"], r["path"], r["projection"]): r for r in rows}
        for key in itertools.product(probe.FILMS, probe.panel.PAPERS,
                                     ("cat16_oklch", "edr_cat16_oklch",
                                      "nodir_cat16_oklch", "nodir_edr_cat16_oklch")):
            for arm, fit in (("original", "paper"), ("negative", "both")):
                before, after = panel[key + (arm,)], panel[key + (fit,)]
                self.assertLess(float(before["min_step"]), -.0001)
                self.assertGreaterEqual(float(after["min_step"]), 0.)
                self.assertAlmostEqual(float(after["mid"]), float(before["mid"]), places=5)
                for row in before, after:
                    self.assertAlmostEqual(float(row["step56"]),
                                           float(row["h6"]) - float(row["h5"]), places=6)
