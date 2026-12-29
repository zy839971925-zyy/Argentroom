#!/usr/bin/env python3
"""Real Argentroom debug APK / ordinary Android camera end to end; disposable virtual sensor only."""
import argparse
import json
from pathlib import Path
from camera_avd_smoke import Smoke, PACKAGE

def run(s):
    assert s.shell("getprop","ro.kernel.qemu").strip()=="1"
    s.shell("pm","grant",PACKAGE,"android.permission.CAMERA")
    s.shell("pm","grant",PACKAGE,"android.permission.POST_NOTIFICATIONS",check=False)
    s.shell("am","start","-W","-n",PACKAGE+"/.MainActivity")
    s.click({"Camera"},90,lower_action=True)
    s.poll("ordinary shutter",lambda:s.node({"Take Photo"}),90)
    unity=s.capture("ordinary-unity","DNG")["captureReport"]
    assert unity["choice"]["confirmedZoom"]==1
    label="Zoom · tap a mark or slide to adjust"
    def rail():
        return next((n for n in s.nodes().iter("node") if n.get("package")==PACKAGE
            and label in n.get("content-desc","") and n.get("enabled")=="true" and s.bounds(n)),None)
    knob=s.poll("real continuous zoom rail",rail,90)
    l,t,r,b=s.bounds(knob);w=r-l
    assert w>=40, (l,t,r,b)
    # Ordinary pointer event through the real UI rather than a fixed 2× mark.
    x0=l+w//4;x1=l+3*w//4;y=(t+b)//2
    s.shell("input","swipe",str(x0),str(y),str(x1),str(y),"420")
    shot=s.capture("after-continuous-zoom","DNG")["captureReport"]
    q=shot["choice"]["confirmedZoom"]
    assert q>1.05 and abs(shot["rawCropRatio"]-q)<.012,(q,shot)
    assert all(abs(a/q-b)<=3 for a,b in zip(shot["decoded"],shot["linearCrop"])),shot
    print("ACTUAL_OPTIC_PRODUCT_AVD",json.dumps({"unity":unity["choice"]["confirmedZoom"],"afterDrag":q,
        "decoded":shot["decoded"],"linearCrop":shot["linearCrop"],"input":shot["input"],
        "decoder":shot["precision"]["route"],"fallback":shot["fallback"]}),flush=True)
if __name__=="__main__":
    p=argparse.ArgumentParser();p.add_argument("--serial",required=True);p.add_argument("--out",type=Path,required=True);a=p.parse_args()
    s=Smoke(a.serial,a.out)
    try: run(s)
    finally:
        s.save_results()
        try: s.screenshot("actual-final")
        except Exception: pass
