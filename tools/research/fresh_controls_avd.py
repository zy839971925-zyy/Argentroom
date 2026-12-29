#!/usr/bin/env python3
"""Exercise the newly visible calibration controls on the actual disposable
Android app; previous f78 proves repeated varying EV, not repeated here."""
import argparse
from pathlib import Path
from fresh_calibration_avd import FreshSmoke, evidence
from native_optic_product_avd import matching_node
from camera_avd_smoke import PACKAGE

LABEL="Per-shot RAW calibration (experimental)"

def draft(s,apply):
    s.click({"Capture output"},60)
    # The new normal capture-output card is accessible without opening the
    # Sensor experiments disclosure. On small viewports, scroll only its
    # actual visible scroll area.
    for attempt in range(5):
        node=matching_node(s,lambda n:LABEL in n.get("text","") or LABEL in n.get("content-desc",""))
        if node is not None:
            a,b,c,d=s.bounds(node)
            assert node.get("checked")=="false",node.attrib
            s.screenshot("new-calibration-visible-"+("apply" if apply else "cancel"))
            s.shell("input","tap",str((a+c)//2),str((b+d)//2))
            def checked():
                current=matching_node(s,lambda n:LABEL in n.get("text","") or LABEL in n.get("content-desc",""))
                return current if current is not None and current.get("checked")=="true" else None
            s.poll("actual visibly checked calibration switch",checked,45)
            break
        root=s.nodes()
        areas=[s.bounds(n) for n in root.iter("node") if n.get("package")==PACKAGE and n.get("scrollable")=="true"]
        areas=[x for x in areas if x]
        assert areas,"capture-output scroll area unavailable"
        a,b,c,d=max(areas,key=lambda z:(z[2]-z[0])*(z[3]-z[1]))
        s.shell("input","swipe",str((a+c)//2),str(b+(d-b)*4//5),str((a+c)//2),str(b+(d-b)//5),"400")
    else:raise AssertionError("new per-shot control not reachable outside sensor experiments")
    s.click({"Apply to following shots"} if apply else {"Cancel"},45)
    s.poll("real camera shutter remains available",lambda:s.node({"Take Photo"}),100)

def run(s):
    assert s.shell("getprop","ro.kernel.qemu").strip()=="1"
    s.shell("pm","grant",PACKAGE,"android.permission.CAMERA")
    s.shell("pm","grant",PACKAGE,"android.permission.POST_NOTIFICATIONS",check=False)
    s.shell("am","start","-W","-n",PACKAGE+"/.MainActivity")
    s.click({"Camera"},120,lower_action=True)
    draft(s,False)
    normal=s.capture("ordinary-after-cancel","DNG")
    evidence(s,normal,"ordinary-after-cancel",False)
    draft(s,True)
    fresh=s.capture("fresh-from-visible-switch","DNG")
    evidence(s,fresh,"fresh-from-visible-switch",True)
    before=s.originals().copy();prints=s.prints().copy()
    s.click({"Return to ordinary capture"},45)
    s.poll("normal camera after leaving explicit calibration without exposure",lambda:s.node({"Take Photo"}),100)
    assert s.originals()==before and s.prints()==prints
    s.screenshot("returned-ordinary-without-exposure")
    s.save_results()

if __name__=="__main__":
    p=argparse.ArgumentParser();p.add_argument("--serial",required=True);p.add_argument("--out",type=Path,required=True);a=p.parse_args()
    s=FreshSmoke(a.serial,a.out)
    try:run(s)
    finally:
        s.save_results()
        try:s.screenshot("calibration-control-final")
        except Exception:pass
