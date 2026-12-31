#!/usr/bin/env python3
"""Actual camera smoke on a disposable Android emulator, never on a physical phone.
No mock CaptureResult or injected original: the real app shutter obtains the
AVD camera's software-generated image, develops and saves it, and reopens it.
GPL-3.0-or-later, Argentroom.
"""
import argparse
import hashlib
import json
import re
import subprocess
import time
import xml.etree.ElementTree as ET
from pathlib import Path, PurePosixPath

PACKAGE = "com.argentroom.app"
ROOT = "files/camera"
PUBLIC = "/sdcard/Pictures/Argentroom"
TEST_LAUNCHER = "com.google.android.apps.nexuslauncher"
STEM = re.compile(r"Argentroom_\d{8}_\d{6}_\d{3}(?:_\d+)?\.(?:jpg|dng)$", re.I)


class Smoke:
    def __init__(self, serial, directory):
        if not re.fullmatch(r"emulator-\d+", serial):
            raise ValueError("this disposable smoke must not run against a physical device")
        self.serial = serial
        self.out = directory
        self.out.mkdir(parents=True, exist_ok=True)
        self.results = []
        self.cleared_launcher_anr = False
        self.confirmed_immersive_tutorial = False

    def adb(self, *args, check=True, timeout=35):
        p = subprocess.run(["adb", "-s", self.serial, *args], capture_output=True,
                           check=False, timeout=timeout)
        if check and p.returncode:
            raise RuntimeError(f"ADB {args[0]} failed: {p.stderr.decode(errors='replace')[-600:]}")
        return p.stdout

    def shell(self, *args, check=True, timeout=35):
        return self.adb("shell", *args, check=check, timeout=timeout).decode(errors="replace").replace("\r", "")

    def poll(self, description, fn, seconds=90):
        end = time.monotonic() + seconds
        error = None
        while time.monotonic() < end:
            try:
                value = fn()
                if isinstance(value, ET.Element) or value:
                    return value
            except (RuntimeError, subprocess.TimeoutExpired, ET.ParseError) as e:
                error = str(e)
            time.sleep(1.0)
        raise RuntimeError(f"timeout: {description}; last={error}")

    def nodes(self):
        file = "/sdcard/argentroom-smoke-window.xml"
        self.shell("rm","-f",file)
        diagnostic=self.shell("uiautomator", "dump", "--compressed", file, timeout=20)
        xml = self.adb("exec-out", "cat", file)
        try:
            root=ET.fromstring(xml)
        except ET.ParseError as e:
            raise RuntimeError(f"uiautomator not ready: {diagnostic[-300:]}") from e
        (self.out / "latest-window.xml").write_bytes(xml)
        # A previous official Google APIs AVD boot produced a genuine Pixel
        # Launcher ANR, obscuring an already-resumed foreground Argentroom
        # activity. Clear only this *unrelated* test environment failure;
        # never suppress an Argentroom ANR, error or permission dialog.
        close_launcher = next((n for n in root.iter("node")
            if n.get("package") == "android" and
            n.get("resource-id") == "android:id/aerr_close"), None)
        if close_launcher is not None and not self.cleared_launcher_anr:
            window = self.shell("dumpsys", "window", "windows")
            if any("mCurrentFocus=" in line and
                   "Application Not Responding: " + TEST_LAUNCHER in line
                   for line in window.splitlines()):
                self.out.joinpath("launcher-anr-window.xml").write_bytes(xml)
                self.out.joinpath("launcher-anr-window.txt").write_text(window)
                bounds = self.bounds(close_launcher)
                if bounds:
                    self.cleared_launcher_anr = True
                    x1, y1, x2, y2 = bounds
                    self.shell("input", "tap", str((x1+x2)//2), str((y1+y2)//2))
                    self.shell("am", "start", "-W", "-n", PACKAGE + "/.MainActivity")
                    raise RuntimeError("unrelated Pixel Launcher ANR dismissed on disposable AVD")
        # A clean Android install displays its own immersive-mode tutorial
        # when the app enters the real full-screen camera. Acknowledge only
        # this known system tutorial; never consume an application dialog.
        if not self.confirmed_immersive_tutorial:
            title=next((n for n in root.iter("node") if n.get("package")=="android" and
                n.get("resource-id")=="android:id/immersive_cling_title" and
                n.get("text")=="Viewing full screen"),None)
            ok=next((n for n in root.iter("node") if n.get("package")=="android" and
                n.get("resource-id")=="android:id/ok" and n.get("text")=="Got it"),None)
            if title is not None and ok is not None and self.bounds(ok):
                self.out.joinpath("android-immersive-tutorial.xml").write_bytes(xml)
                self.confirmed_immersive_tutorial=True
                x1,y1,x2,y2=self.bounds(ok)
                self.shell("input","tap",str((x1+x2)//2),str((y1+y2)//2))
                raise RuntimeError("acknowledged actual Android immersive tutorial on disposable AVD")
        return root

    @staticmethod
    def bounds(node):
        numbers = [int(n) for n in re.findall(r"-?\d+", node.attrib.get("bounds", ""))]
        if len(numbers) != 4 or numbers[0] >= numbers[2] or numbers[1] >= numbers[3]:
            return None
        return numbers

    def node(self, labels, clickable=True, lower_action=False):
        root=self.nodes()
        parents={child:parent for parent in root.iter() for child in parent}
        candidates=[]
        for node in root.iter("node"):
            a=node.attrib
            if a.get("package")!=PACKAGE or a.get("enabled")!="true":
                continue
            # Compose can put actual text on a TextView inside a clickable
            # accessibility parent. Use the nearest enabled clickable
            # application ancestor, proven by the actual XML hierarchy.
            if all(a.get(key,"") not in labels for key in ("text","content-desc")):
                continue
            target=node
            while clickable and target.get("clickable")!="true":
                target=parents.get(target)
                if target is None or target.get("package")!=PACKAGE or target.get("enabled")!="true":
                    break
            if target is not None and target.get("enabled")=="true" and self.bounds(target) and (not clickable or target.get("clickable")=="true"):
                candidates.append(target)
        if not candidates:
            return None
        if lower_action:
            # In First Light there are two Camera labels. The actual lower
            # outlined button opens the camera; the upper choice only
            # changes the next startup destination.
            return max(candidates,key=lambda n:self.bounds(n)[3])
        return candidates[0]

    def click(self, labels, seconds=60, lower_action=False):
        node = self.poll(f"enabled node {labels}", lambda: self.node(labels,lower_action=lower_action), seconds)
        x1, y1, x2, y2 = self.bounds(node)
        self.shell("input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
        return node.attrib

    def screenshot(self, name):
        self.out.joinpath(name + ".png").write_bytes(self.adb("exec-out", "screencap", "-p"))

    def originals(self):
        result = self.shell("run-as", PACKAGE, "ls", "-1", ROOT, check=False)
        return {n for n in result.splitlines() if STEM.fullmatch(n)}

    def prints(self):
        result = self.shell("ls", "-1", PUBLIC, check=False)
        return {n for n in result.splitlines() if n.lower().endswith((".jpg", ".jpeg"))}

    @staticmethod
    def jpeg_size(data):
        # Bounds-read the actual encoded JPEG header. The decoder also has
        # to succeed in the actual Android app for the editor test.
        if len(data) < 128 or data[:2] != b"\xff\xd8":
            raise AssertionError("not an actual JPEG")
        i = 2
        while i < len(data):
            if data[i] != 255:
                raise AssertionError("invalid JPEG marker")
            while i < len(data) and data[i] == 255:
                i += 1
            if i >= len(data):
                break
            marker = data[i]
            i += 1
            if marker in (0xd8, 0xd9, 0xda):
                break
            if marker == 1 or 0xd0 <= marker <= 0xd7:
                continue
            if i + 2 > len(data):
                break
            n = int.from_bytes(data[i:i + 2], "big")
            if n < 2 or i + n > len(data):
                raise AssertionError("invalid JPEG segment")
            if marker in (0xc0, 0xc1, 0xc2, 0xc3, 0xc5, 0xc6, 0xc7, 0xc9, 0xca, 0xcb, 0xcd, 0xce, 0xcf):
                assert n >= 8
                h = int.from_bytes(data[i + 3:i + 5], "big")
                w = int.from_bytes(data[i + 5:i + 7], "big")
                assert w > 0 and h > 0
                return [w, h]
            i += n
        raise AssertionError("JPEG has no coded frame")

    def capture(self, label, expected_input=None):
        before, printed = self.originals(), self.prints()
        self.poll("actual camera shutter enabled", lambda: self.node({"Take Photo"}), 90)
        self.screenshot(label + "-finder")
        self.click({"Take Photo"}, 10)
        added = self.poll("new retained camera original", lambda: self.originals() - before, 210)
        public = self.poll("new actual public developed JPEG", lambda: self.prints() - printed, 240)
        assert len(public) == 1, f"one shutter produced {len(public)} new public photos"
        added = self.originals() - before
        # Permit genuine RAW+JPEG companions from the same fresh stem,
        # not another prior image. Do not require any unadvertised RAW.
        stems = {PurePosixPath(n).stem for n in added}
        assert len(stems) == 1, f"unexpected original stems: {stems}"
        original_rows = []
        for name in sorted(added):
            data = self.adb("exec-out", "run-as", PACKAGE, "cat", ROOT + "/" + name)
            row = {"name": name, "bytes": len(data), "sha256": hashlib.sha256(data).hexdigest()}
            assert len(data) > 128
            if name.lower().endswith(".jpg"):
                row["dimensions"] = self.jpeg_size(data)
                row["type"] = "JPEG"
            else:
                assert data[:4] in (b"II*\x00", b"MM\x00*"), "DNG lacks TIFF header"
                row["type"] = "DNG (container only; inspect actual app decode log separately)"
            self.out.joinpath(label + "-" + name).write_bytes(data)
            original_rows.append(row)
        name = next(iter(public))
        data = self.adb("exec-out", "cat", f"{PUBLIC}/{name}")
        dims = self.jpeg_size(data)
        self.out.joinpath(label + "-developed.jpg").write_bytes(data)
        assert all(row["sha256"] != hashlib.sha256(data).hexdigest() for row in original_rows), "print copied original bytes"
        self.screenshot(label + "-saved")
        stem = next(iter(stems))
        receipt = self.adb("exec-out", "run-as", PACKAGE, "cat", f"{ROOT}/shutter-recipes/{stem}.properties",check=False)
        if receipt:
            self.out.joinpath(label + "-receipt.properties").write_bytes(receipt)
        public_digest = hashlib.sha256(data).hexdigest()
        def actual_receipt():
            paths = self.shell("run-as", PACKAGE, "find", "no_backup/camera-prints-v1",
                               "-name", "receipt.json", check=False).splitlines()
            for path in paths:
                if not path.startswith("no_backup/camera-prints-v1/"):
                    continue
                raw = self.adb("exec-out", "run-as", PACKAGE, "cat", path, check=False)
                try:
                    saved = json.loads(raw)
                except (ValueError, UnicodeError):
                    continue
                if saved.get("printDigest") == public_digest and saved.get("printBytes") == len(data):
                    return raw, saved
            return None
        raw_receipt, saved = self.poll("durable same-shutter source/print receipt", actual_receipt, 75)
        source = next((r for r in original_rows if r["name"] == saved.get("negative")), None)
        assert source is not None, "published print points to a different original"
        assert saved.get("negativeDigest") == source["sha256"] and saved.get("negativeBytes") == source["bytes"]
        report = saved.get("captureReport")
        if expected_input is not None:
            assert report and report.get("input") == expected_input, f"{label}: actual source not {expected_input}: {report}"
            if expected_input=="DNG":
                assert report.get("precision",{}).get("route")=="LIBRAW_NATIVE"
                assert report.get("fallback")=="NONE"
        if report:
            assert report.get("input") == ("DNG" if source["name"].endswith(".dng") else "JPEG")
        self.out.joinpath(label + "-print-receipt.json").write_bytes(raw_receipt)
        row = {"case": label, "originals": original_rows, "verifiedBoundOriginal": source["name"],
               "captureReport": report,
               "developed": {"name": name, "bytes": len(data), "dimensions": dims,
                             "sha256": hashlib.sha256(data).hexdigest()}}
        self.results.append(row)
        self.save_results()
        return row

    def save_results(self):
        self.out.joinpath("results.json").write_text(json.dumps(self.results, indent=2) + "\n")

    def run(self):
        assert self.shell("getprop", "ro.kernel.qemu").strip() == "1", "not an AVD kernel"
        self.out.joinpath("camera-service-before.txt").write_text(self.shell("dumpsys","media.camera"))
        self.shell("pm", "grant", PACKAGE, "android.permission.CAMERA")
        self.shell("pm", "grant", PACKAGE, "android.permission.POST_NOTIFICATIONS",check=False)
        self.shell("am", "start", "-W", "-n", PACKAGE + "/.MainActivity")
        # Brand-new app's First Light flow or the main dock offers Camera.
        self.click({"Camera"}, 90, lower_action=True)
        self.poll("real rear finder ready",lambda:self.node({"Take Photo"}),90)
        self.click({"2×","2x","2"},30)
        capture=self.capture("rear-2x-before-editor","DNG")
        report=capture["captureReport"]
        assert report["rawCropRatio"]==2 and report["choice"]["confirmedZoom"]==2
        assert all(abs(a-2*b)<=2 for a,b in zip(report["decoded"],report["linearCrop"]))
        expected_original=capture["verifiedBoundOriginal"]
        original_digest=next(x["sha256"] for x in capture["originals"] if x["name"]==expected_original)
        # Actual same-shutter editor identity AND a completed fit render.
        self.click({"Latest shot"}, 45)
        self.poll("real editor export control", lambda: self.node({"Export"}), 120)
        self.poll("actual back-to-camera accessibility action",lambda:self.node({"Back to camera"}),45)
        def ready_editor():
            nodes=[n for n in self.nodes().iter("node") if n.get("package")==PACKAGE]
            identity=any(expected_original in n.get("text","") for n in nodes)
            status=next((n.get("text") for n in nodes if "Fit-to-window preview" in n.get("text","")),None)
            return status if identity and status else None
        preview=self.poll("actual same-original fit preview",ready_editor,180)
        self.screenshot("same-shutter-original-editor")
        preview_size=re.search(r"Preview\s+(\d+)\s*[×x]\s*(\d+)",preview)
        dims=[int(x) for x in preview_size.groups()] if preview_size else []
        fit_ok=len(dims)==2 and max(dims)>=min(512,max(report["linearCrop"])) and all(
            p<=c for p,c in zip(dims,report["linearCrop"]))
        self.results.append({"case":"same-original-fit","original":expected_original,
            "actualPreviewLabel":preview,"actualPreviewPixels":dims,"fitClosesOldUndershoot":fit_ok})
        self.save_results()
        self.out.joinpath("before-back-window.txt").write_text(self.shell("dumpsys","window"))
        self.out.joinpath("before-back-activities.txt").write_text(self.shell("dumpsys","activity","activities"))
        self.out.joinpath("before-back-input.txt").write_text(self.shell("dumpsys","input"))
        self.shell("input","keyevent","KEYCODE_BACK")
        def returned(label,seconds=30):
            try:
                self.poll(label,lambda:self.node({"Take Photo"}),seconds)
                return True
            except RuntimeError:
                self.screenshot(label.replace(" ","-")+"-failed")
                self.out.joinpath(label.replace(" ","-")+"-window.txt").write_text(self.shell("dumpsys","window"))
                self.out.joinpath(label.replace(" ","-")+".xml").write_bytes(self.out.joinpath("latest-window.xml").read_bytes())
                return False
        key=returned("hardware-back-key")
        self.results.append({"case":"system-key-back","returned":key})
        self.save_results()
        gesture=None
        mode=self.shell("settings","get","secure","navigation_mode").strip()
        if not key and mode=="2":
            # Android's gesture rail is the actual system Back affordance.
            # Keep it independent of the key event. Do not simulate a
            # programmatic application callback or accept a different photo.
            dimensions=self.shell("wm","size")
            sizes=re.findall(r"(\d+)x(\d+)",dimensions)
            assert sizes,dimensions
            w,h=map(int,sizes[-1])
            self.shell("input","swipe","1",str(h//2),str(w//2),str(h//2),"350")
            gesture=returned("system-edge-gesture")
        self.results.append({"case":"system-edge-gesture","returned":gesture,"navigationMode":mode})
        self.save_results()
        arrow=None
        if not key and not gesture:
            self.click({"Back to camera"},25)
            arrow=returned("visible-back-arrow",90)
            assert arrow,"visible camera return disappeared"
        self.results.append({"case":"visible-camera-return","returned":arrow})
        self.screenshot("camera-return")
        self.save_results()
        original=self.adb("exec-out","run-as",PACKAGE,"cat",f"{ROOT}/{expected_original}")
        assert hashlib.sha256(original).hexdigest()==original_digest,"camera/editor return changed original bytes"
        # No second manual zoom command. The actual next DNG receipt, not
        # the ring's nearest shortcut alone, proves restored composition.
        try:
            self.poll("restored 2x selected in actual finder",
                lambda:any(n.get("selected")=="true" and
                    (n.get("content-desc") in {"2×","2x","2"} or n.get("text") in {"2×","2x","2"})
                    for n in self.nodes().iter("node") if n.get("package")==PACKAGE),30)
        except RuntimeError:
            self.screenshot("restored-finder-not-2x")
        repeat=self.capture("rear-after-editor-no-new-zoom","DNG")
        restored=repeat["captureReport"]["choice"]["confirmedZoom"]==2
        self.results.append({"case":"restored-composition","actualZoom":repeat["captureReport"]["choice"]["confirmedZoom"],
            "actualRawCrop":repeat["captureReport"]["rawCropRatio"],"same2x":restored,
            "originalUnchanged":True})
        self.save_results()
        assert fit_ok,"cropped preview still undershoots or exceeds actual pixels"
        assert restored,"finder did not restore the actual 2x composition"
        assert key,"first system Back failed; gesture/visible return and capture evidence retained"


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--serial", default="emulator-5554")
    p.add_argument("--out", type=Path, required=True)
    a = p.parse_args()
    s = Smoke(a.serial, a.out)
    try:
        s.run()
    finally:
        s.save_results()
        for command,name in [(("logcat", "-d", "-v", "threadtime"), "logcat.txt"),
                             (("shell", "dumpsys", "media.camera"),"camera-service.txt"),
                             (("shell", "dumpsys", "activity", "activities"),"activities.txt")]:
            try:
                a.out.joinpath(name).write_bytes(s.adb(*command,check=False,timeout=30))
            except Exception as e:
                a.out.joinpath(name+".unavailable").write_text(str(e))
        try:
            s.screenshot("final-state")
        except Exception:
            pass


if __name__ == "__main__":
    main()
