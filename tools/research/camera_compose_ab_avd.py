#!/usr/bin/env python3
"""One disposable emulator, exact already-built baseline/candidate debug APKs.
Verify real zoom, modal cancellation, original editor return and normal
shutter before optional intrusive ART trace. No timing or phone FPS claim.
SPDX-License-Identifier: GPL-3.0-or-later
"""
import argparse, hashlib, re
from pathlib import Path
from camera_avd_smoke import PACKAGE
from camera_combined_optic_avd import matching_node
from camera_compose_trace_avd import ScopeProof

class Comparison(ScopeProof):
    def nodes(self):
        root=super().nodes()
        # The second baseline-only run's real system XML was a Pixel
        # Launcher ANR, not Argentroom, with these exact Android IDs.
        # Only acknowledge this independently observed infrastructure
        # dialog on the disposable emulator; never suppress app ANRs.
        if not self.cleared_launcher_anr:
            title=next((n for n in root.iter("node") if n.get("package")=="android" and
                n.get("resource-id")=="android:id/alertTitle" and n.get("text")=="Pixel Launcher isn't responding"),None)
            close=next((n for n in root.iter("node") if n.get("package")=="android" and
                n.get("resource-id")=="android:id/aerr_close" and n.get("text")=="Close app"),None)
            if title is not None and close is not None and self.bounds(close):
                assert self.shell("getprop","ro.kernel.qemu").strip()=="1"
                (self.out/"launcher-anr-exact-title.xml").write_bytes((self.out/"latest-window.xml").read_bytes())
                (self.out/"launcher-anr-window.txt").write_text(self.shell("dumpsys","window","windows"))
                self.cleared_launcher_anr=True
                a,b,c,d=self.bounds(close)
                self.shell("input","tap",str((a+c)//2),str((b+d)//2))
                self.shell("am","start","-W","-n",PACKAGE+"/.MainActivity")
                raise RuntimeError("only known independent Pixel Launcher ANR closed")
        return root

    def logs(self):
        return (self.out/"live-logcat.txt").read_text(errors="replace")
    def generation(self):
        matches=re.findall(r"camera bound generation=(\d+)[^\n]*format=(RAW_JPEG|JPEG)",self.logs())
        assert matches,"no actual camera bind diagnostic"
        return matches[-1]
    def swipe_args(self):
        z=self.poll("accessible real zoom wheel",lambda:matching_node(self,
            lambda n:"Zoom · tap a mark or slide to adjust" in n.get("content-desc",""),False),90)
        a,b,c,d=self.bounds(z);w=c-a;y=(b+d)//2
        assert w>35
        return (a+w//8,y,c-w//8,y,550)
    def unchanged(self,prior,label):
        assert (self.originals(),self.prints())==prior,label+" unexpectedly took a photo"
    def start(self):
        self.shell("pm","grant",PACKAGE,"android.permission.CAMERA")
        self.shell("pm","grant",PACKAGE,"android.permission.POST_NOTIFICATIONS",check=False)
        self.shell("am","start","-W","-n",PACKAGE+"/.MainActivity")
        def actual_entry():
            n=self.node({"Take Photo"})
            if n is not None:return ("finder",n)
            n=self.node({"Camera"},lower_action=True)
            return ("launch",n) if n is not None else None
        kind,n=self.poll("actual First Light or active camera entry",actual_entry,120)
        if kind=="launch":
            a,b,c,d=self.bounds(n);self.shell("input","tap",str((a+c)//2),str((b+d)//2))
        self.poll("actual ready ordinary RAW finder",lambda:self.node({"Take Photo"}),120)
        assert self.generation()[1]=="RAW_JPEG"

    def run(self):
        assert self.shell("getprop","ro.kernel.qemu").strip()=="1"
        self.start()
        bind=self.generation();before=(self.originals(),self.prints())
        self.shell("input","swipe",*map(str,self.swipe_args()))
        self.poll("actual shutter settles after ordinary zoom",lambda:self.node({"Take Photo"}),120)
        self.unchanged(before,"continuous zoom")
        assert self.generation()==bind,"ordinary zoom rebound the camera"
        first=self.capture("real-dragged-raw","DNG")
        q=first["captureReport"];zoom=q["choice"]["confirmedZoom"]
        assert zoom>1.01 and q["rawCropRatio"] is not None,q
        assert abs(q["rawCropRatio"]-zoom)<.0001,q
        assert all(abs(a-b*zoom)<=max(3,zoom+1) for a,b in zip(q["decoded"],q["linearCrop"])),q
        name=first["verifiedBoundOriginal"];sha=next(o["sha256"] for o in first["originals"] if o["name"]==name)
        # Actual low-frequency chrome modal, not a mock dialog.
        before=(self.originals(),self.prints());self.click({"Capture output"},60)
        self.poll("real output settings modal",lambda:self.node({"Apply to following shots"}),60)
        self.screenshot("output-dialog")
        self.click({"Cancel"},60)
        self.poll("camera after cancelling actual output dialogue",lambda:self.node({"Take Photo"}),90)
        self.unchanged(before,"modal open/cancel")
        assert self.generation()==bind
        # The same retained original enters the real editor and returns,
        # including actual fit-render receipt and post-return frozen framing.
        self.click({"Latest shot"},60)
        self.poll("real editor export entry",lambda:self.node({"Export"}),120)
        def ready():
            nodes=[n for n in self.nodes().iter("node") if n.get("package")==PACKAGE]
            return any(name in n.get("text","") for n in nodes) and any("Fit-to-window preview" in n.get("text","") for n in nodes)
        self.poll("real same-original fit preview",ready,180)
        self.screenshot("same-original-editor")
        self.click({"Back to camera"},60)
        self.poll("real camera after editor return",lambda:self.node({"Take Photo"}),120)
        self.unchanged(before,"same-original editor return")
        assert hashlib.sha256(self.adb("exec-out","run-as",PACKAGE,"cat","files/camera/"+name)).hexdigest()==sha
        again=self.capture("real-returned-raw","DNG")["captureReport"]
        assert abs(again["choice"]["confirmedZoom"]-zoom)<.0001 and abs(again["rawCropRatio"]-zoom)<.0001,again
        # Take the ART evidence before we instrument/deoptimize for the
        # optional trace; do not compare time or pretend call counts are fps.
        real_log=self.logs()
        warnings=[int(x) for x in re.findall(r"Method exceeds compiler instruction limit: (\d+) in void com\.argentroom\.app\.camera\.SpCameraScreenKt\.SpCameraContent\(",real_log)]
        jit=[l.split(" to compile ",1)[0].split("Compiler allocated ",1)[-1]
            for l in real_log.splitlines() if "Compiler allocated " in l and "SpCameraScreenKt.SpCameraContent(" in l]
        self.results.append({"case":"untraced-camera-and-art","actualZoom":zoom,
            "sameOriginalRetained":True,"sameZoomAfterEditor":True,"noAutomaticExposure":True,
            "rootPathologicalWarningCount":len(warnings),"rootWarningCodeUnits":sorted(set(warnings)),
            "rootJitCompilerAllocationLog":jit})
        self.save_results()
        # Optional real method trace: a missing/incomplete profile is reported
        # explicitly, never used to turn the preceding ordinary proof green.
        valid_trace=False
        try:
            self.click({"1×","1x","1"},45)
            self.poll("actual unity shutter before profile",lambda:self.node({"Take Photo"}),90)
            self.trace("idle")
            result=self.trace("zoom",self.swipe_args())
            valid_trace=any(k.endswith(".SpCameraContent") and n>0 for k,n in result["methodEntries"].items())
            if not valid_trace:self.results.append({"case":"trace","status":"no actual root entries"})
        except (RuntimeError,AssertionError,ValueError,OSError) as e:
            self.results.append({"case":"trace","status":"unverified","reason":str(e)})
            self.shell("am","profile","stop",PACKAGE,check=False,timeout=30)
        self.save_results()
        if valid_trace:
            self.poll("actual ordinary shutter after method trace",lambda:self.node({"Take Photo"}),120)
            traced=self.capture("real-after-trace","DNG")["captureReport"]
            actual=traced["choice"]["confirmedZoom"]
            self.results.append({"case":"trace-actual-zoom","actualZoom":actual,"validGesture":actual>1.01,
                "instrumented":True,"notBenchmark":True})
            self.save_results()

if __name__=="__main__":
    p=argparse.ArgumentParser();p.add_argument("--serial",required=True);p.add_argument("--out",required=True,type=Path)
    a=p.parse_args();s=Comparison(a.serial,a.out)
    try:s.run()
    finally:
        s.save_results()
        try:s.screenshot("final")
        except Exception:pass
