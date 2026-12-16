# SPDX-License-Identifier: GPL-3.0-only
import csv
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

import light_summary as report


class LightSummaryTest(unittest.TestCase):
    def setUp(self):
        area = tempfile.TemporaryDirectory()
        self.addCleanup(area.cleanup)
        self.paths = [Path(area.name) / name for name in ("scene", "camera", "paper")]
        mock = patch.object(report, "routes", return_value=(
            {"stock": {"channelModel": "color"}, "slide": {"channelModel": "color"}},
            [], [("stock", "paper", 0, None), ("slide", "", 1, None)]))
        mock.start()
        self.addCleanup(mock.stop)
        self.data = []
        for mode in range(3):
            series = []
            for film, medium, e in (("stock", "paper", 0), ("stock", "paper", 1), ("slide", "direct", 0)):
                if mode == 2 and medium == "direct":
                    continue
                for intent in (["classic", "studio", "observer", "balanced"] if not mode else ["balanced"]):
                    for link in ([0, 1] if mode == 1 else [0]):
                        for x in ([-6, *range(-3, 4), 6], range(-3, 4), [-4, -1, 0, 1, 4])[mode]:
                            series.append(dict(film=film, medium=medium, edr_requested=e, intent=intent,
                                               link=link, link_peak=0, thirds=x, quarters=x, gray_L=50 + x,
                                               gray_dL=x, green_h=x, green_common=8))
            self.data.append(series)

    def read(self):
        for path, series in zip(self.paths, self.data):
            with path.open("w", newline="") as fp:
                w = csv.DictWriter(fp, fieldnames=list(series[0]))
                w.writeheader()
                w.writerows(series)
        return report.build(*self.paths)

    def test_joins_on_stock_route_and_edr_not_row_order(self):
        self.data[1].reverse()
        slide, first, last = self.read()
        self.assertEqual("", slide["paper_gray_dL"])
        self.assertEqual(1, last["edr_requested"])
        self.assertEqual("3.000", first["linked_gray_dL"])
        self.assertEqual("1.000", first["paper_gray_dL"])

    def test_missing_duplicate_nonfinite_leaking_and_reversed_series_fail(self):
        self.data[0].append(self.data[0][0])
        with self.assertRaisesRegex(ValueError, "Duplicate"):
            self.read()
        self.data[0].pop()
        for mode, col, value, message in (
            (0, "green_h", float("nan"), "Nonfinite"),
            (1, "link_peak", .2, "leakage"),
            (1, "green_common", 5, "masks"),
            (2, "gray_L", -1, "reversed"),
        ):
            old = self.data[mode][-1][col]
            self.data[mode][-1][col] = value
            with self.assertRaisesRegex(ValueError, message):
                self.read()
            self.data[mode][-1][col] = old
        self.data[0].pop()
        with self.assertRaisesRegex(ValueError, "Incomplete"):
            self.read()


if __name__ == "__main__":
    unittest.main()
