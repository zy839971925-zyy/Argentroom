"""Offline contract for the two picker catalogues, spectra and print routes. GPLv3."""
from product_checkout import PRODUCT_ROOT
import json
import math
from pathlib import Path
import unittest


REPO = PRODUCT_ROOT
ASSETS = REPO / "engine/spektra-core/src/main/assets/spektra"


def read(path):
    return json.loads(path.read_text(encoding="utf-8"))


PROFILES = {p.stem: read(p) for p in (ASSETS / "profiles").glob("*.json")}
FILMS = {s for s, p in PROFILES.items() if p["info"]["stage"] == "filming"}
PAPERS = set(PROFILES) - FILMS
FILTERS = read(ASSETS / "filters/neutral_print_filters.json")
SILVER = {"ilford_multigrade_iv_rc", "lab_umber_fibre", "lab_print_2302"}
LAB = {"lab_altitude_d", "lab_nocturne_t", "lab_silver_r", "lab_blue_hour",
       "lab_umber_fibre", "lab_carbon_print", "lab_double_x", "lab_tri_x_r", "lab_print_2302",
       "lab_prism_64", "lab_quartz_25", "lab_lumen_40"}


class ProfileCatalogTest(unittest.TestCase):
    def test_both_pickers_resolve_the_same_profiles_and_routes(self):
        phone = read(REPO / "app/src/main/assets/silverphase/stock_catalog.json")["stocks"]
        wide = read(ASSETS / "catalog.json")["stocks"]
        self.assertEqual((117, 9), (len(FILMS - LAB), len(PAPERS - LAB)))
        self.assertEqual((125, 13), (len(FILMS), len(PAPERS)))
        self.assertEqual(LAB, {s["id"] for s in phone if s.get("labGrade")})
        self.assertEqual(LAB, {k for k, v in wide.items() if v.get("labGrade")})
        self.assertEqual(LAB, {k for k, p in PROFILES.items() if "film_lab" in p["metadata"]})
        self.assertEqual(len(PROFILES), len(phone))
        self.assertEqual(set(PROFILES), {s["id"] for s in phone})
        self.assertEqual(set(PROFILES), set(wide))
        for s in phone:
            stock = s["id"]
            info, entry = PROFILES[stock]["info"], wide[stock]
            with self.subTest(stock=stock):
                for key, alias in (("stock", "id"), ("stage", "stage"), ("type", "type"),
                                   ("use", "use"), ("channel_model", "channelModel"),
                                   ("target_print", "targetPrint")):
                    self.assertEqual(info[key], s[alias], key)
                self.assertEqual(stock in FILMS, entry["kind"] == "film")
                if stock in FILMS:
                    slide = info["type"] == "positive"
                    self.assertEqual(slide, entry["group"] == "color_reversal")
                    self.assertEqual(slide, info["target_print"] is None)
                    self.assertEqual(info["channel_model"] == "bw", entry.get("monochrome", False))
                    if not slide:
                        self.assertEqual(info["channel_model"] == "bw", entry["group"] == "black_and_white")
                    self.assertEqual(info["reference_illuminant"] == "T", entry.get("balance") == "tungsten")
                    if not slide:
                        self.assertIn(info["target_print"], PAPERS)
                        self.assertIn(stock, FILTERS[info["target_print"]]["TH-KG3"])

    def test_spectral_shapes_and_deliberate_exceptions(self):
        for stock, p in PROFILES.items():
            with self.subTest(stock=stock):
                info, data = p["info"], p["data"]
                self.assertEqual(list(range(380, 781, 5)), data["wavelengths"])
                for key in ("log_sensitivity", "channel_density"):
                    # Upstream null channel-density samples are intentional; never zero-fill.
                    self.assertEqual(81, len(data[key]))
                    self.assertTrue(all(len(row) == 3 for row in data[key]))
                exposure = data["log_exposure"]
                self.assertEqual(256, len(exposure))
                self.assertTrue(all(a < b for a, b in zip(exposure, exposure[1:])))
                self.assertEqual(len(exposure), len(data["density_curves"]))
                self.assertTrue(all(len(row) == 3 and all(map(math.isfinite, row))
                                    for row in data["density_curves"]))
                if stock in FILMS:
                    self.assertEqual(info["channel_model"] == "color",
                                     bool(data.get("hanatos2025_adaptation_window_params")))
                elif stock not in SILVER:
                    self.assertEqual(256, len(data["edr_tone_map"]["target_log2_y"]))
                    self.assertEqual("K75P" if info["use"] == "cine" else "D50",
                                     info["viewing_illuminant"])

    def test_print_packs_and_derived_stock(self):
        silver = {s for s in FILMS if PROFILES[s]["info"]["channel_model"] == "bw"}
        # Product data supplies no colour packs for these two direct scans.
        scans = {"kodak_ektachrome_100d_7294", "kodak_ektachrome_e100_2"}
        for stock in scans:
            self.assertEqual("positive", PROFILES[stock]["info"]["type"])
        self.assertEqual(PAPERS, set(FILTERS))
        for paper in PAPERS:
            with self.subTest(paper=paper):
                packs = FILTERS[paper]["TH-KG3"]
                # Colour film on Multigrade uses the explicit grade control, not a missing pack.
                self.assertEqual(silver if paper in SILVER else FILMS - silver - scans, set(packs))
                for triple in packs.values():
                    self.assertEqual(3, len(triple))
                    self.assertTrue(all(map(math.isfinite, triple)))
                if paper in SILVER:
                    neutral = 0 if paper == "lab_print_2302" else 68
                    self.assertTrue(all(pack == [0, 0, neutral] for pack in packs.values()))
                else:
                    self.assertEqual(packs["kodak_vision3_500t"], packs["cinestill_800t"])
        source, alias = PROFILES["kodak_vision3_500t"], PROFILES["cinestill_800t"]
        self.assertEqual(source["data"], alias["data"])
        self.assertEqual("kodak_2383", alias["info"]["target_print"])
        self.assertEqual("no", alias["info"]["antihalation"])
        self.assertEqual("strong", source["info"]["antihalation"])
        for pushes in (1, 2):
            base = PROFILES["kodak_portra_800"]["data"]
            pushed = PROFILES[f"kodak_portra_800_push{pushes}"]["data"]
            self.assertEqual(base["log_sensitivity"], pushed["log_sensitivity"])
            self.assertNotEqual(base["density_curves"], pushed["density_curves"])


if __name__ == "__main__":
    unittest.main()
