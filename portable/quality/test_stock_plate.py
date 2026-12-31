# SPDX-License-Identifier: GPL-3.0-only
import csv
from pathlib import Path
from tempfile import TemporaryDirectory
import xml.etree.ElementTree as tree
import unittest

import numpy as np

import stock_chips as c
import stock_plate as p


DATA = p.ROOT / "docs/data/stock-chips.csv"
SVG = p.ROOT / "docs/images/stock-plate.svg"


class ContactStripTest(unittest.TestCase):
    def test_rounding_at_display_only(self):
        keys = [("linear", n, "") for n in reversed(c.PATCHES)] + [("D65", "leaf", "")]
        rgb = np.array([[n / 255, .5, n - 1] for n in range(6)])
        self.assertEqual(c.triplets(keys, rgb), "0480ff 0380ff 0280ff 018000 008000")
        self.assertEqual(rgb[-1, -1], 4)
        with self.assertRaises(ValueError):
            c.triplets(keys[1:], rgb[1:])
        with self.assertRaises(ValueError):
            c.triplets(keys + keys[:1], np.vstack([rgb, rgb[:1]]))
        rgb[0, 0] = np.nan
        with self.assertRaises(ValueError):
            c.triplets(keys, rgb)

    def test_checked_in_figure_and_counts(self):
        rows, stocks = p.read(DATA)
        self.assertEqual((len(rows), sum(int(r["common"]) for r in rows.values())), (103, 1409))
        self.assertEqual([sum(int(r[k + "_clips"]) for r in rows.values()) for k in c.DISPLAY],
                         [546, 0, 0, 0])
        body = p.plate(rows, stocks, p.EXAMPLES)
        self.assertEqual(SVG.read_text(encoding="utf-8"), body)
        tree.fromstring(body)
        with self.assertRaises(ValueError):
            p.plate(rows, stocks, ["lab_altitude_d"] * 2)
        # Never confuse a clipped population with the shared hue support.
        self.assertEqual(rows["lab_altitude_d"]["common"], "3")

    def test_rejects_incompatible_records(self):
        with TemporaryDirectory() as directory:
            path = Path(directory) / "fixture.csv"
            with DATA.open(encoding="utf-8", newline="") as fp:
                rows = list(csv.DictReader(fp))
            for changes in [dict(common=20), dict(medium="direct"), dict(classic_h="nan"),
                            dict(common=1), dict(classic_clips=19), dict(studio_chips="url(bad)"),
                            dict(source="000000 " * 4 + "111111")]:
                with self.subTest(changes=changes):
                    with path.open("w", encoding="utf-8", newline="") as fp:
                        w = csv.DictWriter(fp, list(rows[0]))
                        w.writeheader()
                        w.writerow({**rows[0], **changes})
                        w.writerows(rows[1:])
                    with self.assertRaises(ValueError):
                        p.read(path)


if __name__ == "__main__":
    unittest.main()
