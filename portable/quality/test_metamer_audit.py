# SPDX-License-Identifier: GPL-3.0-only
import unittest

import numpy as np

import metamer_audit as m


class MetamerAuditTest(unittest.TestCase):
    def test_same_tristimulus_not_necessarily_same_film(self):
        # A toy three-channel observer has an independent invisible fourth
        # direction. Moving the film's first layer there distinguishes the pair.
        matrix = np.eye(81, 3)
        pairs = np.full((1, 2, 81), .5)
        pairs[0, 0, 0] += .04
        pairs[0, 0, 3] += .2
        tests, scale = m.equal_xyz(pairs, matrix)
        np.testing.assert_allclose(tests[:, 0] @ matrix, tests[:, 1] @ matrix)
        np.testing.assert_allclose(tests.mean(axis=1), pairs.mean(axis=1))
        self.assertAlmostEqual(scale[0], 1.)
        self.assertAlmostEqual(tests[0, 0, 3] - tests[0, 1, 3], .2)

    def test_shrink_to_fit_instead_of_clipping(self):
        matrix = np.eye(81, 3)
        matrix[3, 0] = .01
        pairs = np.full((2, 2, 81), .5)
        pairs[:, 0, 0] = 1
        pairs[:, 1, 0] = 0
        pairs[:, 0, 3] = .0001
        pairs[:, 1, 3] = .0002
        same, scale = m.equal_xyz(pairs, matrix)
        self.assertTrue(((scale > 0) & (scale < 1)).all())
        self.assertTrue(((0 <= same) & (same <= 1)).all())
        np.testing.assert_allclose(same[:, 0] @ matrix, same[:, 1] @ matrix, atol=1e-13)

    def test_invalid_reflectances_and_missing_observer_dimensions_rejected(self):
        for data, matrix in ((np.ones((1, 2, 81)) * 1.01, np.eye(81, 3)),
                             (np.ones((1, 2, 81)), np.ones((81, 3))),
                             (np.ones((0, 2, 81)), np.eye(81, 3))):
            with self.assertRaises(ValueError):
                m.equal_xyz(data, matrix)
