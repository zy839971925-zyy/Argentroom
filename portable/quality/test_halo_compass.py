# SPDX-License-Identifier: GPL-3.0-only
"""Sampling geometry: count rays, not taps or tile maxima."""
import unittest

import numpy as np

import halo_compass as compass


class Compass(unittest.TestCase):
    def test_strength_control_selects_once_then_follows_the_same_ray(self):
        from halo_control import residuals

        taps = {(dose, usm): np.zeros((3, 5, 3)) for dose in (0, 1, 100) for usm in (0, 1)}
        taps[0, 1][0, 1, 0] = 9.  # > 5 only in the negative control
        taps[100, 1][1, 1, 0] = 11.
        taps[100, 0][1, 1, 0] = 6.  # exactly 5 excess, not greater
        taps[100, 1][2, 1, 0] = 8.
        taps[1, 1][2, 0, 1] = 2.  # black requires *all* channels
        rows = list(residuals(taps))
        self.assertEqual([r[:4] for r in rows],
                         [(2, 0, 0., 1), (2, 1, 0., 0), (2, 100, 8., 1)])

    def test_radial_dark_side_never_wraps_or_crosses_another_source(self):
        rgb, outside, names = compass.target()
        self.assertEqual((len(names), len(set(names))), (24, 24))
        self.assertEqual(rgb.shape, (512, 768, 3))
        rays = list(compass.spokes(rgb, outside))
        self.assertEqual(len(rays), 8)
        self.assertEqual(sum(len(ids) for _, _, _, ids in rays), 4604)
        self.assertEqual(set(np.concatenate([ids for _, _, _, ids in rays])), set(range(24)))
        for direction, y, x, ids in rays:
            self.assertEqual(y.shape, (len(ids), 5))
            self.assertEqual(x.shape, (len(ids), 5))
            self.assertTrue((x >= 0).all() and (x < rgb.shape[1]).all())
            self.assertTrue((y >= 0).all() and (y < rgb.shape[0]).all())
            dx, dy = compass.DIRECTIONS[direction]
            self.assertTrue((np.diff(x) == dx).all())
            self.assertTrue((np.diff(y) == dy).all())
            self.assertTrue((rgb[y, x] == np.float32(.003)).all())
            previous = rgb[y[:, 0] - dy, x[:, 0] - dx]
            self.assertTrue((previous > np.float32(.003)).any(axis=1).all())
            tiles = (y // compass.TILE)*len(compass.LEVELS) + x // compass.TILE
            self.assertTrue((tiles == ids[:, None]).all())

    def test_carriers_move_every_ray_with_the_unscaled_chart(self):
        base, rays, labels = compass.chart("768x512")
        for size in ("4096x512", "768x6144"):
            rgb, samples, names = compass.chart(size)
            self.assertEqual(len(rays), len(samples))
            self.assertEqual(names, labels)
            w, h = map(int, size.split("x"))
            self.assertEqual(rgb.shape, (h, w, 3))
            x, y = (w - 768) // 2, (h - 512) // 2
            self.assertTrue(np.array_equal(rgb[y:y+512, x:x+768], base))
            for (a, ay, ax, i), (b, by, bx, j) in zip(rays, samples):
                self.assertEqual(a, b)
                self.assertTrue(np.array_equal(i, j))
                self.assertTrue(np.array_equal(by, ay + y))
                self.assertTrue(np.array_equal(bx, ax + x))

    def test_response_is_signed_and_differences_are_on_one_ray(self):
        frame = np.zeros((2, 5, 3))
        frame[0, :, 0] = np.array([0., 77., 73., 68., 52.]) / 255.
        frame[1, :, 0] = np.array([100., 64., 45., 27., 4.]) / 255.
        y, x = np.indices(frame.shape[:2])
        actual = compass.responses(frame, [(0, y, x, np.array([0, 0]))])
        np.testing.assert_allclose(actual, [[77, -4, -5, -16], [-36, -19, -18, -23]], atol=1.e-6)


if __name__ == "__main__":
    unittest.main()
