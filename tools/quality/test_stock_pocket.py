# SPDX-License-Identifier: GPL-3.0-only
"""Read back the phone proof book; no renderer, photo or scientific Python needed."""
import json
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

import stock_plate as plate
import stock_pocket as pocket


class ReferencePocketTest(unittest.TestCase):
    def test_reader_and_published_data_agree_for_every_route(self):
        book = json.loads(pocket.build())
        self.assertEqual(pocket.OUT.read_text(encoding="utf-8"), pocket.compact(book) + "\n")
        reader = pocket.ROOT / "app/src/main/java/com/argentroom/app/look/GreenProofs.kt"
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
