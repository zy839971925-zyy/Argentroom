# SPDX-License-Identifier: GPL-3.0-only
"""Keep the optional lighter paper separate from automatic print choices."""
import unittest

import paper_lumen as test
import proof_strip


class LumenPanelTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.films, cls.papers = proof_strip.catalogue()
        cls.mock = dict(n=132, ramp=len(test.RAMP), clips=0, step_min=0)
        for label in proof_strip.GROUPS:
            cls.mock[label + "_clips"] = 0
            cls.mock[label + "_n"] = 3
        for tag in ("green_h", "green_abs", "green_c", "green_l", "skin_abs",
                    "yellow_abs", "neutral_ab", "dark", "mid", "bright"):
            cls.mock[tag] = 1.
        for mode in ("fast", "preview"):
            cls.mock.update({mode+"_max": .012, mode+"_at": "ramp:8",
                             mode+"_over1": 0, mode+"_clip": 0})
        cls.rows = [dict(cls.mock, film=k, path=route, paper=p)
                    for k in cls.films for route in proof_strip.PATHS for p in test.PAPERS]

    def test_inventory_never_changes_the_reference_paper(self):
        self.assertEqual(74, len(self.films))
        self.assertEqual(9, len(self.papers))
        self.assertIn(test.PAPERS[0], self.papers)
        self.assertNotIn(test.PAPERS[1], self.papers)
        self.assertNotIn(test.PAPERS[1], self.films.values())
        by_path = test.summarize(self.rows, self.films)
        self.assertEqual(16, len(by_path))
        self.assertEqual(74 * 132 * 16, sum(r["points"] for r in by_path))

    def test_medians_are_paired_within_the_same_film(self):
        films = list(self.films)
        # Every Ultra/Lumen pair differs by 3, 3 or -11. The two separate
        # medians differ by -4, i.e. even the sign would be wrong.
        def change(row):
            i = films.index(row["film"])
            if i > 2:
                return None
            values = (1, 8, 12) if row["paper"] == test.PAPERS[0] else (4, 11, 1)
            return values[i]
        pairs = test.differences([dict(r, green_abs=change(r)) for r in self.rows])
        for r in pairs:
            if r["metric"] == "green_abs":
                self.assertEqual((3, 1, 2, 3), (r["n"], r["lower"], r["higher"], r["median_change"]))

    def test_omission_or_clip_imbalance_cannot_hide_in_a_median(self):
        for bad in (dict(self.rows[0], film="unknown"), self.rows[-1],
                    dict(self.rows[0], green_n=2), dict(self.rows[0], n=12),
                    dict(self.rows[0], fast_over1=1), dict(self.rows[0], preview_max=float("nan"))):
            with self.assertRaises(ValueError):
                test.summarize([bad] + self.rows[1:], self.films)

    def test_missing_hue_does_not_turn_into_zero_hue(self):
        partial = [dict(r, green_n=0, green_h=None) if r["film"] == self.rows[0]["film"] else r
                   for r in self.rows]
        for row in test.summarize(partial, self.films):
            self.assertEqual(73, row["green_h_films"])
            self.assertEqual(1., row["green_h"])


if __name__ == "__main__":
    unittest.main()
