# SPDX-License-Identifier: GPL-3.0-only
"""No chart or densitometer source required."""
from pathlib import Path
import tempfile
import unittest

import numpy as np

import paper_curve as pc


class PrintCurveTest(unittest.TestCase):
    def test_fit_excludes_reserved_bands_and_recovers_known_concentrations(self):
        def sample(x, origin, gains):
            return np.stack([(x - origin + 2.3) ** p for p in (1., 1.3, 1.7)], axis=1) * gains

        x = np.linspace(-2.99, -.16, 201)
        target = sample(x, -1.33, pc.GAINS)
        target[~pc.staircase(x)] += 5.
        values = pc.fit(x, target, sample, True)
        np.testing.assert_allclose(values, [-1.33, *pc.GAINS], atol=1e-8)

    def test_layer_gain_is_not_an_rgb_multiplier_and_print_keeps_its_minimum(self):
        # One independent sensor for each of three bands, the remainder tiny.
        data = dict(wavelengths=list(range(380, 781, 5)), log_exposure=[-1., 1.],
                    density_curves=[[-.01, .1, .2], [.7, .9, 1.1]],
                    channel_density=np.repeat(np.eye(3), 2, axis=0).tolist() + [[0, 0, 0]] * 75,
                    base_density=[.2] * 81)
        w = np.eye(41, 3) + 1e-15
        _, _, read = pc.instrument(data, w, paper=True)
        np.testing.assert_allclose(read([[-1., -1., -1.]], pc.GAINS),
                                   [[.19, .308, .392]], atol=1e-7)
        _, _, read = pc.instrument(data, w, paper=False)
        np.testing.assert_allclose(read([[-1., -1., -1.]]), [[.2, .2, .2]], atol=1e-7)
        with self.assertRaises(ValueError):
            read([[0., 0., 0.]], pc.GAINS)

    def test_wrong_document_or_short_split_rejected(self):
        with self.assertRaises(ValueError):
            pc.fit(np.arange(16.), np.zeros((16, 3)), None, False)
        with tempfile.TemporaryDirectory() as tmp:
            source = Path(tmp) / "other.pdf"
            source.write_bytes(b"not an instrument source")
            with self.assertRaises(ValueError):
                pc.digitise(source)


if __name__ == "__main__":
    unittest.main()
