# SPDX-License-Identifier: GPL-3.0-only
"""Refit the passive bound and independently integrate tabulated exposure rows."""
import json
import unittest

import numpy as np

import quartz


class PassivePositive(unittest.TestCase):
    def test_installed_fit_obeys_the_same_constraints_as_the_solver(self):
        solved = quartz.verify()
        self.assertTrue(np.all(solved > 0))
        parent = quartz.Scan.load(quartz.profile(quartz.ORIGINAL))
        trial = quartz.Scan.load(quartz.profile(quartz.TRIAL))
        np.testing.assert_array_equal(parent.valid, trial.valid)
        self.assertEqual(55, trial.valid.sum())

        def integrate(name, stock):
            data = json.loads(quartz.profile(name).read_text(encoding="utf-8"))["data"]
            density = np.asarray(data["density_curves"])
            return stock.xyz(density - density.min(axis=0))

        old, before = integrate(quartz.ORIGINAL, parent)
        new, after = integrate(quartz.TRIAL, trial)
        # Scan rounds the rebased optical tables to float32 on load.
        # The generator has its own tighter double-precision spectral gate.
        np.testing.assert_allclose(old[:153], new[:153], atol=2e-9, rtol=0)
        self.assertGreater(before[-1], 0)
        self.assertFalse(after.any())
        self.assertTrue(np.all(np.diff(new[:, 1]) > 0))
        self.assertLess(new[-1, 1], 1)
        ratios = (new[-1] / new[-1, 1]) / (old[152] / old[152, 1])
        self.assertLessEqual(np.max(np.abs(ratios - 1)), .010001)


if __name__ == "__main__":
    unittest.main()
