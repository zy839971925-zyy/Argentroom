# SPDX-License-Identifier: GPL-3.0-only
import unittest

import stock_report as s


class StockReportTest(unittest.TestCase):
    def setUp(self):
        self.key = ("stock", "paper", "0", "color_negative", "classic", "False", "False", "color")

        def row(lamp):
            r = dict(zip(s.META, self.key))
            if lamp:
                r["light"] = lamp
            else:
                for stage in ("fast", "preview"):
                    for metric in ("mean", "p95", "max"):
                        r[stage + "_" + metric + "_de00"] = "0.05"
            for name, count in zip(s.AREAS, s.COUNTS[lamp]):
                p = "source_" + name + "_"
                r[p + "n"] = r[p + "unclipped"] = str(count)
                r[p + "clips"] = "0"
                if name == "grey":
                    r["source_neutral_a"] = r["source_neutral_b"] = "0"
                else:
                    r[p + "dH"] = "-2.45" if count else ""
                    r[p + "valid"] = str(count)
            return r

        self.rows = [row(None)]
        self.lights = [row(lamp) for lamp in s.LAMPS]

    def run_case(self):
        return s.compact(self.rows, self.lights, {self.key})

    def test_lamp_subset_and_mask(self):
        r, = self.run_case()
        self.assertEqual(r["classic_A_green_dH"], "-2.45")
        self.assertEqual(r["classic_green_valid"], "19")
        self.lights[1]["source_green_valid"] = "3"
        with self.assertRaisesRegex(ValueError, "inconsistent lamp"):
            self.run_case()

    def test_rejects_nonfinite_and_duplicate(self):
        self.rows[0]["fast_max_de00"] = "nan"
        with self.assertRaisesRegex(ValueError, "outside"):
            self.run_case()
        self.rows[0]["fast_max_de00"] = "0.07"
        self.lights.append(self.lights[0])
        with self.assertRaisesRegex(ValueError, "Duplicate"):
            self.run_case()

    def test_rejects_impossible_counts(self):
        self.rows[0]["source_skin_clips"] = "1"
        with self.assertRaisesRegex(ValueError, "count"):
            self.run_case()

    def test_rejects_fake_hue(self):
        self.lights[0]["source_skin_dH"] = "0"
        with self.assertRaisesRegex(ValueError, "hue"):
            self.run_case()

    def test_coverage_of_checked_in_table(self):
        stocks = list(s.read(s.fm.ROOT / "docs/data/colour-audit.csv"))
        expected = s.expected()
        self.assertEqual(len(stocks), len(set(r["film"] for r in stocks)))
        self.assertEqual({r["film"] for r in stocks}, {k[0] for k in expected})
        for row in stocks:
            keys = [k for k in expected if k[0] == row["film"]]
            self.assertEqual(int(row["routes"]), len(keys))
            self.assertEqual(row["output"], "direct" if keys[0][2] == "1" else keys[0][1])
            self.assertEqual(row["channels"], keys[0][-1])
            if row["channels"] == "bw":
                self.assertFalse(any(v for k, v in row.items() if k.endswith("_dH")))
            else:
                for intent in s.INTENTS:
                    n = int(row[intent + "_green_valid"])
                    clips = int(row[intent + "_green_clips"])
                    self.assertLessEqual(n + clips, 19)
                    self.assertEqual(n > 0, bool(row[intent + "_green_dH"]))


if __name__ == "__main__":
    unittest.main()
