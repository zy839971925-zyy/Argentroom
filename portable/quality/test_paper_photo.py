# SPDX-License-Identifier: GPL-3.0-only
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

import numpy as np

import paper_photo as study


class PairedPhoto(unittest.TestCase):
    def test_six_render_mask_excludes_a_new_clip_and_keys_both_paper_packs(self):
        ref = np.broadcast_to([.21, .5, .24], (40, 40, 3)).copy()
        runs = []

        def draw(_, directory, raw, meta, mode, cache):
            self.assertIn(meta["paper"], directory.name)
            self.assertEqual((0, "balanced", "clean"), (meta["direct"], meta["intent"], meta["texture"]))
            self.assertTrue(cache)
            runs.append((meta["paper"], mode, meta["filters"]))
            frame = ref.copy()
            if (meta["paper"], mode) == ("lab_lumen_40", "preview"):
                frame[5, 5] = 1.
            return frame, None, None

        with TemporaryDirectory() as tmp, patch.object(study.photo, "render", draw):
            results = list(study.matched(Path(__file__), Path(tmp), b"CC0", ref,
                                         "kodak_portra_400", resume=True))
        self.assertEqual(6, len(set(runs)))
        self.assertEqual(1, len({f for _, _, f in runs}))
        self.assertEqual(list(study.panel.PAPERS), [r["paper"] for r in results])
        for r in results:
            self.assertEqual(1600, r["source_green"])
            for mode in study.panel.MODES:
                self.assertEqual(1599, r[mode + "_green_n"])
                self.assertEqual(0., r[mode + "_green_h"])
        self.assertEqual(0, results[0]["preview_gt1"])
        self.assertEqual(1, results[1]["preview_gt5"])
        self.assertEqual(1, results[1]["preview_green_clips"])


if __name__ == "__main__":
    unittest.main()
