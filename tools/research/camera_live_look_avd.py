#!/usr/bin/env python3
"""Actual opt-in look on the compatible hardware-accelerated AVD finder.
Never claims hardware-phone timing; the Android emulator's emulated camera
produces a changing test scene. A-B-A off/on/off and independent histogram
distance reject a badge-only or black view. Two real camera shutters must
still yield same-shutter genuine DNG and developed JPEG receipts.
SPDX-License-Identifier: GPL-3.0-or-later
"""
import argparse
import json
import re
import time
from pathlib import Path
from PIL import Image, ImageStat
from camera_avd_smoke import PACKAGE, Smoke

OFF="Raw viewfinder · film look appears when developed"
ON="SDR viewfinder · approximate film look, final development separate"
OPTION="Live film look (approximate)"


class LiveProof(Smoke):
    def generation(self):
        logs=self.shell("logcat","-d","-v","brief")
        rows=re.findall(r"camera bound generation=(\d+)[^\n]*",logs)
        assert rows, "no actual camera session diagnostic"
        return rows[-1]

    def find(self, label):
        return self.node({label},clickable=False)

    def toggle(self):
        self.click({"Original & composition"},45)
        self.click({OPTION},45)

    def frame_sequence(self,label,description):
        gate=self.poll("actual finder "+description,lambda:self.find(description),90)
        x1,y1,x2,y2=self.bounds(gate)
        assert x2-x1>=240 and y2-y1>=240, self.bounds(gate)
        # The real viewfinder region, not the changed badge. Exclude edges,
        # optional histogram and focus indicator. All sequences use the same crop.
        w,h=x2-x1,y2-y1
        box=(x1+w//5,y1+h//4,x2-w//5,y2-h//4)
        results=[]
        for i in range(4):
            name=f"{label}-{i}"
            self.screenshot(name)
            with Image.open(self.out/(name+".png")) as image:
                crop=image.convert("RGB").crop(box)
                stat=ImageStat.Stat(crop)
                assert sum(stat.mean)>30 and max(stat.stddev)>5, "black/flat finder rather than live camera"
                hist=crop.histogram()
                results.append({"mean":stat.mean,"histogram":[sum(hist[c*256+i:c*256+i+16])/crop.width/crop.height
                    for c in range(3) for i in range(0,256,16)]})
            time.sleep(.45)
        return box,results

    @staticmethod
    def hist_distance(a,b):
        h=lambda rows:[sum(values)/len(rows) for values in zip(*(r["histogram"] for r in rows))]
        return sum(abs(x-y) for x,y in zip(h(a),h(b)))/6

    def run(self):
        assert self.shell("getprop","ro.kernel.qemu").strip()=="1"
        self.shell("pm","grant",PACKAGE,"android.permission.CAMERA")
        self.shell("pm","grant",PACKAGE,"android.permission.POST_NOTIFICATIONS",check=False)
        self.shell("am","start","-W","-n",PACKAGE+"/.MainActivity")
        self.click({"Camera"},90,lower_action=True)
        self.poll("actual ordinary shutter",lambda:self.node({"Take Photo"}),90)
        generation=self.generation()
        off_box,off=self.frame_sequence("original-before",OFF)
        self.toggle()
        self.poll("actual approximate preview status",lambda:self.find("Approx. film look"),120)
        active_box,active=self.frame_sequence("look-on",ON)
        assert generation==self.generation(),"look enable rebound CameraX"
        self.toggle()
        after_box,after=self.frame_sequence("original-after",OFF)
        assert generation==self.generation(),"look disable rebound CameraX"
        assert off_box==active_box==after_box,"viewfinder geometry changed"
        normal=self.hist_distance(off,after)
        before=self.hist_distance(off,active)
        following=self.hist_distance(active,after)
        row={"case":"real-compatible-finder-ABA","generation":generation,"crop":off_box,
            "originalVsOriginalHistogramDistance":normal,
            "originalVsLookHistogramDistance":before,"lookVsOriginalHistogramDistance":following,
            "before":off,"on":active,"after":after}
        self.results.append(row);self.save_results()
        assert min(before,following)>max(.015,normal*1.25),"no repeatable actual finder colour effect above temporal variation"
        self.toggle()
        self.poll("real look on again",lambda:self.find("Approx. film look"),90)
        assert generation==self.generation()
        a=self.capture("look-on-actual-raw","DNG")
        self.poll("actual ordinary shutter ready again",lambda:self.node({"Take Photo"}),120)
        generation2=self.generation()
        self.toggle()
        self.poll("real unfiltered available",lambda:self.find(OFF),90)
        assert generation2==self.generation(),"disable rebound CameraX between shutters"
        b=self.capture("look-off-actual-raw","DNG")
        assert a["verifiedBoundOriginal"]!=b["verifiedBoundOriginal"]
        assert a["captureReport"]["input"]==b["captureReport"]["input"]=="DNG"
        self.results.append({"case":"real-raw-and-print-independent",
            "on":a["captureReport"]["precision"],"off":b["captureReport"]["precision"],
            "distinctOriginals":True,"scope":"emulated camera, no physical device claim"})
        self.save_results()


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--serial",default="emulator-5554")
    p.add_argument("--out",type=Path,required=True)
    a=p.parse_args()
    test=LiveProof(a.serial,a.out)
    try:
        test.run()
    finally:
        test.save_results()
        test.out.joinpath("logcat.txt").write_bytes(test.adb("logcat","-d","-v","threadtime",check=False,timeout=30))
        try:test.screenshot("final-state")
        except Exception:pass


if __name__=="__main__":main()
