"""python -m unittest discover -s tools/quality (optional colour-science 0.4.7)."""
import unittest

import numpy as np

import spectral_audit as a
import colour_intents as intents


class MetricTest(unittest.TestCase):
    def test_achromatic_and_wraparound(self):
        def lab(angles):
            h = np.radians(np.array(angles))
            return np.stack([np.full_like(h, 50), np.cos(h) * 50, np.sin(h) * 50], -1)
        green = lab([140, 140, 355, 4])
        result = lab([110, 170, 5, 355])
        np.testing.assert_allclose(a.angular_shift(result, green), [-30, 30, 10, -9], atol=1e-10)
        self.assertTrue(np.isnan(a.angular_shift(np.array([50., 1., 0.]), green)).all())
        self.assertIsNone(a.median(np.array([np.nan])))

    def test_identity_and_boundary_reporting(self):
        rgb = np.array([[.1, .2, .3], [.2, .6, .4]])
        other = np.array([[.1, .2, .3], [0., .6, .4]])
        self.assertEqual(a.paired(rgb, rgb, "pair")["pair_max_de00"], 0.)
        error = a.paired(rgb, other, "pair")
        self.assertEqual(error["pair_clip_changes"], 1)
        self.assertGreater(error["pair_max_de00"], error["pair_mean_de00"])

    def test_interleaved_conditions_and_linear_neutral(self):
        ids, raw, source = a.fixture()
        self.assertEqual(raw.shape, source.shape)
        self.assertEqual(raw.shape, (132, 3))
        self.assertEqual(raw.dtype, np.float32)
        for light in a.ILLUMINANTS:
            self.assertEqual(sum(k[0] == light for k in ids), 38)
            self.assertIn((light, "foliage", "green"), ids)
            self.assertIn((light, "TCS13", "skin"), ids)
        np.testing.assert_allclose(raw[ids.index(("linear", "grey_0.18", "grey"))], .18)
        # D65, A and LED-B3 are not just aliases of an sRGB patch list.
        foliage = [raw[ids.index((s, "foliage", "green"))] for s in a.ILLUMINANTS]
        self.assertGreater(np.ptp(foliage, axis=0).max(), 0.001)

    def test_measured_greys_and_synthetic_neutrals_are_counted_separately(self):
        keys, _, source = a.fixture()
        lights = list(intents.light_subsets(keys))
        self.assertEqual([light for light, *_ in lights], ["linear", "D65", "A", "LED-B3"])
        for name, mask, subset in lights:
            out = source[mask].copy()
            for i, key in enumerate(subset):
                if key[2] == "green":
                    out[i, 0] = 1.
            row = intents.table(subset, source[mask], out, "src_")
            self.assertEqual(row["src_grey_n"], 7 if name == "linear" else 6)
            self.assertEqual(row["src_neutral_a"], 0.)
            self.assertEqual(row["src_green_clips"], row["src_green_n"])
            self.assertGreater(row["src_green_n"], 0)
            self.assertEqual(row["src_green_valid"], 0)
            self.assertIsNone(row["src_green_min_dH"])
            self.assertIsNone(row["src_green_abs_dH"])

    def test_near_grey_hue_is_not_reported_as_zero_error(self):
        ids, raw, source = a.fixture()
        row = a.route_summary(("bw", "untoned", 0, "test"), ids, source,
                              {"exact": np.full_like(raw, .45)})
        self.assertIsNone(row["green_hue_vs_source_deg"])
        self.assertEqual(row["green_unclipped_chromatic_n"], 0)
        self.assertGreater(row["green_n"], 0)


if __name__ == "__main__":
    unittest.main()
