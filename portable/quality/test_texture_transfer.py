# SPDX-License-Identifier: GPL-3.0-only
import json
from pathlib import Path
import tempfile
import unittest

import numpy as np

import texture_transfer as xt


class TextureTransfer(unittest.TestCase):
    def test_moments_and_complete_blocks_include_strip_seams(self):
        y, x = np.indices((131, 129))
        clean = np.broadcast_to(np.take([.2, .5, .8], x % 3)[..., None], (131, 129, 3))
        signal = ((x+y) % 2 * 2 - 1)*.02
        exact = clean + signal[..., None]
        fast = clean - .75*signal[..., None]
        rows = xt.describe(clean, clean, exact, fast)
        first = rows[0]
        self.assertEqual(first["n"], 131*129)
        self.assertAlmostEqual(first["exact_sigma"], signal.std())
        self.assertAlmostEqual(first["sigma_ratio"], .75)
        self.assertAlmostEqual(first["exact_mean_shift"], signal.mean())
        self.assertAlmostEqual(first["residual_correlation"], -1)
        for leg in ("exact", "fast"):
            for direction in ("x", "y"):
                self.assertAlmostEqual(first[f"{leg}_lag1_{direction}"], -1)
        self.assertAlmostEqual(first["active_pair_rms"], .035)
        self.assertAlmostEqual(first["residual_pair_rms"], .035)
        self.assertEqual(first["clean_pair_rms"], 0)
        by_size = {r["cell"]: r for r in rows if r["group"] == "all"}
        self.assertEqual(by_size[64]["n"], 4)
        self.assertEqual(by_size[4]["n"], 32*32)
        self.assertEqual(by_size[16]["n"], 8*8)
        self.assertLess(by_size[16]["active_pair_rms"], 1.e-7)

    def test_constant_region_is_not_a_perfect_match_by_correlation(self):
        f = np.full((33, 33, 3), .5)
        rows = xt.describe(f, f, f, f)
        self.assertEqual([r["group"] for r in rows], ["all", "all", "all", "mid"])
        self.assertIsNone(rows[0]["residual_correlation"])
        self.assertIsNone(rows[0]["sigma_ratio"])
        bad = f.copy()
        bad[0, 0, 2] = np.nan
        with self.assertRaises(ValueError):
            xt.describe(f, f, f, bad)
        with self.assertRaises(ValueError):
            xt.describe(f, f, f, bad[:-1])

    def test_opponent_sign_and_brightness_classes_are_locked_to_reference(self):
        clean = np.tile(np.linspace(.1, .9, 3)[None, :, None], (68, 1, 3))
        yellow = clean + [.05, .05, 0.]
        green = clean + [0., .06, 0.]
        for axis, exact, fast in (("yellow_vs_blue", .05, .03), ("green_vs_magenta", .025, .06)):
            result = xt.describe(clean, clean, yellow, green, axis=axis)
            self.assertEqual([r["group"] for r in result], ["all", "dark", "mid", "bright"])
            for row in result:
                self.assertEqual(row["axis"], axis)
                self.assertAlmostEqual(row["clean_fast_minus_exact"], 0.)
                self.assertAlmostEqual(row["exact_mean_shift"], exact)
                self.assertAlmostEqual(row["fast_mean_shift"], fast)
                self.assertAlmostEqual(row["active_fast_minus_exact"], fast - exact)

    def test_certificates_must_match_not_just_the_frame_size(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            for mode in ("clean", "grain"):
                p = root / mode
                p.mkdir()
                for leg in ("fast", "exact"):
                    frame = p/(leg+".f32")
                    np.full((32, 32, 3), .4, dtype=np.float32).tofile(frame)
                    meta = dict(schema=1, box=1, width=32, height=32, halo=2, passes=2, texture=mode,
                                colour_space="sRGB IEC61966-2.1")
                    traces = [{"pass": i, "hash": "same", "trace":{"native_outcome":"ok"}} for i in range(2)]
                    row = dict(protocol=meta, leg=leg, sha256=xt.digest(frame), traces=traces)
                    (p/(leg+".json")).write_text(json.dumps(row))
            def verify():
                return xt.measure(root/"clean", root/"grain")
            self.assertEqual(len(verify()), 4)
            path = root/"grain"/"exact.json"
            for mutate in (lambda r: r["protocol"].update(halo=1),
                           lambda r: r["traces"][0].update(hash="different"),
                           lambda r: r["traces"].pop(),
                           lambda r: r.update(sha256="broken")):
                bad = json.loads(json.dumps(row))
                mutate(bad)
                path.write_text(json.dumps(bad))
                with self.assertRaises(ValueError):
                    verify()


if __name__ == "__main__":
    unittest.main()
