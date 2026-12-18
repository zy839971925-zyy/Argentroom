# SPDX-License-Identifier: GPL-3.0-only
"""Offline controls for the verifier; these tests never claim an Android run."""
from pathlib import Path
import binascii
import os
import shutil
import struct
import subprocess
import tempfile
import unittest
import zlib
from unittest.mock import patch

from tools.ci import gallery_save_probe as p
from tools.ci.gallery_platform_signals import filter_evidence


class SaveProbeHostTests(unittest.TestCase):
    def test_chart_has_no_orientation_tag_and_unambiguous_corner_ranks(self):
        image = p.fixture()
        self.assertEqual(image[:8], b"\x89PNG\r\n\x1a\n")
        chunks = []
        o = 8
        while o < len(image):
            n, = struct.unpack(">I", image[o:o+4]); tag = image[o+4:o+8]
            data = image[o+8:o+8+n]
            self.assertEqual(binascii.crc32(tag+data)&0xffffffff,
                             struct.unpack(">I", image[o+8+n:o+12+n])[0])
            chunks.append((tag,data)); o += 12+n
        self.assertEqual([t for t,_ in chunks], [b"IHDR",b"IDAT",b"IEND"])
        self.assertEqual(struct.unpack(">IIBBBBB", chunks[0][1]), (1280,768,8,2,0,0,0))
        pix = zlib.decompress(chunks[1][1])
        stride = p.W*3+1
        self.assertEqual(len(pix), stride*p.H)
        self.assertEqual(set(pix[::stride]), {0})
        for i, shade in enumerate((32,89,157,223)):
            x = p.W*(1+2*(i%2))//4; y = p.H*(1+2*(i//2))//4
            self.assertEqual(pix[y*stride+1+3*x:y*stride+1+3*x+3], bytes([shade])*3)
        self.assertEqual(p.fixture(), image)

    def test_only_blank_emulator35(self):
        p.validate_guest("emulator-5554","1","35")
        for values in [("adbbbc","1","35"),("emulator-5554","0","35"),
                       ("emulator-5554","1","36"),("emulator-abc","1","35")]:
            with self.subTest(values=values), self.assertRaises(ValueError):
                p.validate_guest(*values)

    def test_real_rows_are_unambiguous(self):
        self.assertEqual(p.only_rows("No result found.\n"), [])
        self.assertEqual(p.only_rows("Row: 0 _id=7\r\nRow: 1 _id=12"), ["7","12"])
        for bad in ["", "Error while accessing provider", "Result: null", "Row: 0 _id=10, x=1",
                    "Row: 0 _id=7\nRow: 1 _id=7", "No result found.\nException: error"]:
            with self.subTest(bad=bad), self.assertRaises(ValueError): p.only_rows(bad)

    def test_result_requires_one_complete_real_user_journey_and_independent_pixel_evidence(self):
        path = ("optional welcome guide dismissed, Library: Add photos, single-photo action, "
                "unique system-picker thumbnail, system picker used one touch on the verified thumbnail, "
                "Android full-screen help acknowledged (android/lesson IDs), "
                "editor focus stabilized after Android full-screen help, visible Composition panel, Rotate 90°, "
                "first Save, new export sheet with render controls, "
                "opened export file format menu, selected JPEG in the export form, "
                "verified JPEG on the original export sheet, single export confirmation, "
                "decoded completed app-owned MediaStore JPEG")
        good = (f"INSTRUMENTATION_RESULT: stream=GALLERY_SAVE: [{path}]\n"
                "GALLERY_SAVE_EDITOR_TOUCHES: [ar_composition_rotate, ar_editor_export]\n"
                "GALLERY_SAVE_PIXELS: 768x1280 TL,TR,BL,BR=[153, 32, 222, 88]\n"
                "GALLERY_SAVE_STAGES_OBSERVED: Render | Encode JPEG\nGALLERY_SAVE_ROW: 4\n"
                "GALLERY_SAVE_USER_JOURNEY: PASS\nINSTRUMENTATION_CODE: -1")
        self.assertEqual(p.check_result(good), "4")
        self.assertEqual(p.check_result(good.replace("INSTRUMENTATION_RESULT: stream=", "")), "4")
        self.assertEqual(p.check_result(good.replace(
            "Android full-screen help acknowledged (android/lesson IDs), ", "").replace(
            "editor focus stabilized after Android full-screen help, ", "")), "4")
        late = good.replace(
            "Android full-screen help acknowledged (android/lesson IDs), "
            "editor focus stabilized after Android full-screen help, visible Composition panel, ",
            "visible Composition panel, Android full-screen help acknowledged (android/lesson IDs), "
            "editor focus stabilized after Android full-screen help, ")
        self.assertEqual(p.check_result(late), "4")  # observation, then late lesson, then real Rotate
        self.assertEqual(p.check_result(late.replace(
            "android/lesson IDs", "com.android.systemui/window title + lesson IDs")), "4")
        self.assertEqual(p.check_result(good.replace(
            "editor focus stabilized after Android full-screen help, visible Composition panel",
            "visible Composition panel, editor focus stabilized after Android full-screen help")), "4")
        for bad in (
            good.replace("INSTRUMENTATION_CODE: -1", "INSTRUMENTATION_CODE: 0"),
            good.replace("GALLERY_SAVE_USER_JOURNEY", "RELEASE_CANDIDATE_INSTRUMENTATION"),
            good.replace("first Save, ", ""), good.replace("first Save", "first Save, first Save"),
            good.replace("editor focus stabilized after Android full-screen help, ", ""),
            late.replace("editor focus stabilized after Android full-screen help, Rotate 90°",
                         "Rotate 90°, editor focus stabilized after Android full-screen help"),
            late.replace("Android full-screen help acknowledged (android/lesson IDs)",
                         "Android full-screen help acknowledged (android/terminal IDs)"),
            late.replace("Android full-screen help acknowledged (android/lesson IDs)",
                         "Android full-screen help acknowledged (com.android.settings/lesson IDs)"),
            late.replace("editor focus stabilized after Android full-screen help, ",
                         "editor focus stabilized after Android full-screen help, "
                         "editor focus stabilized after Android full-screen help, "),
            good.replace("system picker used one touch on the verified thumbnail, "
                         "Android full-screen help acknowledged (android/lesson IDs), ",
                         "Android full-screen help acknowledged (android/lesson IDs), "
                         "system picker used one touch on the verified thumbnail, "),
            good.replace("visible Composition panel, ", ""),
            good.replace("visible Composition panel", "Composition tab action accepted"),
            good.replace("[ar_composition_rotate", "[ar_composition_tab, ar_composition_rotate"),
            good.replace("new export sheet with render controls, ", ""),
            good.replace("opened export file format menu, ", ""),
            good.replace("selected JPEG in the export form, ", ""),
            good.replace("verified JPEG on the original export sheet, ", ""),
            good.replace("selected JPEG in the export form", "selected PNG in the export form"),
            good.replace("selected JPEG in the export form, verified JPEG on the original export sheet",
                         "verified JPEG on the original export sheet, selected JPEG in the export form"),
            good.replace("single export confirmation", "single export confirmation, single export confirmation"),
            good.replace("Rotate 90°, first Save", "first Save, Rotate 90°"),
            good.replace("GALLERY_SAVE_EDITOR_TOUCHES", "unrelated marker"),
            good.replace("ar_composition_rotate, ar_editor_export", "ar_editor_export, ar_composition_rotate"),
            good.replace("ar_editor_export]", "ar_editor_export, ar_editor_export]"),
            good.replace("ar_composition_rotate, ", ""),
            good + "\nGALLERY_SAVE_EDITOR_TOUCHES: [ar_composition_rotate, ar_editor_export]",
            good.replace("Library: Add photos, ", ""),
            good.replace("unique system-picker thumbnail, ", ""),
            good.replace("system picker used one touch on the verified thumbnail, ", ""),
            good.replace("system picker used one touch on the verified thumbnail, ",
                         "system picker used one touch on the verified thumbnail, system picker used one touch on the verified thumbnail, "),
            good.replace("768x1280", "1280x768"),
            good.replace("[153, 32, 222, 88]", "[89, 223, 32, 157]"),
            good.replace("[153, 32, 222, 88]", "[153, 32, 422, 88]"),
            good.replace("GALLERY_SAVE_STAGES_OBSERVED: Render | Encode JPEG\n", ""),
            good.replace("GALLERY_SAVE_ROW: 4", ""),
            good + "\nSOMETHING: FAIL", good + "\nGALLERY_SAVE_ROW: 32",
            good + "\nINSTRUMENTATION_CODE: 0", good + "\nGALLERY_SAVE_USER_JOURNEY: PASS",
            good + "\nINSTRUMENTATION_FAILED: more",
        ):
            with self.subTest(bad=bad), self.assertRaises(ValueError):
                p.check_result(bad)

    def test_verified_synthetic_jpeg_and_original_are_durable_but_never_pass_without_stage(self):
        from hashlib import sha256
        raw = ("INSTRUMENTATION_STATUS: gallery_output_verified=row=24 JPEG 768x1280 "
               "TL,TR,BL,BR=[153, 32, 222, 88]\n"
               "RELEASE_CANDIDATE_INSTRUMENTATION: FAIL\nINSTRUMENTATION_CODE: 0")
        source = b"independent original"
        def rows(clause):
            if clause == "test-fixture":
                return ["7"]
            if clause is None:
                return ["7", "24"]
            self.assertIn("_id=24", clause)
            self.assertIn("owner_package_name='com.argentroom.app'", clause)
            self.assertIn("is_pending=0", clause)
            self.assertIn("mime_type='image/jpeg'", clause)
            return ["24"]
        report = p.durable_diagnostics(raw, rows, lambda: source, source, "test-fixture", "7")
        self.assertEqual(report["scope"], "diagnostic-only; gallery acceptance did not pass")
        self.assertTrue(report["syntheticJpegValidated"])
        self.assertEqual(report["clockwiseQuadrantLuma"], [153, 32, 222, 88])
        self.assertTrue(report["onlyFixtureAndVerifiedJpeg"])
        self.assertTrue(report["sourceRowRetained"])
        self.assertTrue(report["sourceBytesUnchanged"])
        self.assertEqual(report["sourceSha256Unchanged"], sha256(source).hexdigest())
        self.assertNotIn("result", report)
        with self.assertRaises(ValueError):
            p.check_result(raw)
        for bad in (raw.replace("768x1280", "1280x768"), raw + "\n" + raw,
                    raw.replace("[153, 32, 222, 88]", "[32, 89, 157, 223]"),
                    raw.replace("row=24", "row=7")):
            broken = p.durable_diagnostics(bad, rows, lambda: b"changed", source, "test-fixture", "7")
            self.assertFalse(broken["syntheticJpegValidated"])
            self.assertFalse(broken["sourceBytesUnchanged"])
            self.assertNotIn("clockwiseQuadrantLuma", broken)
            self.assertNotIn("sourceSha256Unchanged", broken)

    def test_failure_counts_distinguish_wrong_format_without_disclosing_row_ids(self):
        calls = []
        def rows(where):
            calls.append(where)
            if "image/jpeg" in where:
                return []
            if "image/png" in where or "owner_package_name" in where:
                return ["321"]
            raise ValueError("provider message with a path or name")
        self.assertEqual(p.read_gallery_diagnostics(rows, "123"), {
            "new_public_images": "unavailable",
            "new_app_owned": 1,
            "new_app_owned_export_jpeg": 0,
            "new_app_owned_export_png": 1,
        })
        self.assertEqual(len(calls), 4)
        self.assertTrue(all("_id<>123 AND is_pending=0" in sql for sql in calls))
        self.assertTrue(all("relative_path" in sql for sql in calls if "mime_type" in sql))

    def test_no_unofficial_or_additional_signer(self):
        line = f"Signer #1 certificate SHA-256 digest: {p.CERT}\n".encode()
        for received in [line.replace(p.CERT.encode(),b'0'*64),line+line.replace(b'#1',b'#2'),b""]:
            with patch.object(p,"call",return_value=received), self.assertRaises(ValueError):
                p.official("app.apk","apksigner")
        with patch.object(p,"call",return_value=line):
            p.official("app.apk","apksigner")

    @unittest.skipUnless(shutil.which("java"), "JDK needed for real shared pixel predicate")
    def test_same_java_witness_rejects_unedited_mirror_counterrotation_flat_wrong_size(self):
        repo = Path(__file__).resolve().parents[3]
        src = repo/"app/src/androidTest/java/com/argentroom/app/GalleryFrameProof.java"
        with tempfile.TemporaryDirectory() as t:
            f = Path(t)/"Probe.java"
            f.write_text("""package com.argentroom.app;
class Probe {
  public static void main(String[] args) {
    if (args.length==2) GalleryFrameProof.dimensions(Integer.parseInt(args[0]),Integer.parseInt(args[1]));
    else GalleryFrameProof.quadrants(java.util.Arrays.stream(args).mapToInt(Integer::parseInt).toArray());
  }
}
""")
            compiler = ["java","-m","jdk.compiler/com.sun.tools.javac.Main"]
            subprocess.run(compiler+["-d",t,str(src),str(f)], check=True, capture_output=True)
            for numbers, expected in [([p.H,p.W],True),([p.W,p.H],False),([1280,1280],False),
                    ([153,32,222,88],True),([162,48,224,105],True),
                    ([32,89,157,223],False),([89,223,32,157],False),([89,32,223,157],False),
                    ([88,88,88,88],False),([90,89,91,89],False)]:
                r = subprocess.run(["java","-cp",t,"com.argentroom.app.Probe",*map(str,numbers)],capture_output=True)
                with self.subTest(numbers=numbers): self.assertEqual(r.returncode==0,expected)

    @unittest.skipUnless(shutil.which("java"), "JDK needed for the exact foreground editor hit test")
    def test_editor_touches_require_exact_live_controls_and_compile_geometry_from_actual_frame(self):
        src = Path(__file__).resolve().parents[3] / "app/src/androidTest/java/com/argentroom/app"
        with tempfile.TemporaryDirectory() as t:
            f = Path(t)/"EditorTouchProbe.java"
            f.write_text("""package com.argentroom.app;
import java.util.Arrays;
import static com.argentroom.app.GalleryEditorTouch.*;
import com.argentroom.app.GalleryExportSurface.Mark;
class EditorTouchProbe {
    private static final String APP = "com.argentroom.app";
    private static final int WINDOW = 14;
    private static final Mark viewport = mark("viewport",APP,WINDOW,true,true,false,0,0,1080,2400);
    private static final Mark composition = mark(PANEL,"",WINDOW,true,true,false,32,1418,1049,2190);
    // From 50249622127 attempt 2; semantics were visible, enabled and clickable.
    private static final Mark rotate = mark(ROTATE,"",WINDOW,true,true,true,121,1787,394,1967);
    private static final Mark save = mark(SAVE,APP,WINDOW,true,true,true,796,155,922,281);
    private static final Mark tab = mark(TAB,APP,WINDOW,true,true,true,794,2222,1048,2369);
    private static Mark mark(String id, String owner, int w, boolean v, boolean e, boolean c,
                             int l, int t, int r, int b) { return new Mark(id,owner,w,v,e,c,l,t,r,b); }
    private static Proof report(String id, Mark... marks) {
        return match(Arrays.asList(marks), id, APP, viewport);
    }
    private static void check(boolean value) { if (!value) throw new AssertionError("editor hit proof"); }
    public static void main(String... args) {
        Proof expected = report(ROTATE,rotate,composition,save,tab);
        check(expected != null && expected.x() == 257 && expected.y() == 1877);
        check(expected.unchanged(report(ROTATE,rotate,composition),true));
        check(!expected.unchanged(report(ROTATE,rotate,composition),false));
        check(report(SAVE,save).y() == 218 && report(TAB,tab).y() == 2295);
        Mark heading = mark("composition-heading",APP,WINDOW,true,true,false,74,1329,297,1376);
        check(compositionPanel(composition,heading,viewport,APP));
        check(!compositionPanel(null,heading,viewport,APP));
        check(!compositionPanel(composition,tab,viewport,APP)); // text from the control itself is not the panel
        check(!compositionPanel(composition,mark("composition-heading",APP,13,true,true,false,
              74,1329,297,1376),viewport,APP)); // different window
        check(!compositionPanel(composition,mark("composition-heading",APP,WINDOW,false,true,false,
              74,1329,297,1376),viewport,APP)); // hidden content
        check(!compositionPanel(composition,mark("composition-heading",APP,WINDOW,true,true,false,
              74,300,297,347),viewport,APP)); // unrelated title outside the panel chrome

        // Actual #50280607781 focused window 10; the capsule said
        // selected=false and did not appear alongside the scroll node in the
        // old tab lookup. The actual foreground panel geometry is complete.
        int liveWindow = 10;
        Mark live = mark("viewport",APP,liveWindow,true,true,false,0,0,1080,2400);
        Mark liveHeader = mark(HEADING,APP,liveWindow,true,true,false,74,1329,297,1376);
        Mark livePane = mark(PANEL,APP,liveWindow,true,true,false,32,1418,1049,2190);
        Mark liveRotate = mark(ROTATE,APP,liveWindow,true,true,true,121,1744,394,1924);
        Mark liveSave = mark(SAVE,APP,liveWindow,true,true,true,796,155,922,281);
        check(compositionVisible(Arrays.asList(liveHeader,livePane,liveRotate),live,APP));
        check(!compositionVisible(Arrays.asList(liveHeader,livePane),live,APP));
        check(!compositionVisible(Arrays.asList(livePane,liveRotate),live,APP));
        check(!compositionVisible(Arrays.asList(liveHeader,liveRotate),live,APP));
        check(!compositionVisible(Arrays.asList(liveHeader,liveHeader,livePane,liveRotate),live,APP));
        check(!compositionVisible(Arrays.asList(liveHeader,livePane,
             mark(ROTATE,APP,13,true,true,true,121,1744,394,1924)),live,APP));
        check(!compositionVisible(Arrays.asList(liveHeader,livePane,
             mark(ROTATE,APP,liveWindow,true,false,true,121,1744,394,1924)),live,APP));
        check(!compositionVisible(Arrays.asList(liveHeader,livePane,
             mark(ROTATE,APP,liveWindow,true,true,true,121,2222,394,2369)),live,APP));
        Proof liveRotation = match(Arrays.asList(livePane,liveRotate,liveSave),ROTATE,APP,live);
        check(liveRotation != null && liveRotation.x() == 257 && liveRotation.y() == 1834);
        Proof liveSaving = match(Arrays.asList(livePane,liveRotate,liveSave),SAVE,APP,live);
        check(liveSaving != null && liveSaving.x() == 859 && liveSaving.y() == 218);

        check(report(ROTATE,rotate) == null); // viewport evidence missing
        check(report(ROTATE,mark(ROTATE,"private",WINDOW,true,true,true,121,1787,394,1967),composition) == null);
        check(report(ROTATE,mark(ROTATE,APP,12,true,true,true,121,1787,394,1967),composition) == null);
        check(report(ROTATE,mark(ROTATE,"",WINDOW,true,false,true,121,1787,394,1967),composition) == null);
        check(report(ROTATE,mark(ROTATE,"",WINDOW,false,true,true,121,1787,394,1967),composition) == null);
        check(report(ROTATE,mark(ROTATE,"",WINDOW,true,true,false,121,1787,394,1967),composition) == null);
        check(report(ROTATE,mark(ROTATE,"",WINDOW,true,true,true,121,2180,394,2270),composition) == null);
        check(report(ROTATE,mark("Rotate 90°",APP,WINDOW,true,true,true,121,1787,394,1967),composition) == null);
        check(!expected.unchanged(report(ROTATE,
             mark(ROTATE,APP,WINDOW,true,true,true,121,1790,394,1967),composition),true));
        check(!expected.unchanged(report(ROTATE,rotate,
             mark(PANEL,APP,WINDOW,true,true,false,32,1420,1049,2190)),true));
        check(match(Arrays.asList(rotate,composition), ROTATE, APP,
              mark("viewport","foreign",WINDOW,true,true,false,0,0,1080,2400)) == null);
        try { report(ROTATE,rotate,rotate,composition); throw new IllegalStateException("duplicate accepted"); }
        catch (AssertionError expectedDuplicate) {}
    }
}
""")
            compiler = ["java", "-m", "jdk.compiler/com.sun.tools.javac.Main"]
            subprocess.run(compiler+["-d", t, str(src/"GalleryExportSurface.java"),
                                     str(src/"GalleryEditorTouch.java"), str(f)], check=True, capture_output=True)
            subprocess.run(["java", "-cp", t, "com.argentroom.app.EditorTouchProbe"], check=True, capture_output=True)

    def test_android_boot_evidence_reduces_to_fixed_tags_times_pids_and_reasons(self):
        def line(tag, fields):
            return f"12-18 07:47:31.257   565   585 I {tag}: [{fields}]"
        events = filter_evidence("events", [
            line("am_proc_start", "0,3857,10209,com.argentroom.app,activity,content://private/test.png"),
            line("am_anr", "0,3857,com.argentroom.app,818850372,filename.txt is private"),
            line("am_crash", "0,3857,other.private,0,Exception,secret"),
            line("am_kill", "10,3857,com.argentroom.app,0,work-profile"),
            line("am_proc_died", "0,912,com.android.systemui,925,17"),
        ])
        self.assertEqual([(e["event"], e["scope"], e["pid"]) for e in events], [
            ("am_proc_start", "target", 3857), ("am_anr", "target", 3857),
            ("am_proc_died", "system-ui", 912),
        ])
        self.assertEqual(filter_evidence("windows", [
            "mCurrentFocus=Window{a45b u0 Application Not Responding: com.argentroom.app}",
            "Window #3 Window{deaf u0 secret document title}:",
        ]), [{"surface": "focus", "signal": "target-anr"},
             {"surface": "listed", "signal": "unclassified"}])
        self.assertEqual(filter_evidence("dropbox", [
            "2026-12-18 07:47:31 data_app_anr (text, 10989 bytes)",
            "2026-12-18 07:50:00 private_other (text, secret)",
        ]), [{"time": "2026-12-18 07:47:31", "tag": "data_app_anr", "scope": "guest-unattributed"}])
        self.assertEqual(filter_evidence("exits", [
            "ApplicationExitInfo #0: pid=3857 realUid=10209 process=com.argentroom.app "
            "reason=6 (ANR) subreason=0 (UNKNOWN) status=0 description=private",
            "ApplicationExitInfo #1: pid=3999 process=other.package reason=6 (ANR) status=0",
        ]), [{"pid": 3857, "reason": 6, "status": 0, "scope": "target"}])
        self.assertEqual(filter_evidence("input", [
            "12-18 08:49:13.822 556 675 I WindowManager: ANR in Window{5753203 u0 ImmersiveModeConfirmation}. "
            "Reason:Input dispatching timed out (private part hidden; Waited 5001ms for FocusEvent(hasFocus=true)).",
            "12-18 08:49:13.832 556 675 I WindowManager: ANR in Window{5753203 u0 owner.private}. Waited 1700ms",
        ]), [{"time": "12-18 08:49:13.822", "systemPid": 556, "event": "window-input-anr",
              "surface": "immersive-lesson", "timeoutMs": 5001},
             {"time": "12-18 08:49:13.832", "systemPid": 556, "event": "window-input-anr",
              "surface": "unclassified", "timeoutMs": 1700}])
        self.assertEqual(filter_evidence("native", [
            "12-18 07:47:31.257 3857 3857 W NativeBridge: Unsupported ABI at /private/path",
        ]), [{"time": "12-18 07:47:31.257", "pid": 3857,
              "event": "native-bridge", "category": "unsupported"}])

    def test_modal_capture_is_explicit_bounded_and_removed_from_transcript(self):
        def chunk(kind, data):
            return struct.pack(">I", len(data)) + kind + data + struct.pack(
                ">I", binascii.crc32(kind + data) & 0xFFFFFFFF)

        def png(w, h):
            return (b"\x89PNG\r\n\x1a\n"
                    + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 0, 0, 0, 0))
                    + chunk(b"IDAT", zlib.compress((b"\0" * (w + 1)) * h))
                    + chunk(b"IEND", b""))

        def line(data):
            return "INSTRUMENTATION_STATUS: gallery_failure_modal_png=" + p.base64.b64encode(data).decode()

        image = png(280, 160)
        captured = line(image)
        self.assertEqual(p.filter_modal_capture("last\n" + captured + "\nend", True), ("last\nend", image))
        self.assertEqual(p.filter_modal_capture(captured, False), ("", None))
        self.assertEqual(p.filter_modal_capture(captured + "\n" + captured, True), ("", None))
        self.assertEqual(p.filter_modal_capture(line(png(1080, 2400)), True), ("", None))
        self.assertEqual(p.filter_modal_capture(line(image[:-4]), True), ("", None))
        self.assertEqual(p.filter_modal_capture(line(image) + "?", True), ("", None))

    @unittest.skipUnless(shutil.which("java"), "JDK needed for the fixed Android diagnostic labels")
    def test_android_dialog_classifier_never_repeats_arbitrary_ui_strings(self):
        src = (Path(__file__).resolve().parents[3] /
               "app/src/androidTest/java/com/argentroom/app/GalleryStartupDiagnostics.java")
        with tempfile.TemporaryDirectory() as t:
            f = Path(t)/"SignalProbe.java"
            f.write_text("""package com.argentroom.app;
class SignalProbe {
    static void expect(String expected, String actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
    public static void main(String... args) {
        expect("abi-warning-window", GalleryStartupDiagnostics.title("DeprecatedAbiDialog"));
        expect("target-anr-window", GalleryStartupDiagnostics.title("Application Not Responding: com.argentroom.app"));
        expect("other-title", GalleryStartupDiagnostics.title("Application Not Responding: private.app"));
        expect("other-title", GalleryStartupDiagnostics.title("file://private/photo.jpg"));
        expect("wait-action", GalleryStartupDiagnostics.resource("android:id/aerr_wait"));
        expect("", GalleryStartupDiagnostics.resource("private.auth:id/button1"));
        expect("", GalleryStartupDiagnostics.textSignal("Ask for PIN secret"));
        expect("target-anr-text", GalleryStartupDiagnostics.textSignal("Argentroom isn’t responding"));
        expect("other-class", GalleryStartupDiagnostics.viewClass("private.auth.Widget"));
    }
}
""")
            compiler = ["java", "-m", "jdk.compiler/com.sun.tools.javac.Main"]
            subprocess.run(compiler+["-d", t, str(src), str(f)], check=True, capture_output=True)
            subprocess.run(["java", "-cp", t, "com.argentroom.app.SignalProbe"], check=True, capture_output=True)

    @unittest.skipUnless(shutil.which("java"), "JDK needed for the shared Picker touch policy")
    def test_photo_picker_touch_needs_two_unobstructed_immutable_unselected_snapshots(self):
        src = (Path(__file__).resolve().parents[3] /
               "app/src/androidTest/java/com/argentroom/app/GalleryPickerTouch.java")
        with tempfile.TemporaryDirectory() as t:
            f = Path(t)/"TouchProbe.java"
            f.write_text("""package com.argentroom.app;
import static com.argentroom.app.GalleryPickerTouch.*;
class TouchProbe {
    private static final int[] THUMB = {4,1645,351,1992}, CLICK = {2,1640,353,2000},
        WINDOW = {0,0,1080,2400};
    private static void check(boolean result) { if (!result) throw new AssertionError("touch policy"); }
    private static Proof shot(int w, boolean sole, boolean selected, boolean confirming, boolean clear,
                              int[] thumb, int[] owner, int[] frame) {
        return new Proof(w, sole, selected, confirming, clear, thumb, owner, frame);
    }
    public static void main(String[] argv) {
        Proof original = shot(15,true,false,false,true,THUMB,CLICK,WINDOW);
        Proof confirmed = shot(15,true,false,true,true,THUMB,CLICK,WINDOW);
        check(original.available() && confirmed.available());
        check(original.x() == 177 && original.y() == 1818);
        check(original.unchanged(shot(15,true,false,false,true,THUMB,CLICK,WINDOW),true));
        check(!original.unchanged(original,false)); // stale accessible object / different row
        check(!original.unchanged(null,true));
        check(!original.unchanged(confirmed,true));
        check(!original.unchanged(shot(16,true,false,false,true,THUMB,CLICK,WINDOW),true));
        check(!original.unchanged(shot(15,false,false,false,true,THUMB,CLICK,WINDOW),true));
        check(!original.unchanged(shot(15,true,true,false,true,THUMB,CLICK,WINDOW),true));
        check(!original.unchanged(shot(15,true,false,false,false,THUMB,CLICK,WINDOW),true));
        check(!original.unchanged(shot(15,true,false,false,true,
             new int[]{4,1646,351,1993},CLICK,WINDOW),true));
        check(!original.unchanged(shot(15,true,false,false,true,THUMB,CLICK,
             new int[]{0,0,1080,2350}),true));
        check(!shot(15,true,false,false,true,THUMB,new int[]{180,0,400,2400},WINDOW).available());
        check(!shot(15,true,false,false,true,new int[]{4,4,8,8},CLICK,WINDOW).available());
        int[] mutable = THUMB.clone();
        Proof snapshot = shot(15,true,false,false,true,mutable,CLICK,WINDOW);
        mutable[0] = 300;
        check(original.unchanged(snapshot,true)); // rect copied, not shared

        // Verified #50268765354 grid cell: screen-left zero is valid, not the
        // source of the rejection. The older transient frame must not anchor
        // the identity or the geometry of the eventual live window.
        int[] actual = {0,640,354,994};
        Proof real = shot(13,true,false,false,true,actual,actual,WINDOW);
        check(real.available() && real.x() == 177 && real.y() == 817);
        OneTouch one = new OneTouch();
        check(one.observe(10,original,false) == Decision.FIRST_SAMPLE);
        check(one.observe(100,real,false) == Decision.CHANGED);
        check(one.observe(180,real,true) == Decision.HOLDING);
        check(one.observe(220,real,true) == Decision.TAP);
        // A refused dispatch, stale or changed nodes, an overlay, then a
        // perfectly valid cell can never earn this run a second TAP.
        check(one.observe(700,null,false) == Decision.ALREADY_ATTEMPTED);
        check(one.observe(900,real,true) == Decision.ALREADY_ATTEMPTED);
        for (Proof interrupt : new Proof[] {null,
                shot(13,true,false,false,false,actual,actual,WINDOW),
                shot(13,true,true,false,true,actual,actual,WINDOW),
                shot(13,true,false,true,true,actual,actual,WINDOW),
                shot(13,false,false,false,true,actual,actual,WINDOW)}) {
            OneTouch interrupted = new OneTouch();
            check(interrupted.observe(0,real,false) == Decision.FIRST_SAMPLE);
            check(interrupted.observe(110,interrupt,true) == Decision.NO_TARGET);
            check(interrupted.observe(120,real,true) == Decision.FIRST_SAMPLE);
            check(interrupted.observe(239,real,true) == Decision.HOLDING);
            check(interrupted.observe(240,real,true) == Decision.TAP);
        }
        // Geometry and native node identity must agree between freshly
        // obtained samples, even when a different node is in the same place.
        OneTouch changed = new OneTouch();
        check(changed.observe(0,real,false) == Decision.FIRST_SAMPLE);
        check(changed.observe(200,real,false) == Decision.CHANGED);
        check(changed.observe(219,original,true) == Decision.CHANGED);
        check(changed.observe(338,original,true) == Decision.HOLDING);
        check(changed.observe(339,original,true) == Decision.TAP);
    }
}
""")
            compiler = ["java", "-m", "jdk.compiler/com.sun.tools.javac.Main"]
            subprocess.run(compiler+["-d", t, str(src), str(f)], check=True, capture_output=True)
            subprocess.run(["java", "-cp", t, "com.argentroom.app.TouchProbe"], check=True, capture_output=True)

    @unittest.skipUnless(shutil.which("java"), "JDK needed for the shared overlay policy")
    def test_only_focused_active_known_android_fullscreen_help_is_eligible(self):
        src = (Path(__file__).resolve().parents[3] /
               "app/src/androidTest/java/com/argentroom/app/GalleryImmersiveHelp.java")
        with tempfile.TemporaryDirectory() as t:
            f = Path(t)/"OverlayProbe.java"
            f.write_text("""package com.argentroom.app;
class OverlayProbe {
  private static void check(boolean condition) {
    if (!condition) throw new AssertionError("unexpected full-screen-overlay policy");
  }
  public static void main(String[] args) {
    String title = GalleryImmersiveHelp.TITLE;
    for (String pkg : new String[]{"android", "com.android.systemui"}) {
      check(GalleryImmersiveHelp.matchesWindow(title, pkg, true, true, true));
      check(GalleryImmersiveHelp.matchesWindow("", pkg, true, true, true));
      for (String other : new String[]{"Application Not Responding: com.argentroom.app",
              "Application Error: com.argentroom.app", "Permission dialog", title+" (other)"}) {
        check(!GalleryImmersiveHelp.matchesWindow(other, pkg, true, true, true));
      }
      for (int mask=0; mask<7; ++mask) {
        check(!GalleryImmersiveHelp.matchesWindow(title, pkg, (mask&4)!=0, (mask&2)!=0, (mask&1)!=0));
      }
      check("lesson-ok".equals(GalleryImmersiveHelp.controlTag(pkg, pkg+":id/ok")));
      check("lesson-description".equals(GalleryImmersiveHelp.controlTag(pkg, pkg+":id/immersive_cling_description")));
      check("lesson-title".equals(GalleryImmersiveHelp.controlTag(pkg, pkg+":id/immersive_cling_title")));
      check(GalleryImmersiveHelp.controlTag(pkg, "com.argentroom.app:id/ok").isEmpty());
      check(GalleryImmersiveHelp.controlTag(pkg, pkg+":id/permission_allow_button").isEmpty());
      check(GalleryImmersiveHelp.controlTag(pkg, "android:id/button1").isEmpty());
    }
    check(GalleryImmersiveHelp.matchesControls(1, 1, 1));
    GalleryImmersiveHelp.Settle focus = new GalleryImmersiveHelp.Settle();
    check(!focus.observe(10, 10, true));  // a still-present lesson never starts the interval
    check(!focus.observe(2000, 10, true));
    check(!focus.observe(2100, 10, false));
    check(!focus.observe(3000, -1, false));  // an unexpected focused system dialog interrupts the hold
    check(!focus.observe(3300, 10, false));
    check(!focus.observe(4500, 11, false)); // a different app window also resets it
    check(!focus.observe(5749, 11, false));
    check(focus.observe(5750, 11, false));
    for (int titles=0; titles<3; titles++) for (int descriptions=0; descriptions<3; descriptions++) {
      for (int buttons=0; buttons<3; buttons++) {
        if (titles==1 && descriptions==1 && buttons==1) continue;
        check(!GalleryImmersiveHelp.matchesControls(titles, descriptions, buttons));
      }
    }
    check(!GalleryImmersiveHelp.matchesWindow(title, "com.argentroom.app", true, true, true));
    check(!GalleryImmersiveHelp.matchesWindow(title, "com.google.android.permissioncontroller", true, true, true));
    check("other-title".equals(GalleryImmersiveHelp.titleTag("private text")));
    check("ApplicationNotResponding".equals(GalleryImmersiveHelp.titleTag("Application Not Responding: private text")));
    check("ApplicationError".equals(GalleryImmersiveHelp.titleTag("Application Error: private text")));
  }
}
""")
            compiler = ["java","-m","jdk.compiler/com.sun.tools.javac.Main"]
            subprocess.run(compiler+["-d",t,str(src),str(f)], check=True, capture_output=True)
            subprocess.run(["java","-cp",t,"com.argentroom.app.OverlayProbe"], check=True, capture_output=True)

    @unittest.skipUnless(shutil.which("java"), "JDK needed for the shared visible export surface policy")
    def test_same_window_flat_export_roles_and_bounds_from_the_actual_rehearsal(self):
        src = (Path(__file__).resolve().parents[3] /
               "app/src/androidTest/java/com/argentroom/app/GalleryExportSurface.java")
        with tempfile.TemporaryDirectory() as t:
            f = Path(t)/"SurfaceProbe.java"
            f.write_text("""package com.argentroom.app;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import static com.argentroom.app.GalleryExportSurface.*;
class SurfaceProbe {
  static final String APP = "com.argentroom.app";
  static Mark tag(String id, int l, int t, int r, int b) {
    return new Mark(id, APP, 7, true, true, CONFIRM.equals(id), l, t, r, b);
  }
  static List<Mark> fixture() {
    // Observed Pixel 6 frame, rehearsal 50233699726. No parent relation is assumed.
    return new ArrayList<>(Arrays.asList(
        tag(OPTIONS, 32,815,1049,2369), tag(SIZE, 85,899,996,952),
        tag(FAST, 117,1068,538,1194), tag(EXACT, 543,1068,964,1194),
        tag(CONFIRM, 85,1352,839,1499)));
  }
  static Mark alter(Mark a, String owner, int w, boolean visible, boolean enabled, boolean clickable) {
    return new Mark(a.id, owner, w, visible, enabled, clickable, a.left, a.top, a.right, a.bottom);
  }
  static Match check(List<Mark> tags, boolean previously) {
    return match(tags, 7, APP, previously);
  }
  static void expect(boolean v) { if (!v) throw new AssertionError("export surface proof mismatch"); }
  public static void main(String[] args) {
    List<Mark> tags = fixture();
    expect(check(tags, false).signature && check(tags, false).confirm == 4);
    Mark button = tags.get(4);
    tags.set(4, alter(button, "", 7, true, true, true));
    expect(check(tags, false).confirm == 4); // optional package string on trusted virtual node
    tags.set(4, alter(button, APP, 8, true, true, true));
    expect(check(tags, false).confirm == -1); // real other window, never a valid target
    tags.set(4, alter(button, "foreign.package", 7, true, true, true));
    expect(check(tags, false).confirm == -1);
    tags.set(4, alter(button, APP, 7, false, true, true));
    expect(check(tags, false).confirm == -1);
    tags.set(4, alter(button, APP, 7, true, false, true));
    expect(check(tags, false).confirm == -1);
    tags.set(4, alter(button, APP, 7, true, true, false));
    expect(check(tags, false).confirm == -1);
    tags.set(4, tag(CONFIRM, 796,155,922,281)); // toolbar, even if mislabeled
    expect(check(tags, false).confirm == -1);
    tags.set(4, tag(CONFIRM, 85,750,839,836)); // sliver grazes panel
    expect(check(tags, false).confirm == -1);
    tags.set(4, tag(CONFIRM, 85,1352,85,1499)); // zero width
    expect(check(tags, false).confirm == -1);
    tags.set(4, button);
    tags.set(2, tag(FAST, 117,710,538,810)); // off-panel passive label
    expect(!check(tags, false).signature && check(tags, false).confirm == -1);
    tags = fixture();
    tags.remove(1);  // summary scrolls out after witnessing initial valid controls
    expect(check(tags, false).confirm == -1 && check(tags, true).confirm == 3);
    tags.remove(0);  // cannot use a prior witness with no live options panel
    expect(check(tags, true).confirm == -1);
    tags = fixture();
    tags.add(new Mark(FORMAT, APP, 7, true, true, true, 85,1600,995,1715));
    expect(formatAnchor(tags, 7, APP, 0) == 5);
    tags.set(5, new Mark(FORMAT, APP, 7, true, true, true, 85,2300,995,2500));
    expect(formatAnchor(tags, 7, APP, 0) == -1); // clipped centre is outside the form
    Mark choice = new Mark(JPEG, APP, 11, true, true, true, 85,1715,995,1794);
    expect(jpegOption(Arrays.asList(choice), 11, APP) == 0);
    expect(jpegOption(Arrays.asList(choice), 7, APP) == -1);
    expect(jpegOption(Arrays.asList(alter(choice, "foreign", 11, true, true, true)), 11, APP) == -1);
    expect(jpegOption(Arrays.asList(alter(choice, APP, 11, true, false, true)), 11, APP) == -1);
    expect(jpegOption(Arrays.asList(alter(choice, APP, 11, false, true, true)), 11, APP) == -1);
    expect(jpegOption(Arrays.asList(choice, alter(tags.get(0), APP, 11, true, true, false)), 11, APP) == -1);
    // Real focused popup 17 from rehearsal 50255424557: row has no direct AX text.
    Mark popupItem = new Mark(JPEG, APP, 17, true, true, true, 85,735,995,861);
    Mark actualLabel = new Mark("visible-label", APP, 17, true, true, false, 117,772,207,825);
    Mark otherItemLabel = new Mark("visible-label", APP, 17, true, true, false, 117,890,207,940);
    Mark halfOutside = new Mark("visible-label", APP, 17, true, true, false, 117,832,207,862);
    expect(hasUniqueContainedLabel(Arrays.asList(actualLabel), popupItem, APP));
    expect(hasUniqueContainedLabel(Arrays.asList(alter(actualLabel, "", 17, true, true, false)), popupItem, APP));
    expect(!hasUniqueContainedLabel(Arrays.asList(actualLabel, otherItemLabel), popupItem, APP));
    expect(!hasUniqueContainedLabel(Arrays.asList(otherItemLabel), popupItem, APP));
    expect(!hasUniqueContainedLabel(Arrays.asList(halfOutside), popupItem, APP));
    expect(!hasUniqueContainedLabel(Arrays.asList(alter(actualLabel, APP, 16, true, true, false)), popupItem, APP));
    expect(!hasUniqueContainedLabel(Arrays.asList(alter(actualLabel, "foreign", 17, true, true, false)), popupItem, APP));
    expect(!hasUniqueContainedLabel(Arrays.asList(alter(actualLabel, APP, 17, false, true, false)), popupItem, APP));
    expect(reportsFormat("JPEG · Maximum available resolution · sRGB", "JPEG"));
    expect(!reportsFormat("JPEG Ultra HDR · sRGB", "JPEG"));
    expect(!reportsFormat("PNG (8-bit) · JPEG", "JPEG"));
    expect(!reportsFormat("waiting         ", "  "));
    tags = fixture();
    tags.add(button);
    try { check(tags, false); throw new IllegalStateException("duplicate visible confirm accepted"); }
    catch (AssertionError expected) {}
  }
}
""")
            compiler = ["java","-m","jdk.compiler/com.sun.tools.javac.Main"]
            subprocess.run(compiler+["-d",t,str(src),str(f)], check=True, capture_output=True)
            subprocess.run(["java","-cp",t,"com.argentroom.app.SurfaceProbe"], check=True, capture_output=True)


if __name__=="__main__": unittest.main()
