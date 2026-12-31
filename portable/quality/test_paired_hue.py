# SPDX-License-Identifier: GPL-3.0-only
import unittest
import numpy as np

import paired_hue as p


class CommonHueTest(unittest.TestCase):
    def test_mask_is_shared_not_rated_per_output(self):
        ref = np.array([[.2, .7, .3]] * 5)
        a, b = ref.copy(), ref.copy()
        a[0] = [0, .5, .3]       # A clips
        b[1] = [.1, 1, .2]       # B clips
        b[2] = [.6, .6, .6]      # B loses hue, neither clips
        ref[3] = [.1, 1, .3]     # input clips
        a[4] = [.6, .7, .2]      # one fully common sample toward yellow
        r, y, skin = p.compare([("D65", i, "green") for i in range(5)], ref, dict(a=a, b=b))
        self.assertEqual((r["total"], r["common"], r["a_output_clips"], r["b_output_clips"]),
                         (5, 1, 1, 1))
        self.assertLess(r["a_dH"], -5)
        self.assertEqual(r["b_abs_dH"], 0)
        self.assertEqual(y["common"], 0)
        self.assertIsNone(skin["a_dH"])

    def test_refuses_invalid_samples(self):
        x = np.array([[.2, .7, .3]])
        with self.assertRaisesRegex(ValueError, "dimensions"):
            p.compare([], x, dict(a=x))
        with self.assertRaisesRegex(ValueError, "Nonfinite"):
            p.compare([("D65", "leaf", "green")], x, dict(a=x * np.nan))


if __name__ == "__main__":
    unittest.main()
