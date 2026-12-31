# SPDX-License-Identifier: GPL-3.0-only
from product_checkout import PRODUCT_ROOT
import io
import math
from pathlib import Path
import sys
import unittest

sys.path.insert(0, str((PRODUCT_ROOT / 'tools' / 'lab')))

import rebate


class Rebate(unittest.TestCase):
    def test_integrate_light_not_log_density(self):
        spectrum = [1.] * len(rebate.BANDS)
        i = rebate.BANDS.index(525)
        spectrum[i] = 0.
        self.assertEqual(rebate.density(spectrum, 525, 0), 0.)
        # For a 10 nm FWHM sampled at 5 nm, weights ±1 = 1/2, ±2 = 1/16.
        expected = -math.log10((1 + 1.125*.1) / 2.125)
        self.assertAlmostEqual(rebate.density(spectrum, 525, 10), expected)
        spectrum[i+5] = None
        self.assertIsNone(rebate.density(spectrum, 525, 20))
        self.assertAlmostEqual(rebate.density(spectrum, 525, 10), expected)

    def test_shape_is_invariant_to_neutral_density(self):
        db = {"test": {0:(.2, .7, 1.), 20:(None, .7, 1.)}}
        records = rebate.read(io.StringIO("id,D665,D525,D455\ntest,.4,.9,1.2\n"), db)
        values = rebate.aggregate(db, records, 0)
        self.assertAlmostEqual(values["median_offset"], -.2)
        self.assertAlmostEqual(values["median_span"], 0)
        self.assertEqual(rebate.aggregate(db, records, 20), dict(n=0, excluded=1))
        self.assertAlmostEqual(rebate.aggregate(db, {"test":(.2,.55,1.)}, 0)["median_span"], .15)

    def test_no_unmatched_rolls_or_non_numeric_values(self):
        for body in ("", "other,1,1,1", "test,nan,.4,.5", "test,1,1,1\ntest,1,1,1",
                     "test,1,1,1,1", "test,1,-1,1", "test,1,1,inf"):
            with self.assertRaises(ValueError):
                rebate.read(io.StringIO("id,D665,D525,D455\n" + body), {"test":{}})

    def test_every_colour_negative_has_three_point_values(self):
        table = rebate.catalogue()
        self.assertEqual(len(table), 74)
        for values in table.values():
            self.assertNotIn(None, values[0])
        self.assertIsNone(table["kodak_ektar_100"][20][0])
        self.assertIsNone(table["kodak_royal_gold_100"][20][2])
