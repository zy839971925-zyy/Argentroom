# SPDX-License-Identifier: GPL-3.0-only
from pathlib import Path
import unittest

import history_pair as pair


class BetweenVersionsTest(unittest.TestCase):
    def test_identical_render_body_and_settings_down_to_the_intent_block(self):
        current = Path(pair.pp.__file__).with_suffix(".cpp").read_text()
        legacy = pair.common_source()
        self.assertEqual(current.split("    using In =", 1)[0],
                         legacy.split('    if (intent != "classic")', 1)[0])
        self.assertNotIn("InputGamutCompress", legacy)
        self.assertNotIn("OutputGamutCompress", legacy)
        self.assertEqual(legacy.split("    for (int pass =", 1)[1],
                         current.split("    for (int pass =", 1)[1])
        self.assertEqual(list(pair.ORDER), ["before", "after", "after", "before"])

    def test_rejects_unstable_wrong_backend_or_partial_pairs(self):
        row = dict(polls=1, wall_s=2, cpu_s=1, hash="1234",
                   trace=dict(schema="spk.stage_timings.v1", native_outcome="ok"))
        first = {**row, "pass": 0}
        warm = {**row, "pass": 1}
        pair.validate([first, warm])
        for bad in ([first], [warm, first], [first, dict(warm, cpu_s=0)],
                    [first, dict(warm, hash="f00d")],
                    [first, dict(warm, trace=dict(row["trace"], gpu_scan=dict(engaged=True)))]):
            with self.assertRaises(ValueError):
                pair.validate(bad)
