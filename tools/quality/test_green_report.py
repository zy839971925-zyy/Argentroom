# SPDX-License-Identifier: GPL-3.0-only
"""Contract for the two printed-negative green panels and scanner control."""
from __future__ import annotations

import unittest

import green_report as g


class GreenReportTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.expected = g.routes()
        cls.rows = list(g.read(g.fm.ROOT / "docs/data/green-interactions.csv"))
        cls.images = list(g.read(g.fm.ROOT / "docs/data/development-photo.csv"))

    def test_catalogue_and_paired_records_are_complete(self):
        self.assertEqual(74, len(self.expected))
        self.assertEqual(self.rows, g.interactions(reversed(self.rows), self.expected))
        self.assertEqual(self.images, g.photographs(reversed(self.images), self.expected))
        self.assertEqual(16, len(self.images))
        for d in g.DATASETS:
            self.assertEqual(74, sum(r["dataset"] == d for r in self.rows))

    def test_single_film_cannot_mask_a_missing_route(self):
        for key, value in (("alternate", self.rows[0]["medium"]), ("common", "1"),
                           ("clips_0", "26"), ("dir_75_fast", "nan"), ("self_error", ".02")):
            with self.subTest(key=key), self.assertRaises(ValueError):
                g.interactions([dict(self.rows[0], **{key: value}), *self.rows[1:]], self.expected)
        with self.assertRaises(ValueError):
            g.interactions(self.rows[1:] + [self.rows[1]], self.expected)
        with self.assertRaises(ValueError):
            g.interactions([dict(r, greens="34") for r in self.rows], self.expected)

    def test_sharpening_control_cannot_replace_a_production_render(self):
        for key, value in (("sharpening", "0"), ("source_green", "130480"),
                           ("dir_percent", "25"), ("preview_green_n", "3"),
                           ("fast_green_h", "inf"), ("preview_over1", "160000")):
            with self.subTest(key=key), self.assertRaises(ValueError):
                g.photographs([dict(self.images[0], **{key: value}), *self.images[1:]], self.expected)
        with self.assertRaises(ValueError):
            g.photographs([r for r in self.images if int(r["sharpening"])], self.expected)


if __name__ == "__main__":
    unittest.main()
