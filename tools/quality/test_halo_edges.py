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

    def test_sweep_is_disjoint_and_changes_only_strength_within_each_leg(self):
        all_cases = list(chart.cases(True, True, True))
        self.assertEqual(len(set(c.name for c in all_cases)), 115)
        samples = [c for c in all_cases if c.name.startswith("weak")]
        self.assertEqual(len(samples), 40)
        for ev, level in ((0, 1.), (4, .2)):
            leg = [c for c in samples if c.ev == ev]
            self.assertEqual(len(leg), 20)
            self.assertIn(20, [c.amount for c in leg])
            self.assertTrue(all(a.amount < b.amount for a, b in zip(leg, leg[1:])))
            for c in leg:
                self.assertEqual(c, chart.Case(c.name, ev=ev, level=level, amount=c.amount))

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

    def test_fade_is_not_a_radius_and_faint_tails_are_not_zero_width(self):
        profile = np.tile([30., 40., 50.], (21, 1))
        profile[:11, 0] += np.arange(100., -1., -10.)
        self.assertAlmostEqual(report.outer_fade(profile), 8.)
        self.assertIsNone(report.outer_fade(profile * .1))
        self.assertIsNone(report.outer_fade(profile[:6]))

    def test_outer_excludes_only_the_first_three_flat_samples(self):
        source, stats, rgb, foot = self.read()["off"]
        target = chart.Case("on", width=96, ev=0)
        changed = rgb.copy()
        changed[5:9, 0] += 120.
        before = {"on": (source, stats, rgb, foot)}
        after = {"on": (source, stats, changed, foot)}
        out = list(report.compare(before, after, {"on": target}))[0]
        self.assertEqual(out["changed_samples"], 4)
        self.assertEqual(out["outer_changed_samples"], 1)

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
