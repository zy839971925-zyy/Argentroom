# SPDX-License-Identifier: GPL-3.0-only
"""Read back the phone proof book; no renderer, photo or scientific Python needed."""
import csv
import json
from unittest.mock import patch
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

import stock_plate as plate
import stock_pocket as pocket


class ReferencePocketTest(unittest.TestCase):
    def test_reader_and_published_data_agree_for_every_route(self):
        book = json.loads(pocket.build())
        self.assertEqual(2, book["schema"])
        with pocket.AUDIT.open(encoding="utf-8", newline="") as source:
            audit = {r["film"]: r for r in csv.DictReader(source) if r["channels"] == "color"}
        self.assertEqual(set(audit), set(book["films"]))
        self.assertEqual(pocket.OUT.read_text(encoding="utf-8"), pocket.compact(book) + "\n")
        reader = pocket.ROOT / "app/src/main/java/com/argentroom/app/look/catalog/GreenProofs.kt"
        self.assertIn('PER_PATH = "' + book["audit"] + '"', reader.read_text(encoding="utf-8"))
        self.assertIn('FIXTURE = "' + book["fixture"] + '"', reader.read_text(encoding="utf-8"))
        rows, _ = plate.read(pocket.DATA)
        self.assertEqual(len(rows), 103)
        self.assertEqual(rows.keys(), book["films"].keys())
        for key, sample in rows.items():
            paths = book["films"][key]
            self.assertEqual(sample["source"], book["source"])
            self.assertEqual(sample["medium"], paths["medium"])
            self.assertEqual(int(sample["common"]), paths["common"])
            self.assertEqual(4, len(paths["paths"]))
            for field, item in paths["paths"].items():
                self.assertEqual(sample[field + "_chips"], item["chips"])
                self.assertEqual(int(sample[field + "_clips"]), item["bounds"])
                angle = sample[field + "_h"]
                self.assertEqual(float(angle) if angle else None, item["angle"])
                route = audit[key]
                self.assertEqual(sample["medium"], route["output"])
                self.assertEqual(int(route[field + "_green_valid"]), item["available"])
                self.assertEqual(int(route[field + "_green_clips"]), item["bounds"])
                if item["available"] >= 3:
                    self.assertAlmostEqual(float(route[field + "_green_dH"]), item["ownAngle"], delta=.00051)
                else:
                    self.assertIsNone(item["ownAngle"])
                if item["available"] == paths["common"]:
                    self.assertEqual(item["angle"], item["ownAngle"])

    def test_green_population_can_change_direction_without_changing_a_recipe(self):
        c200 = json.loads(pocket.build())["films"]["fujifilm_c200"]
        balanced = c200["paths"]["balanced"]
        self.assertEqual((13, 18, 0), (c200["common"], balanced["available"], balanced["bounds"]))
        self.assertEqual((-2.67622, 2.012), (balanced["angle"], balanced["ownAngle"]))

    def test_rejects_changed_audit_route_even_after_digest_update(self):
        with TemporaryDirectory() as temp:
            path = Path(temp) / "audit.csv"
            rows = pocket.AUDIT.read_text(encoding="utf-8").splitlines()
            paired, _ = plate.read(pocket.DATA)
            for bad in (rows + [rows[1]], rows[:1] + rows[2:],
                        [rows[0], rows[1].replace("kodak_2383", "direct")] + rows[2:]):
                path.write_text("\n".join(bad) + "\n", encoding="utf-8")
                with self.assertRaisesRegex(ValueError, "per-path"):
                    pocket.populations(path, paired)
                with patch.object(pocket, "PER_PATH", pocket.file_hash(path)):
                    with self.assertRaises(ValueError):
                        pocket.populations(path, paired)

    def test_masks_and_rounded_medians_are_checked_separately(self):
        row = dict(common="2", film="test", x_h="", x_clips="1", x_chips="")
        audit = dict(x_green_valid="2", x_green_clips="1", x_green_dH="30")
        small = pocket.path_stats(row, audit, "x")
        self.assertIsNone(small["angle"])
        self.assertIsNone(small["ownAngle"])
        row.update(common="3", x_h="30.00049")
        audit.update(x_green_valid="3")
        self.assertEqual(30.00049, pocket.path_stats(row, audit, "x")["ownAngle"])
        for override in (dict(x_green_valid="2"), dict(x_green_valid="19"), dict(x_green_clips="0"),
                         dict(x_green_dH="NaN"), dict(x_green_dH="181"), dict(x_green_dH="-30")):
            with self.assertRaises(ValueError):
                pocket.path_stats(row, {**audit, **override}, "x")

    def test_engine_readback_detects_either_population_going_stale(self):
        key = "fujifilm_c200"
        sample = json.loads(pocket.build())["films"][key]
        actual = dict(film=key, common=sample["common"], medium=sample["medium"])
        stats = {}
        for name, r in sample["paths"].items():
            actual[name + "_h"] = str(r["angle"])
            actual[name + "_chips"] = r["chips"]
            actual[name + "_clips"] = r["bounds"]
            stats[name] = dict(green_n=19, green_valid=r["available"],
                               green_clips=r["bounds"], green_dH=r["ownAngle"])
        pocket.compare_route(sample, actual, stats)
        for k, v in (("balanced_h", "0"), ("common", 18), ("balanced_clips", 1),
                     ("observer_chips", ""), ("medium", "direct")):
            with self.assertRaises(ValueError):
                pocket.compare_route(sample, {**actual, k: v}, stats)
        for k, v in (("green_valid", 13), ("green_dH", -2.67622), ("green_clips", 3)):
            changed = {**stats, "balanced": {**stats["balanced"], k: v}}
            with self.assertRaises(ValueError):
                pocket.compare_route(sample, actual, changed)

    def test_rejects_stale_emulsion_paper_or_unreviewed_chip(self):
        with TemporaryDirectory() as temp:
            path = Path(temp) / "copy.json"
            for name in ("cinestill_800t", "kodak_2383"):
                meta = json.loads(pocket.NOTES.read_text(encoding="utf-8"))
                meta["profiles"][name]["sha256"] = "0" * 64
                path.write_text(json.dumps(meta), encoding="utf-8")
                with self.assertRaisesRegex(ValueError, name):
                    pocket.build(notes=path)
            table = pocket.DATA.read_text(encoding="utf-8")
            path.write_bytes(table.replace("\n", "\r\n").encode())
            self.assertEqual(pocket.FIXTURE, pocket.file_hash(path))
            path.write_text(table.replace("647000", "647010", 1), encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "native probe"):
                pocket.build(table=path)


if __name__ == "__main__":
    unittest.main()
