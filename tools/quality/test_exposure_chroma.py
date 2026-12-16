# SPDX-License-Identifier: GPL-3.0-only
import unittest
import numpy as np

import exposure_chroma as ec


class LightLadderTest(unittest.TestCase):
    def setUp(self):
        self.ids = [("linear", f"grey_{v:.2f}", "grey") for v in (.18, .60, .90)]
        self.ids += [("D65", f"leaf{i}", "green") for i in range(3)]
        self.source = np.array([[.18] * 3, [.60] * 3, [.90] * 3] + [[.2, .7, .3]] * 3)
        self.tiles = np.repeat(self.source[None], len(ec.THIRDS), 0)

    def read(self):
        packed = np.vstack((self.tiles.reshape(-1, 3), self.tiles[ec.BASE, ::-1]))
        return ec.compare(self.ids, self.source, packed)

    def test_exposure_is_linear_and_above_white_is_not_clipped(self):
        rows = ec.ladder(self.source).reshape(-1, len(self.ids), 3)
        np.testing.assert_allclose(rows[0], self.source / 4)
        np.testing.assert_allclose(rows[-2], 4 * self.source)
        np.testing.assert_allclose(rows[ec.BASE], self.source)
        np.testing.assert_array_equal(rows[-1], rows[ec.BASE, ::-1])
        for malformed in (self.source - 1, self.source * np.nan, self.source[:, 1:], self.source[:0]):
            with self.assertRaises(ValueError):
                ec.ladder(malformed)

    def test_mask_is_fixed_across_inner_stops_and_tracks_endpoint_losses(self):
        # A clipped channel at −1/3 stop, a nearly neutral sample at +2/3.
        self.tiles[3, 3] = [0, .7, .3]
        self.tiles[6, 4] = [.5] * 3
        # Only the remaining specimen is eligible on the inner interval.
        self.tiles[7, 5] = [.6, .7, .2]
        self.tiles[8, 5] = [.6, 1, .2]
        rows = self.read()
        self.assertEqual([row["green_common"] for row in rows[1:-1]], [1] * 7)
        self.assertEqual([rows[i]["green_limits"] for i in (3, 6, 8)], [1, 0, 1])
        self.assertEqual([rows[i]["green_pair"] for i in (3, 4, 6)], [2, 3, 2])
        self.assertLess(rows[7]["green_h"], -5)
        self.assertEqual(rows[7]["green_pair_h"], 0)
        self.assertIsNone(rows[8]["green_h"])
        self.assertIsNone(rows[4]["skin_h"])
        self.assertEqual(rows[ec.BASE]["gray_db"], 0)
        self.assertGreater(rows[ec.BASE]["upper_gap"], 0)

    def test_chart_position_or_nonfinite_data_must_fail(self):
        composite = np.vstack((self.tiles.reshape(-1, 3), self.tiles[ec.BASE, ::-1]))
        for bad in (np.nan, -.1):
            composite[-1, 2] = bad
            with self.assertRaises(ValueError):
                ec.compare(self.ids, self.source, composite)


if __name__ == "__main__":
    unittest.main()
