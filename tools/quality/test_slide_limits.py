# SPDX-License-Identifier: GPL-3.0-only
"""Limits of a positive model are independent of RGB output-gamut choices."""
from pathlib import Path
import tempfile
import unittest

import numpy as np

import film_matrix as fm
import slide_limits as sweep
import status_a_focus as hd


class SlideLimits(unittest.TestCase):
    def test_extrapolation_is_not_a_new_source_observation(self):
        rows = sweep.catalogue()
        self.assertEqual(31, len(rows))
        self.assertTrue(all(int(r["rows"]) == 256 for r in rows))
        flagged = [r for r in rows if r["last_above"]]
        self.assertEqual(["kodak_kodachrome_25"], [r["stock"] for r in flagged])
        self.assertEqual((38, 55), (flagged[0]["last_above"], flagged[0]["valid"]))
        self.assertTrue(float(flagged[0]["first_above_logH"]) > .90)
        self.assertGreater(float(flagged[0]["peak_y"]), 1.10)

    def test_shared_response_respects_axis_and_missing_bands(self):
        sensor = np.full((41, 3), 1e-8)
        sensor[8:23] = 1
        path = fm.ASSETS / "profiles" / "kodak_kodachrome_25.json"
        x, coverage, measure = hd.response(path, sensor)
        self.assertTrue((coverage < 1).all())
        exposed = measure(np.array([[x[-1]] * 3]))
        np.testing.assert_allclose(exposed[0], exposed[0, 0])
        with self.assertRaises(ValueError):
            measure(np.array([[x[-1] + .1] * 3]))
        with self.assertRaises(ValueError):
            hd.response(path, np.ones((41, 3)))

    def test_flatten_bezier_does_not_skip_extrema(self):
        x, y = hd.flatten([("l", (0, 1), (1, 1)), ("c", (1, 1), (2, 3), (3, 3), (4, 1))])
        self.assertAlmostEqual(2.5, np.max(y))
        self.assertAlmostEqual(2.5, x[np.argmax(y)])
        with self.assertRaises(ValueError):
            hd.flatten([("l", (0, 0), (2, 2)), ("l", (2, 2), (.2, .5))])

    def test_instrument_rejects_an_unverified_or_malformed_sensor(self):
        with tempfile.TemporaryDirectory() as tmp:
            p = Path(tmp) / "instrument.csv"
            p.write_text("nm,r,g,b\n" + "".join(f"{n},1,1,1\n" for n in range(380, 781, 10)))
            with self.assertRaisesRegex(ValueError, "worksheet"):
                hd.read_weights(p)
            p.write_text("nm,r,g,b\n380,1,1,1\n")
            with self.assertRaisesRegex(ValueError, "380"):
                hd.read_weights(p)


if __name__ == "__main__":
    unittest.main()
