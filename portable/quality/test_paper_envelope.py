# SPDX-License-Identifier: GPL-3.0-only
"""No private readings; only shipped paper profiles and a deliberately incomplete folder."""
import json
from pathlib import Path
import tempfile
import unittest

import numpy as np

import paper_envelope as paper


class ReflectivePaperTest(unittest.TestCase):
    def test_print_toe_is_not_zeroed_like_a_transparency(self):
        for p in paper.STOCKS:
            with self.subTest(paper=p):
                src = paper.fm.ASSETS / "profiles" / (p + ".json")
                model, span = paper.paper(src)
                table = np.asarray(json.loads(src.read_text())["data"]["density_curves"], np.float32)
                self.assertEqual(model.stock, p)
                self.assertTrue((span[0] < 0).all())
                np.testing.assert_array_equal(span, [table.min(axis=0), table.max(axis=0)])
                xyz, _ = model.xyz(span)
                self.assertTrue((xyz[0] > xyz[1]).all())

    def test_slide_and_negative_are_not_paper_and_missing_lots_are_not_ignored(self):
        for name in ("kodak_kodachrome_25", "kodak_portra_400"):
            with self.assertRaises(ValueError):
                paper.paper(paper.fm.ASSETS / "profiles" / (name + ".json"))
        with tempfile.TemporaryDirectory() as folder:
            with self.assertRaises(ValueError):
                paper.run(Path(folder), 1)


if __name__ == "__main__":
    unittest.main()
