# SPDX-License-Identifier: GPL-3.0-only
"""Independent checks of the numerical camera controls, not an Android camera mock."""
from pathlib import Path
import tempfile
import unittest

import numpy as np

import camera_control as camera


class CameraControlTest(unittest.TestCase):
    def test_neutral_endpoints(self):
        endpoints = camera.lab(np.array([[0, 0, 0], [1, 1, 1]]))
        np.testing.assert_allclose(endpoints, [[0, 0, 0], [100, 0, 0]], atol=3e-5)
        d = camera.de00(endpoints, endpoints[::-1])
        np.testing.assert_allclose(d, [100, 100], atol=2e-5)

    def test_hue_wrap_and_neutral_symmetry(self):
        colours = np.array([[33., 0., 0.], [42., -1., .03], [59., -1., -.03],
                            [50., 43., 88.], [50., -43., -88.]])
        np.testing.assert_array_equal(camera.de00(colours, colours), np.zeros(5))
        a, b = np.repeat(colours, 5, axis=0), np.tile(colours, (5, 1))
        np.testing.assert_allclose(camera.de00(a, b), camera.de00(b, a), atol=1e-12)

    def test_bad_or_degenerate_frames_fail_closed(self):
        for bad in (np.zeros((384, 510, 3)), np.full((384, 512, 3), np.nan),
                    np.full((384, 512, 3), .5), np.full((384, 512, 3), 1.25)):
            with self.assertRaises(ValueError):
                camera.measure(bad)

    def test_rejects_incomplete_or_inconsistent_reference(self):
        with tempfile.TemporaryDirectory() as tmp:
            table = Path(tmp) / "wrong.txt"
            for bad in (np.zeros((33, 7)), np.full((34, 7), .5)):
                np.savetxt(table, bad)
                with self.assertRaises(ValueError):
                    camera.validate_reference(table)


if __name__ == "__main__":
    unittest.main()
