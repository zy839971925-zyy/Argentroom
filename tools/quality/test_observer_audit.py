# SPDX-License-Identifier: GPL-3.0-only
import unittest

import numpy as np

import observer_audit as a


class ObserverAuditTest(unittest.TestCase):
    def test_both_illuminants_reproduce_neutrals(self):
        for light in ("D55", "T"):
            radiance, rgb, green = a.specimens(light)
            self.assertEqual(radiance.shape, (107, 81))
            self.assertGreater(len(green), 8)
            self.assertLessEqual(green.max(), 99)
            self.assertGreaterEqual(green.min(), 1)
            np.testing.assert_allclose(rgb[100:] / rgb[:1], np.outer(a.audit.NEUTRALS, np.ones(3)), atol=1e-8)

    def test_daylight_alignment_and_tungsten_both_target_cat16(self):
        # Independent derivation; a mere change of LUT chromaticity without
        # XYZ mass gain would fail the companion native constant-LUT test.
        T = a.read_constant(a.fm.CPP / "kernels/spectral_upsampling.cpp",
                            "kDaylightCat16", (3, 3))
        cmf = a.read_constant(a.fm.CPP / "model/spectral.cpp", "kCieCmf1931", (81, 3))
        for light in ("D55", "T"):
            spd, M = a.reference(light)
            white = a.colour.XYZ_to_xy(spd @ cmf)
            expected = a.colour.RGB_to_XYZ(np.eye(3), colourspace="ProPhoto RGB",
                illuminant=white, chromatic_adaptation_transform="CAT16",
                apply_cctf_decoding=False).T
            np.testing.assert_allclose(T @ M if light == "D55" else M, expected,
                                       rtol=0, atol=5e-7)

    def test_integral_is_exposure_relative_to_white_not_a_hue_rotation(self):
        radiance, _, _ = a.specimens("D55")
        sensitivity = np.full((81, 3), -20.0)
        indices = np.array([54, 33, 15])
        for i, j in enumerate(indices):
            sensitivity[j, i] = 0.0
        data = dict(wavelengths=list(range(380, 781, 5)), log_sensitivity=sensitivity)
        white = np.array([-.02, .01, .03])
        actual = a.integral(radiance, data, white)
        reference = np.log10(radiance[:, indices] / radiance[:1, indices]) + white
        np.testing.assert_allclose(actual, reference, atol=1e-9)
        np.testing.assert_allclose(a.centre(actual).sum(axis=-1), 0, atol=1e-12)

    def test_clipped_or_achromatic_greens_never_change_common_support(self):
        ref = np.array([[.15, .67, .24]] * 6)
        a1, b1 = ref.copy(), ref.copy()
        a1[0, 0] = 0
        b1[1, 1] = 1
        b1[2] = [.44] * 3
        ref[3, 1] = 1
        ref[4] = [.41] * 3
        measured = a.common_greens({"a": a1, "b": b1}, ref)
        self.assertEqual(measured["common_green_n"], 1)
        self.assertEqual(measured["reference_green_clips"], 1)
        self.assertAlmostEqual(measured["a_common_green_abs"], 0.)
        self.assertAlmostEqual(measured["b_common_green_bias"], 0.)
        a1[5] = [.32] * 3
        empty = a.common_greens({"a": a1, "b": b1}, ref)
        self.assertEqual(empty["common_green_n"], 0)
        self.assertIsNone(empty["b_common_green_abs"])

    def test_unknown_source_is_not_silently_daylight(self):
        with self.assertRaises(ValueError):
            a.reference("unregistered")


if __name__ == "__main__":
    unittest.main()
