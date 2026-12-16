# SPDX-License-Identifier: GPL-3.0-only
import unittest

import colour
import numpy as np

import green_interactions as g


def rgb(angles):
    h = np.radians(angles)
    return colour.XYZ_to_sRGB(colour.Lab_to_XYZ(
        np.stack([np.full_like(h, 55.), 19 * np.cos(h), 19 * np.sin(h)], axis=-1)))


class GreenInteractionsTest(unittest.TestCase):
    def test_factorial_and_per_sample_contrasts(self):
        source = rgb([130., 130., 130., 130.])
        frames = {}
        for i in range(8):
            x, y, z = (int(bool(i & bit)) for bit in (1, 2, 4))
            shift = 2*x - 4*y + 6*z + 3*x*y - x*z + 5*y*z + x*y*z
            frames[i] = rgb([120. + shift] * 4)
        row = g.metrics(source, np.array([0, 1, 2]), frames, 3)
        self.assertEqual(row["common"], 3)
        for field, value in [("base_h", -10), ("input_delta", 2), ("dir_delta", -4),
                             ("print_delta", 6), ("input_dir", 3), ("input_print", -1),
                             ("dir_print", 5), ("triple", 1)]:
            self.assertAlmostEqual(row[field], value, delta=.015)
        # Median of (20, -10, 30) is 20; difference of medians would be 10.
        frames[0] = rgb([110., 130., 120., 130.])
        frames[1] = rgb([130., 120., 150., 130.])
        self.assertAlmostEqual(g.metrics(source, np.arange(3), frames, 3)["input_delta"], 20., delta=.015)

    def test_excludes_clipped_or_low_chroma_anywhere(self):
        source = rgb(np.full(6, 130.))
        frames = {i: source.copy() for i in range(8)}
        frames[7][0] = [0., .9, .5]
        frames[5][1] = .3
        frames[2][2] = [1., .8, .2]
        frames[4][5] = [1., 1., 1.]
        row = g.metrics(source, np.arange(5), frames, 5)
        self.assertEqual((row["common"], row["clips_7"], row["clips_5"]), (2, 1, 0))
        self.assertIsNone(row["base_h"])
        self.assertIsNone(row["print_grey_db"])
        self.assertIsNone(row["input_dir"])
        frames.pop(6)
        with self.assertRaises(ValueError):
            g.metrics(source, np.arange(5), frames, 5)

    def test_preview_and_fast_include_clips_even_if_hue_excludes_them(self):
        source = rgb(np.full(6, 130.))
        frames = [source.copy() for _ in range(12)]
        frames[6][0] = [0., .9, .5]
        frames[7][0] = [0., .9, .5]
        frames[5][3] = [1., .4, .2]
        row = g.doses(source, np.arange(5), frames, 5)
        self.assertEqual(row["dose_common"], 4)
        self.assertEqual(row["dir_75_fast"], 0.)
        self.assertGreater(row["dir_75_preview"], 1.)
        self.assertGreater(row["dir_50_preview"], 1.)
        legs = list(g.dose_paths("N", "P"))
        self.assertEqual(legs[0], ("N", "P", 0, "nodir_cat16_oklch"))
        self.assertEqual(legs[7], ("N", "P", 0, "dirpct_fast_cat16_oklch", 75))
        self.assertEqual(legs[11], ("N", "P", 0, "dirpct_preview_cat16_oklch", 100))

    def test_bit_order_and_oracle_payload(self):
        def path(i):
            return g.setting(i, "film", "primary", "other", [1., 2., 3.])
        self.assertEqual(path(0), ("film", "primary", 0, "cat16_oklch"))
        self.assertEqual(path(2), ("film", "primary", 0, "nodir_cat16_oklch"))
        self.assertEqual(path(7), ("film", "other", 0, "integral_nodir_cat16_oklch", 1., 2., 3.))
        self.assertEqual(g.wrap(359.), -1.)
        self.assertEqual(g.wrap(-358.), 2.)


if __name__ == "__main__":
    unittest.main()
