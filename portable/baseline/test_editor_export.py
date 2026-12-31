"""Offline editor checks do not depend on a device or any personal report."""
from product_checkout import PRODUCT_ROOT
from contextlib import redirect_stderr, redirect_stdout
import io
from pathlib import Path
import sys
import tempfile
import unittest

sys.path.insert(0, str((PRODUCT_ROOT / 'tools' / 'baseline')))
import check_editor_export as gate  # noqa: E402


def line(payload, pid=91):
    return f"12-10 14:13:01.123 I {pid} DefaultDispatcher-worker-1: {payload}\n"


def sample(run, ms=15_000, pid=91):
    phases = {k: 0 for k in (*gate.BEFORE, *gate.AFTER)}
    phases.update(setup=13, decode=250, simulate=ms-1063, encodePublish=800,
                  afterCommit=2, cleanup=3, gpuAfter=4)
    times = " ".join(f"{k}={v}" for k, v in phases.items())
    return (line("export start format=PNG contract=sdr-png8-v1", pid)
            + line("export look film=cinestill_800t print=kodak_2383 halation=true "
                   "headroomEv=4.0 boostEv=0.6 antihalation=profile formatMm=35.0 "
                   "scanFilm=false edr=true di=false gpuExport=true fastRender=true "
                   "fastNoise=true longEdge=0", pid)
            + line(f"export timeline ms run={run} success=true route=RENDER render=6000x4000 "
                   f"joined=false stored=false storeSkip=largeFast {times} "
                   f"toGallery={ms} total={ms+9}", pid))


def report(events):
    # Logcat repeats recent rows and must never be used as an independent run.
    return (f"Argentroom diagnostics report\n{gate.EVENTS}\n"
            + line("process start pid=91 app=1.2.0 (23) api=36")
            + events + f"\n{gate.LOGCAT}\n" + sample(3, 10000))


class EditorExportTest(unittest.TestCase):
    def check(self, text, run=None):
        return gate.check(text, "6000x4000", "PNG", "800t", run)

    def test_excludes_cleanup_and_selects_run_within_latest_process(self):
        text = report(sample(3, 16999) + sample(4))
        self.assertEqual(15000, self.check(text)["toGallery"])
        self.assertEqual(15009, self.check(text)["total"])
        self.assertEqual(16999, self.check(text, 3)["toGallery"])
        self.assertRaises(gate.InvalidReport, self.check, text, 8)
        restart = line("process start pid=96 app=1.2.0 (23) api=36", 96)
        self.assertEqual(17171, self.check(report(sample(3) + restart + sample(3, 17171, 96)), 3)["toGallery"])
        self.assertRaises(gate.InvalidReport, self.check, report(sample(3) + restart))

    def test_rejects_incomplete_duplicate_stale_joined_or_cached_records(self):
        ok = sample(4)
        for bad in ("", ok + ok, ok + ok.split("export look")[0],
                    ok.split("export timeline")[0], ok + " " + gate.EVENTS,
                    ok.replace("ms run=", "ms run=22 run="),
                    ok.replace("success=true", "success=false"),
                    ok.replace("route=RENDER", "route=PAYLOAD_CACHE"),
                    ok.replace("route=RENDER", "route=ENCODED_CACHE"),
                    ok.replace("joined=false", "joined=true"),
                    ok.replace(" 91 ", " 39 ", 1)):
            self.assertRaises(gate.InvalidReport, self.check, report(bad))

    def test_wrong_format_size_effect_or_arithmetic_cannot_pass(self):
        for before, after in (
            ("PNG", "JPEG"), ("png8", "jpeg8"), ("6000x4000", "600x400"),
            ("longEdge=0", "longEdge=2000"), ("4.0", "0.0"), ("boostEv=0.6", "boostEv=0.0"),
            ("2383", "2393"), ("fastRender=true", "fastRender=false"), ("edr=true", ""),
            ("scanFilm=false", "scanFilm=true"), ("di=false", "di=true"),
            ("total=15009", "total=15010"), ("toGallery=15000", "toGallery=8"),
            ("decode=250", "decode=0"), ("grade=0", "grade=-1"),
        ):
            self.assertRaises(gate.InvalidReport, self.check, report(sample(4).replace(before, after)))

    def test_cli_private_and_single_millisecond_overrun_fails(self):
        with tempfile.TemporaryDirectory() as d:
            path = Path(d) / "private-report.txt"
            for message, code in ((sample(8), 0), (sample(8, 15001), 1),
                                  (sample(8).replace("15009", "secret"), 2)):
                path.write_text(report("secret original line\n" + message), encoding="utf8")
                log = io.StringIO()
                with redirect_stdout(log), redirect_stderr(log):
                    result = gate.main([str(path), "--look", "800t", "--size", "6000x4000"])
                self.assertEqual(code, result)
                for raw in ("secret", str(path), "private-report", "cinestill", "worker", "91 "):
                    self.assertNotIn(raw, log.getvalue())


    def test_explicit_long_edge_never_replaces_render_dimensions(self):
        text = report(sample(12).replace("longEdge=0", "longEdge=3840"))
        with self.assertRaises(gate.InvalidReport):
            self.check(text)
        with self.assertRaises(gate.InvalidReport):
            gate.check(text, "3840x2560", "PNG", "800t", selected_edge=3840)
        t = gate.check(text, "6000x4000", "PNG", "800t", selected_edge=3840)
        self.assertEqual(3840, t["requestedEdge"])
        self.assertNotIn("outputWidth", t)
        for edge in (1, -1, 65536):
            with self.assertRaises(gate.InvalidReport):
                gate.check(text, "6000x4000", "PNG", "800t", selected_edge=edge)

    def test_exact_render_does_not_imply_noise_setting(self):
        text = report(sample(5).replace("fastRender=true", "fastRender=false"))
        with self.assertRaises(gate.InvalidReport):
            self.check(text)
        with self.assertRaises(gate.InvalidReport):
            gate.check(text, "6000x4000", "PNG", "800t", renderer="exact", noise="exact")
        t = gate.check(text, "6000x4000", "PNG", "800t", renderer="exact")
        self.assertEqual(t["toGallery"], 15000)

    def test_backend_identity_not_a_gpu_request(self):
        def annotated(n, counters, pid=91):
            text = sample(n)
            i = text.rfind("12-10")
            return text[:i] + line(f"export engine id={n+37} ms {counters}", pid) + text[i:]

        counters = ("fast_film=exp2/dev4/grain6 gpu_film=ok1/calls4/first:grain:declined "
                    "gpu_halation=fallback/declined/bands4/up0.6/gpu0.3/down1.1/calls4/eng2/sum6.0 "
                    "gpu_dir=engaged/-/bands1/up0.0/gpu0.1/down1.1/calls1/eng1/sum1.2 "
                    "gpu_submits=121 gpu_scan=calls7/slices9/up1MB gpu_fft=calls2/tiles7/n64")
        events = annotated(4, counters) + annotated(7, "gpu_submits=3")
        first = gate.check(report(events), "6000x4000", "PNG", "800t", 4, routes=True)
        self.assertEqual((1, 4, 2, 6), (first["gpuFilmOK"], first["gpuFilmCalls"],
                                         first["gpuHaloOK"], first["fastGrain"]))
        self.assertEqual((7, 2, 1), (first["gpuScanCalls"], first["gpuFftCalls"], first["gpuDirOK"]))
        last = gate.check(report(events), "6000x4000", "PNG", "800t", routes=True)
        self.assertEqual(last["gpuSubmits"], 3)
        self.assertNotIn("gpuFilmOK", last)
        for invalid in (sample(4), annotated(7, counters) + sample(8),
                        annotated(7, counters, 72), annotated(7, "no counters"),
                        annotated(7, counters + " gpu_scan=duplicate"),
                        annotated(7, counters.replace("ok1", "ok5")),
                        annotated(7, counters.replace("eng2", "eng5")),
                        annotated(7, "gpu_submits=-1"), annotated(7, "gpu_submits=4294967296"),
                        annotated(7, counters + " " + "a" * 1900)):
            with self.assertRaises(gate.InvalidReport):
                gate.check(report(invalid), "6000x4000", "PNG", "800t", routes=True)
        self.assertEqual(15000, self.check(report(annotated(4, "no counts")))["toGallery"])

    def test_rejects_stale_or_duplicate_engine_summary(self):
        e = line("export engine id=7 ms gpu_submits=3")
        data = sample(1)
        for invalid in (e + data, data + e, data[:data.rfind("12-10")] + e + e + data[data.rfind("12-10"):]):
            with self.assertRaises(gate.InvalidReport):
                gate.check(report(invalid), "6000x4000", "PNG", "800t", routes=True)
        with self.assertRaises(gate.InvalidReport):
            gate.check(report(data + e + line("process start") + data),
                       "6000x4000", "PNG", "800t", routes=True)


if __name__ == "__main__":
    unittest.main()
