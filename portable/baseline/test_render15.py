"""The 15-second limit applies to each uncached full-size render, including cold."""
from product_checkout import PRODUCT_ROOT
import pathlib
import sys
import unittest

sys.path.insert(0, str((PRODUCT_ROOT / 'tools' / 'baseline')))
import run_render15 as gate  # noqa: E402


def fixture(look="default"):
    cell, film, paper = gate.LOOKS[look]
    w, h = gate.SIZES[-1]
    return {
        "protocol": dict(smoke=False, cache_bypassed=True, requested_runs=gate.RUNS),
        "device": dict(model="Phone", abis=["arm64-v8a"], build_fingerprint="device/release"),
        "app": dict(debuggable=False),
        "samples": [dict(
            cell=cell, format="PNG8", run_index=i, state="cold" if not i else "warm",
            served_from_cache=False, render_id=i + 1, engine_sample_sha256="ab" * 32,
            phases_ms=dict(simulate=7000), gpu_export=True, fast_render=True, fast_noise=True,
            edr=True, film=film, paper=paper, grain=True, halation=True, dir_couplers=True,
            scan_film=False, headroom_ev=4, boost_ev=.6 if look == "800t" else 0,
            render_width=w, render_height=h, published_width=w, published_height=h,
            thermal_wait=dict(start_status=0, timed_out=False), total_ms=gate.LIMIT_MS,
        ) for i in range(gate.RUNS)],
    }


class RenderGateTest(unittest.TestCase):
    def check(self, capture, look="default"):
        return gate.check(capture, gate.SIZES[-1], "PNG8", look)

    def test_limit_is_inclusive_and_applies_to_cold_and_warm(self):
        self.assertEqual([], self.check(fixture()))
        for i in (0, gate.RUNS - 1):
            capture = fixture()
            capture["samples"][i]["total_ms"] += 1
            self.assertTrue(self.check(capture))

    def test_bad_route_cache_smoke_and_missing_work_are_not_results(self):
        for change in (
            dict(served_from_cache=True), dict(fast_noise=False), dict(fast_render=False),
            dict(grain=False), dict(halation=False), dict(scan_film=True), dict(edr=False),
            dict(render_width=640), dict(published_height=400), dict(thermal_wait={}),
            dict(render_id=2), dict(engine_sample_sha256=""), dict(phases_ms=dict(simulate=0)),
        ):
            capture = fixture()
            capture["samples"][0].update(change)
            self.assertTrue(self.check(capture), change)
        for key, change in (
            ("protocol", dict(smoke=True)), ("protocol", dict(cache_bypassed=False)),
            ("app", dict(debuggable=True)), ("device", dict(build_fingerprint="sdk_gphone64_arm64")),
        ):
            capture = fixture()
            capture[key].update(change)
            self.assertTrue(self.check(capture), change)
        capture = fixture()
        capture["samples"].pop()
        self.assertTrue(self.check(capture))

    def test_named_night_preset_and_fresh_editor_are_not_interchangeable(self):
        self.assertTrue(gate.cell_for("default", "PNG8")["editor_defaults"])
        self.assertEqual("CineStill 800T", gate.cell_for("800t", "JPEG_Q95")["preset"])
        capture = fixture("800t")
        self.assertEqual([], self.check(capture, "800t"))
        self.assertTrue(self.check(capture))
        for change in (dict(boost_ev=0), dict(headroom_ev=0), dict(paper="kodak_supra_endura")):
            capture = fixture("800t")
            capture["samples"][2].update(change)
            self.assertTrue(self.check(capture, "800t"), change)


if __name__ == "__main__":
    unittest.main()
