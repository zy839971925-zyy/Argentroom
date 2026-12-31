"""Common-mask and holdout checks for optional paper proofs."""
from __future__ import annotations

import json
import unittest
from unittest.mock import patch

import numpy as np

import proof_strip as p


class ProofTest(unittest.TestCase):
    def test_different_clipped_patches_do_not_advantage_a_paper(self):
        green = [.21, .56, .31]
        # Third sample is low-chroma in one print and excluded for both.
        ref = np.array([green] * 4)
        papers = {
            "a": np.array([[0., .62, .17], green, green, green]),
            "b": np.array([green, [.3, 1., .55], [.31, .31, .31], green]),
        }
        result = p.summarize(np.array(["green"] * len(ref)), ref, papers, ["green"])
        for m in result.values():
            self.assertEqual(m["green_n"], 1)
            self.assertEqual(m["green_clips"], 1)
            self.assertAlmostEqual(m["green_abs"], 0)

    def test_no_recommendation_without_enough_evidence(self):
        limited = {"green_n": 9}
        self.assertIn("few", p.reject(limited, {}))

    def test_paper_changes_have_guardrails(self):
        a = {name + "_" + key: val for name in p.GROUPS
             for key, val in (("n", 12), ("clips", 1), ("abs", 12.), ("c", .94), ("l", 0.))}
        a.update(green_h=-11., neutral_span=90., neutral_ab=2., neutral_ab_max=3.)
        b = dict(a, green_h=-2., green_abs=3.)
        self.assertFalse(p.reject(a, b))
        for key, val in (("green_h", 9.), ("green_abs", 10.), ("skin_abs", 16.),
                         ("yellow_abs", 15.), ("grey_clips", 3), ("neutral_ab_max", 10.),
                         ("neutral_span", 60.), ("green_c", .65), ("skin_l", 12.)):
            with self.subTest(key=key):
                self.assertTrue(p.reject(a, {**b, key: val}))
        self.assertTrue(p.reject(dict(a, green_h=-3.), b))
        self.assertTrue(p.reject(dict(a, green_h=9.), b))

    def test_route_book_does_not_promote_lab_prints_or_change_default_stock(self):
        book = json.loads(p.BOOK.read_text())
        self.assertEqual(book["schema"], p.SCHEME)
        stocks, papers = p.catalogue()
        self.assertTrue(book["films"])
        for film, pair in book["films"].items():
            stock = stocks[film]
            self.assertEqual(pair["stock"], stock)
            self.assertGreater(len(pair), 1)
            for path, alt in pair.items():
                if path == "stock":
                    continue
                self.assertIn(path, p.PATHS)
                self.assertIn(alt, papers)
                self.assertNotEqual(alt, stock)
                self.assertFalse(alt.startswith("lab_"))

    def test_holdouts_do_not_enter_the_selection(self):
        with patch.object(p, "catalogue", return_value=({}, [])), \
             patch.object(p.audit, "fixture", return_value=([], [], [])), \
             patch.object(p.audit, "write_input"), \
             patch.object(p.observer, "calibration_check", side_effect=AssertionError):
            self.assertEqual(p.train(None, None)[1], [])

    def test_render_reference_is_linear_box_not_encoded_pixel_average(self):
        import foliage_photo as photo
        red, green = [255, 0, 0, 255], [0, 255, 0, 255]
        blue, black = [0, 0, 255, 255], [0, 0, 0, 255]
        rgba = bytes(red + green + blue + blue + green + red + black + blue)
        np.testing.assert_allclose(photo.source_rgb(rgba, 4, 2, 2),
                                   [[[.73535698, .73535698, 0], [0, 0, .88082502]]], atol=1e-7)
        with self.assertRaisesRegex(ValueError, "Partial boxes"):
            photo.source_rgb(rgba, 4, 2, 3)
        with self.assertRaisesRegex(ValueError, "unchanged CC0"):
            photo.reference(p.BOOK, 8)

    def test_source_green_definition_shared_between_photos(self):
        import foliage_photo as photo
        leaf = [.20, .55, .26]
        rgb = np.array([[leaf, leaf, leaf, [.7, .7, .7], [.7, .4, .4]]])
        other = rgb.copy()
        other[0, 0, 0] = 1.
        other[0, 1, :] = .5
        source, scores = photo.summarize(rgb, {"a": rgb, "b": other})
        self.assertEqual(source, 3)
        self.assertEqual(scores["a"]["green_n"], 1)
        self.assertEqual(scores["b"]["green_n"], 1)
        self.assertEqual(scores["b"]["green_clips"], 1)

    def test_report_rejects_swapped_controls_clipping_and_duplicate_pairs(self):
        import proof_report as r
        book = {"schema": p.SCHEME, "films": {"film": {"stock": "base", "studio": "candidate"}}}
        base = dict(film="film", path="studio", stock="base", paper="base", selected="False",
                    green_n="11", green_h="-8", green_abs="11", skin_abs="4", neutral_ab="2")
        alt = dict(base, paper="candidate", selected="True")
        train = [base, alt]
        leaves = dict(alt, n="69", source="Morimoto-2021-leaves")
        for choice in ("stock_green_", "alt_green_"):
            for field, value in (("n", "56"), ("clips", "5"), ("h", "-3"), ("abs", "6")):
                leaves[choice + field] = value
        tcs = dict(leaves, n="16", source="CIE2017", stock_green_n="11", alt_green_n="11")
        self.assertEqual(len(list(r.report(train, [leaves], [tcs], book))), 1)
        for invalid in ([], [leaves, leaves], [tcs], [dict(leaves, stock_green_n="41")],
                        [dict(leaves, stock_green_clips="14")], [dict(leaves, alt_green_abs="nan")]):
            with self.assertRaises(ValueError):
                list(r.report(train, invalid, [tcs], book))
        with self.assertRaises(ValueError):
            list(r.report([dict(base, green_n="12"), alt], [leaves], [tcs], book))
