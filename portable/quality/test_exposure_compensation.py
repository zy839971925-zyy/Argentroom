# SPDX-License-Identifier: GPL-3.0-only
import unittest

import numpy as np

import exposure_compensation as ec


class LinkedPrintTest(unittest.TestCase):
    def setUp(self):
        self.ids = [("linear", "grey_" + v, "grey") for v in ("0.18", "0.60", "0.90")]
        self.ids += [("D65", f"leaf{i}", "green") for i in range(3)]
        self.chart = np.array([[.18] * 3, [.60] * 3, [.90] * 3] + [[.2, .7, .3]] * 3)
        self.rgb = np.tile(self.chart, (2, len(ec.BRACKET), 1, 1))

    def test_shared_mask_excludes_endpoint_and_neutral_even_in_other_setting(self):
        self.rgb[0, 0, 3] = [0, .6, .2]
        self.rgb[1, -1, 4] = [.5] * 3
        self.rgb[1, 1, 5] = [.55, .65, .2]
        rows = ec.measure(self.ids, self.rgb, False)
        self.assertTrue(all(x["green_common"] == 1 for x in rows))
        self.assertEqual(1, sum(x["green_limits"] for x in rows))
        self.assertLess(rows[len(ec.BRACKET) + 1]["green_h"], -5)
        self.assertIsNone(rows[0]["skin_h"])

    def test_direct_scan_ignores_link_and_print_at_zero_is_identical(self):
        self.rgb[0, 0, 0, 1] = .92
        with self.assertRaisesRegex(ValueError, "slide scan"):
            ec.measure(self.ids, self.rgb, True)
        self.rgb[1, ec.ZERO, 1] = .2
        with self.assertRaisesRegex(ValueError, "zero-stop"):
            ec.measure(self.ids, self.rgb, False)
        self.rgb[0, 0, 0] = np.nan
        with self.assertRaisesRegex(ValueError, "finite"):
            ec.measure(self.ids, self.rgb, False)

    def test_inverted_or_stuck_enlarger_rejected_even_when_colour_moves(self):
        imgs = np.stack([self.chart * f for f in (.8, .95, 1, 1.05, 1.1)])
        rows = list(ec.print_rows(self.ids, imgs))
        self.assertEqual(2, rows[0]["print_dose"])
        self.assertEqual(.5, rows[-1]["print_dose"])
        self.assertEqual(0, rows[2]["gray_dL"])
        self.assertGreater(rows[-1]["gray_dL"], 0)
        for broken in (imgs[::-1], np.repeat(imgs[1:2], 5, 0)):
            with self.assertRaisesRegex(ValueError, "Non-increasing"):
                list(ec.print_rows(self.ids, broken))


if __name__ == "__main__":
    unittest.main()
