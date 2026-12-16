# SPDX-License-Identifier: GPL-3.0-only
from pathlib import Path
from tempfile import TemporaryDirectory
from types import SimpleNamespace
import unittest
from unittest import mock

import numpy as np

import foliage_photo as subject


class LeafDevelopmentTest(unittest.TestCase):
    def test_all_twelve_frames_share_support_but_not_cache_keys(self):
        ref = np.broadcast_to([.22, .66, .28], (40, 40, 3)).copy()
        runs = []

        def render(_, directory, raw, meta, leg, cache):
            pct = meta["dir_percent"]
            self.assertIn(pct, directory.name)
            self.assertTrue(cache)
            self.assertEqual((meta["paper"], meta["direct"], meta["texture"]),
                             ("kodak_2383", 0, "clean"))
            runs.append((directory.name, leg))
            plate = ref.copy()
            if (pct, leg) == ("50", "preview"):
                plate[8, 5, 0] = 1.
            return plate, [], {}

        with TemporaryDirectory() as temp, mock.patch.object(subject.photo, "render", render):
            args = SimpleNamespace(threads=1, keep=Path(temp), box=8, without_sharpening=False)
            rows = list(subject.development(Path(__file__), Path(temp), args,
                                            "cinestill_800t", "balanced", "kodak_2383", b"", ref))
            args.without_sharpening = True
            soft = list(subject.development(Path(__file__), Path(temp), args,
                                            "cinestill_800t", "balanced", "kodak_2383", b"", ref))
        self.assertEqual(len(set(runs)), 24)
        self.assertTrue(all(r["sharpening"] == 0 for r in soft))
        self.assertTrue(all(r["sharpening"] == 1 for r in rows))
        self.assertEqual([r["dir_percent"] for r in rows], ["100", "75", "50", "off"])
        for r in rows:
            self.assertEqual(r["source_green"], 1600)
            self.assertEqual(r["exact_green_n"], 1599)
            self.assertEqual(r["fast_green_n"], 1599)
            self.assertEqual(r["preview_green_n"], 1599)
            self.assertEqual(r["fast_over1"], 0)
        self.assertEqual(rows[2]["preview_over1"], 1)

    def test_linear_box_is_not_encoded_average_and_alpha_is_ignored(self):
        raw = bytes([0, 0, 0, 255, 255, 255, 255, 255, 0, 0, 0, 255, 255, 255, 255, 255])
        rgb = subject.source_rgb(raw, 2, 2, 2)
        np.testing.assert_allclose(rgb, .735356983, atol=1e-6)
        with self.assertRaises(ValueError):
            subject.source_rgb(raw, 2, 2, 3)


if __name__ == "__main__":
    unittest.main()
