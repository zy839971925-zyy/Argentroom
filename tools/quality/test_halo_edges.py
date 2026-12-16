# SPDX-License-Identifier: GPL-3.0-only
"""Fast, offline checks of chart geometry and paired-profile integrity."""
import csv
from dataclasses import asdict
import io
import json
from pathlib import Path
import tempfile
import unittest

import numpy as np

import halo_edges as chart
import halo_report as report


class HaloTests(unittest.TestCase):
    def test_canonical_sets(self):
        quick = {c.name for c in chart.cases()}
        extended = {c.name for c in chart.cases(True)}
        all_names = [c.name for c in chart.cases(True, True)]
        self.assertEqual((len(quick), len(extended), len(all_names)), (23, 71, 75))
        self.assertTrue(quick < extended < set(all_names))

    def test_ramp_foot_reaches_flat_ground(self):
        for ramp in (0., .007, .035, .08):
            trial = chart.Case("edge", ramp=ramp)
            image = io.BytesIO()
            chart.generate(image, trial)
            x, y, r = trial.origin
            field = np.frombuffer(image.getbuffer(), dtype=np.float32).reshape(*trial.shape, 3)
            row = field[y, x+r:, 0]
            foot = max(1, int(np.ceil(trial.width * ramp / 2)))
            self.assertTrue(np.all(row[foot:] == np.float32(trial.floor)))
            self.assertGreater(row[foot-1], trial.floor)

    def test_rise_starts_outside_source_not_inside_lamp(self):
        offsets = np.arange(-1, 8)
        rgb = np.zeros((len(offsets), 3))
        rgb[:, 0] = [0., 247., 0., 77., 73., 66., 63., 62., 61.]
        self.assertEqual(chart.measure(offsets, rgb, 1)["inner_rise"], 77.)
        self.assertEqual(chart.measure(offsets, rgb, 2)["inner_rise"], 0.)

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.d = Path(self.tmp.name)
        self.case = chart.Case("off", width=96, ev=-1)
        self.suite = {"off": self.case}
        self.identity = {"executable": "a"*64, "tests": {"off": asdict(self.case)}}
        self.write_identity()
        d = np.arange(-4, self.case.width // 6 + 1)
        rgb = np.full((len(d), 3), 22.)
        summary = dict(name="off", first_flat=1, **chart.measure(d, rgb, 1), source_sha256="b"*64)
        with (self.d / "summary.csv").open("w", newline="") as stream:
            writer = csv.DictWriter(stream, fieldnames=list(summary))
            writer.writeheader()
            writer.writerow(summary)
        with (self.d / "profiles.csv").open("w", newline="") as stream:
            writer = csv.writer(stream)
            writer.writerow(["name", "distance_px", "r", "g", "b"])
            writer.writerows(("off", x, *row) for x, row in zip(d, rgb))

    def write_identity(self):
        (self.d / "cases.json").write_text(json.dumps(self.identity))

    def read(self):
        return report.read([self.d], self.suite)[1]

    def test_same_control_matches(self):
        values = self.read()
        self.assertEqual(list(report.compare(values, values, self.suite))[0]["changed_samples"], 0)

    def test_no_duplicate_or_missing_runs(self):
        with self.assertRaisesRegex(ValueError, "Duplicate trial"):
            report.read([self.d, self.d], self.suite)
        with self.assertRaisesRegex(ValueError, "Incomplete suite"):
            report.read([], self.suite)

    def test_no_different_system_or_source(self):
        values = self.read()
        other = {"off": ("c" * 64, *values["off"][1:])}
        with self.assertRaisesRegex(ValueError, "Different source"):
            list(report.compare(values, other, self.suite))
        self.identity["tests"]["off"]["ev"] = 4
        self.write_identity()
        with self.assertRaisesRegex(ValueError, "Unexpected parameters"):
            self.read()

    def test_no_silent_control_changes_or_tampered_profiles(self):
        old, changed = self.read(), self.read()
        changed["off"][2][0, 1] += .002
        with self.assertRaisesRegex(ValueError, "Changed control"):
            list(report.compare(old, changed, self.suite))
        file = self.d / "profiles.csv"
        data = file.read_text()
        file.write_text(data.replace("off,1,22.0,", "off,1,20.0,"))
        with self.assertRaisesRegex(ValueError, "Wrong r1"):
            self.read()
        file.write_text("\n".join(data.splitlines()[:-1]))
        with self.assertRaisesRegex(ValueError, "short profile"):
            self.read()


if __name__ == "__main__":
    unittest.main()
