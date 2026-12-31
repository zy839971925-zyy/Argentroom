# SPDX-License-Identifier: GPL-3.0-only
import unittest
import numpy as np

import photo_pair as pair


class PairMetricsTest(unittest.TestCase):
    def test_exact_and_transfer_round_trip(self):
        x = np.linspace(0., 1., 16*16*3).reshape(16, 16, 3)
        np.testing.assert_allclose(pair.srgb(pair.linear(x)), x, atol=1e-7)
        score = pair.measure(x, x)
        self.assertEqual(score["clip_changes"], 0)
        self.assertEqual(score["rgb_rmse"], 0.)
        self.assertIsNone(score["psnr_db"])
        self.assertEqual(score["block16_p95_de00"], 0.)
        self.assertEqual(score["blocks"], 1)

    def test_zero_mean_texture_has_block_closure_but_not_pixel_closure(self):
        pattern = np.indices((80, 48)).sum(axis=0) % 2
        linear = np.full((80, 48, 3), .18)
        texture = linear + (.02 * (2 * pattern - 1))[..., None]
        result = pair.measure(pair.srgb(linear), pair.srgb(texture))
        self.assertGreater(result["sample_p95_de00"], .5)
        self.assertLess(result["block16_max_de00"], 1e-10)
        self.assertGreater(result["test_detail_rms"], result["ref_detail_rms"])
        self.assertEqual(result["blocks"], 15)

    def test_boundary_pixel_and_nonfinite(self):
        a = np.full((67, 33, 3), .5)
        b = a.copy()
        b[-1, -1, 2] = 1.
        result = pair.measure(a, b)
        self.assertEqual(result["clip_changes"], 1)
        self.assertEqual(result["max_abs_rgb"], .5)
        self.assertEqual(result["block16_max_de00"], 0.)
        self.assertEqual(result["blocks"], 8)
        self.assertEqual(result["full_gt5"], 1)
        self.assertEqual((result["full_max_x"], result["full_max_y"]), (32, 66))
        b[-1, -1, 2] = np.nan
        with self.assertRaises(ValueError):
            pair.measure(a, b)

    def test_exactly_sixteen_edge_pixels_and_no_double_count_at_corners(self):
        a = np.full((37, 1903, 3), .6)
        b = a.copy()
        b[0, 0] = b[15, 16] = b[16, 15] = b[-1, -1] = 0.
        b[16, 16] = b[-17, -17] = 1.
        result = pair.excursions(a, b, True)
        self.assertEqual(result["inner_n"], 5 * (1903 - 32))
        self.assertEqual(result["edge16_n"] + result["inner_n"], result["full_n"])
        for j in ("gt1", "gt2", "gt5"):
            self.assertEqual((result["edge16_" + j], result["inner_" + j],
                              result["full_" + j]), (4, 2, 6))
        self.assertEqual((result["inner_max_x"], result["inner_max_y"]), (16, 16))
        self.assertEqual(result["full_max_de00"], result["edge16_max_de00"])
        short = pair.excursions(a[:32], b[:32], True)
        self.assertEqual(short["inner_n"], 0)
        self.assertIsNone(short["inner_max_de00"])
        self.assertIsNone(short["inner_gt1"])

    def test_centre_crop_preserves_integer_codes_without_resize(self):
        data = np.arange(23 * 21 * 4, dtype=np.uint8).reshape(21, 23, 4)
        raw, origin = pair.centre(23, 21, data.tobytes(), [18, 18])
        self.assertEqual(origin, (2, 1))
        self.assertEqual(raw, data[1:19, 2:20].tobytes())
        with self.assertRaises(ValueError):
            pair.centre(23, 21, data.tobytes(), [24, 16])

    def test_excursion_after_first_chunk(self):
        a = np.full((257, 256, 3), .24, dtype=np.float32)
        b = a.copy()
        b[256, 15, 1] = .85
        result = pair.excursions(a, b, True)
        self.assertEqual((result["full_max_x"], result["full_max_y"]), (15, 256))
        self.assertEqual(result["full_gt1"], 1)
        self.assertEqual(result["full_gt5"], 1)

    def test_never_count_unmeasured_as_perfect(self):
        a = np.zeros((1025, 1024, 3), dtype=np.float32)
        result = pair.excursions(a, a, False)
        self.assertIsNone(result["full_max_de00"])
        self.assertIsNone(result["full_gt1"])
