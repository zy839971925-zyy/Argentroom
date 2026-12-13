"""Offline editor checks do not depend on a device or any personal report."""
from contextlib import redirect_stderr, redirect_stdout
import io
from pathlib import Path
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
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


if __name__ == "__main__":
    unittest.main()
