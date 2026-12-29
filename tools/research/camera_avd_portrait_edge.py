#!/usr/bin/env python3
"""One actual, disposable AVD portrait 135 RAW/print proof; no source injection.
Uses the previously built camera-return binary. GPL-3.0-or-later, Argentroom."""
import argparse
import hashlib
import json
import re
import time
from pathlib import Path
from camera_avd_smoke import Smoke, PACKAGE, ROOT


class PortraitEdgeSmoke(Smoke):
    def reveal(self, labels, attempts=10):
        # Scroll the real application's dialog, never a hard-coded private
        # setting, synthetic capture result or guessed physical device.
        for _ in range(attempts + 1):
            node = self.node(labels)
            if node is not None:
                return node
            root = self.nodes()
            candidates = [(self.bounds(n), n) for n in root.iter("node")
                          if n.get("package") == PACKAGE and n.get("scrollable") == "true"
                          and self.bounds(n)]
            if not candidates:
                raise RuntimeError(f"No actual dialog scroll region while revealing {labels}")
            (x1, y1, x2, y2), _ = max(candidates,
                key=lambda pair: (pair[0][2]-pair[0][0])*(pair[0][3]-pair[0][1]))
            x = x2 - max(16, (x2-x1)//10)
            h = y2-y1
            self.shell("input","swipe",str(x),str(y1+int(.82*h)),str(x),str(y1+int(.24*h)),"420")
            time.sleep(.4)
        self.screenshot("missing-output-option")
        raise RuntimeError(f"Cannot reveal actual output control {labels}")

    def tap_node(self, node):
        x1,y1,x2,y2=self.bounds(node)
        self.shell("input","tap",str((x1+x2)//2),str((y1+y2)//2))

    def switch(self, label, checked):
        n = self.reveal({label})
        def state(node):
            values={child.get("checked") for child in node.iter("node") if child.get("checkable")=="true"}
            if len(values)!=1 or not values<= {"true","false"}:
                raise RuntimeError(f"Actual switch state for {label} is not observable: {node.attrib}")
            return values.pop()=="true"
        current=state(n)
        if current!=checked:
            self.tap_node(n)
            self.poll(f"{label} actual state",lambda: (x:=self.node({label})) is not None and state(x)==checked,30)
        return checked

    @staticmethod
    def shutter_settings(properties):
        # java.util.Properties escapes JSON's colons. The actual recipe is
        # still parsed and asserted; never infer it from a UI button alone.
        lines=properties.read_text(encoding="iso-8859-1").splitlines()
        values=[s.split("=",1)[1] for s in lines if s.startswith("shotSettings=")]
        assert len(values)==1, "missing same-shutter output recipe"
        return json.loads(values[0].replace("\\:",":").replace("\\=","="))

    def run(self):
        assert self.shell("getprop","ro.kernel.qemu").strip()=="1","not an AVD"
        self.out.joinpath("camera-service-before.txt").write_text(self.shell("dumpsys","media.camera"))
        self.shell("pm","grant",PACKAGE,"android.permission.CAMERA")
        self.shell("pm","grant",PACKAGE,"android.permission.POST_NOTIFICATIONS",check=False)
        self.shell("am","start","-W","-n",PACKAGE+"/.MainActivity")
        self.click({"Camera"},90,lower_action=True)
        self.poll("actual rear camera ready",lambda:self.node({"Take Photo"}),90)
        self.click({"Capture output"},45)
        self.poll("actual output dialog",lambda: any(n.get("text")=="Capture output"
            for n in self.nodes().iter("node") if n.get("package")==PACKAGE),30)
        self.switch("Show Film Edge",True)
        self.switch("Preserve composition",True)
        self.tap_node(self.reveal({"135"}))
        self.poll("135 control after selection",lambda:self.node({"135"}),30)
        self.screenshot("actual-output-135-preserve")
        self.out.joinpath("actual-output-selection.xml").write_bytes(self.out.joinpath("latest-window.xml").read_bytes())
        self.click({"Apply to following shots"},45)
        self.poll("rear finder again",lambda:self.node({"Take Photo"}),90)
        self.click({"2×","2x","2"},30)
        capture=self.capture("portrait-135-2x","DNG")
        report=capture["captureReport"]
        settings=self.shutter_settings(self.out/"portrait-135-2x-receipt.properties")
        preset=settings.get("outputPreset")
        assert preset and preset["filmEdge"] is True and preset["format"]=="135"
        assert preset["preserveComposition"] is True and preset["mode"]=="strip"
        assert report["choice"]["confirmedZoom"]==2 and report["rawCropRatio"]==2
        src,crop=report["decoded"],report["linearCrop"]
        assert src[0]<src[1] and crop[0]<crop[1], "actual original/crop not portrait"
        assert all(abs(a-2*b)<=2 for a,b in zip(src,crop))
        rendered,canvas,encoded=report["rendered"],report["canvas"],report["encoded"]
        assert rendered[0]<rendered[1] and canvas[0]<canvas[1], "film edge rotated portrait into landscape"
        assert all(a>=b for a,b in zip(rendered,crop)),"preserve composition shrunk an actual input axis"
        assert rendered!=crop,"selected physical rebate did not produce a canvas"
        assert encoded==canvas==capture["developed"]["dimensions"],"actual JPEG bounds disagree with receipt"
        self.results.append({"case":"portrait-135-geometry","recipe":preset,
            "decoded":src,"linearCrop":crop,"physicalRebateRender":rendered,
            "finalCanvas":canvas,"actualEncodedJpeg":encoded})
        self.save_results()
        expected=capture["verifiedBoundOriginal"]
        digest=next(x["sha256"] for x in capture["originals"] if x["name"]==expected)
        self.click({"Latest shot"},45)
        self.poll("real editor export control",lambda:self.node({"Export"}),120)
        def ready():
            nodes=[n for n in self.nodes().iter("node") if n.get("package")==PACKAGE]
            same=any(expected in n.get("text","") for n in nodes)
            status=next((n.get("text") for n in nodes if "Fit-to-window preview" in n.get("text","")),None)
            return status if same and status else None
        preview=self.poll("actual same-original framed editor preview",ready,180)
        self.screenshot("same-portrait-original-editor")
        source=self.adb("exec-out","run-as",PACKAGE,"cat",f"{ROOT}/{expected}")
        assert hashlib.sha256(source).hexdigest()==digest,"editor changed original source"
        self.results.append({"case":"same-original-editor","source":expected,
            "sourceSha256":digest,"editorStatus":preview,"originalUnchanged":True})
        self.save_results()


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--serial",default="emulator-5554");p.add_argument("--out",type=Path,required=True)
    a=p.parse_args();s=PortraitEdgeSmoke(a.serial,a.out)
    try:s.run()
    finally:
        s.save_results()
        for cmd,name in [(("logcat","-d","-v","threadtime"),"logcat.txt"),
                         (("shell","dumpsys","media.camera"),"camera-service.txt"),
                         (("shell","dumpsys","activity","activities"),"activities.txt")]:
            try:a.out.joinpath(name).write_bytes(s.adb(*cmd,check=False,timeout=30))
            except Exception as failure:a.out.joinpath(name+".unavailable").write_text(str(failure))
        try:s.screenshot("final-state")
        except Exception:pass


if __name__=="__main__": main()
