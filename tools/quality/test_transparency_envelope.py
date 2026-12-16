# SPDX-License-Identifier: GPL-3.0-only
"""Mathematical checks; these run without a local Q-60 chart."""
from pathlib import Path
import tempfile
import unittest

import numpy as np

import transparency_envelope as te


class TransparencyPlausibility(unittest.TestCase):
    def setUp(self):
        rng = np.random.default_rng(15)
        # Use signed absorption, one incomplete band and non-flat base. The
        # pairwise projections also create signed reference weights.
        dye = rng.uniform(-.13, .95, size=(81, 3))
        dye[29, 1] = np.nan
        self.model = te.Scan("sample", "", dict(viewing_illuminant="D50"),
                             dye, rng.uniform(.01, .18, size=81))
        self.domain = np.array([[-.01, .02, .03], [1.3, 2., 2.1]])
        self.points = np.concatenate((rng.uniform(*self.domain, size=(64, 3)),
                                      (self.domain.mean(axis=0) + te.SIGNS *
                                       (self.domain[1] - self.domain[0]) / 2)))

    def test_signed_support_includes_corners_and_interior(self):
        for relative in (False, True):
            tree = te.partition(self.model, self.domain, relative, depth=3)
            xyz = self.model.xyz(self.points)[0]
            if relative:
                xyz /= self.model.xyz(self.domain[:1])[0][0]
            self.assertTrue((te.classify(tree, xyz, xyz) >= 0).all())
            self.assertTrue((xyz @ te.AXES.T >= tree[0].lower).all())
            self.assertTrue((xyz @ te.AXES.T <= tree[0].upper).all())

    def test_centres_are_witnesses_not_a_rejection_test(self):
        tree = te.partition(self.model, self.domain, False, depth=0)
        sample = self.model.xyz(self.points[:1])[0]
        trial = np.concatenate((sample, tree[0].centre, [[88., 88., 88.]]))
        self.assertEqual([0, 1, -1], te.classify(tree, trial, trial).tolist())
        match = te.witness(self.model, self.domain, False, trial - 1e-6, trial + 1e-6)
        self.assertEqual([True, True, False], match.tolist())

    def test_nearly_singular_model_does_not_fabricate_matches(self):
        mono = te.Scan("mono", "", dict(viewing_illuminant="D50"),
                       np.ones((81, 3)) / 3, np.zeros(81))
        xyz = np.array([[.2, .4, .3], [.125, .125, .125]])
        self.assertEqual([False, True], te.witness(
            mono, self.domain, True, xyz - 1e-6, xyz + 1e-6).tolist())

    def test_uncertainty_propagates_through_the_clear_patch(self):
        sts = np.ones((2, 264, 11))
        sts[:, :, :3] = 50
        sts[:, 240, :3] = 80
        sts[0, 0, :3] = [10, 24, 7]
        lo, hi, green = te.observation(sts, True)
        self.assertTrue(green[0])
        self.assertFalse(green[1])
        self.assertAlmostEqual((50-2.015) / (80+2.015), lo[1, 0])
        self.assertAlmostEqual((50+2.015) / (80-2.015), hi[1, 0])
        strict_lo, strict_hi, mask = te.observation(sts, True, wide=False)
        self.assertTrue((strict_lo > lo).all() and (strict_hi < hi).all())
        np.testing.assert_array_equal(mask, green)
        sts[:, 240, 1] = .002
        with self.assertRaises(ValueError):
            te.observation(sts, True)

    def test_refuse_nonfinite_boxes_invalid_depth_or_wrong_chart(self):
        with self.assertRaises(ValueError):
            te.classify([], np.array([[.1, .1, .1]]), np.array([[.2, np.nan, 0]]))
        with self.assertRaises(ValueError):
            te.partition(self.model, self.domain, False, depth=6)
        with tempfile.TemporaryDirectory() as d:
            for name in te.FILES:
                (Path(d) / name).write_bytes(b"invalid data")
            with self.assertRaisesRegex(ValueError, "unmodified reference"):
                te.read_targets(Path(d))


if __name__ == "__main__":
    unittest.main()
