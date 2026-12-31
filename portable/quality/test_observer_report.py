# SPDX-License-Identifier: GPL-3.0-only
import unittest

import observer_report as r


def sample(label="CIE2017"):
    n, g, _ = r.SPLITS[label]
    row = dict(dataset=label, film="f", paper="p", direct="0", reference="D55",
               scanner="oklch", samples=str(n), green_samples=str(g), common_green_n=str(g - 2),
               reference_green_clips="1", peak_change_ev=".395", neutral_delta_ev="1e-7",
               fast_max_layer_ev=".000003", fast_fit_max_de00=".03")
    for tag in r.PATHS:
        for k, v in (("green_valid", str(g)), ("green_clipped", "1"), ("green_rms_ev", "0.4"),
                     ("mean_de00", "2"), ("p95_de00", "7"), ("common_green_bias", "-3.1"),
                     ("common_green_abs", "5.2")):
            row[tag + "_" + k] = v
    return row


class ObserverReportTest(unittest.TestCase):
    routes = {"f": ("p", "0", "D55")}

    def test_splits_do_not_pool(self):
        out = r.collect([[sample(k)] for k in reversed(r.SPLITS)], self.routes)
        self.assertEqual(len(out), 4)
        self.assertEqual(out["CIE2017"][0]["common"], 12)
        self.assertEqual(out["Morimoto-2021-validation"][0]["common"], 32)
        self.assertEqual(out["Morimoto-2021-leaves"][0]["common"], 29)

    def test_incomplete_duplicate_mixed(self):
        for bad in ([], [[sample()]], [[sample(), sample()]],
                    [[sample(), sample("Morimoto-2021-validation")]],
                    [[sample()], [sample()]], [[]]):
            with self.assertRaises(ValueError):
                r.collect(bad, self.routes)

    def test_bad_routes_and_mismatched_denominators(self):
        for invalid in (dict(paper="other"), dict(reference="T"), dict(direct="1"), dict(scanner="aces"),
                        dict(samples="20"), dict(green_samples="1"), dict(common_green_n="14"),
                        dict(fit_green_clipped="4"), dict(xy_green_valid="3"), dict(fit_common_green_abs="-1"),
                        dict(legacy_common_green_abs="0.5"), dict(legacy_common_green_bias="nan"),
                        dict(fast_fit_max_de00="inf"), dict(neutral_delta_ev=".02"), dict(peak_change_ev=".406")):
            with self.subTest(invalid=invalid), self.assertRaises(ValueError):
                r.checked({**sample(), **invalid}, self.routes["f"])

    def test_no_valid_hue_is_not_zero_degrees(self):
        row = dict(sample(), common_green_n="0")
        with self.assertRaises(ValueError):
            r.checked(row, self.routes["f"])
        for tag in r.PATHS:
            row[tag + "_common_green_abs"] = row[tag + "_common_green_bias"] = ""
        self.assertIsNone(r.checked(row, self.routes["f"])["fit_abs"])
