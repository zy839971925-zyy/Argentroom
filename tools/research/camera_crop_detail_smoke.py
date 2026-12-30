"""One user journey on the public disposable AVD; never opens a physical phone."""
from pathlib import Path
import re
import time
import sys
from camera_avd_smoke import Smoke, PACKAGE

s = Smoke(sys.argv[1], Path(sys.argv[2]))
assert s.shell("getprop", "ro.kernel.qemu").strip() == "1"
s.shell("pm","grant",PACKAGE,"android.permission.CAMERA")
s.shell("pm","grant",PACKAGE,"android.permission.POST_NOTIFICATIONS",check=False)
s.shell("am","start","-W","-n",PACKAGE+"/.MainActivity")
s.click({"Camera"},120,lower_action=True)
wheel = s.poll("real zoom wheel",lambda:s.node({"Zoom · tap a mark or slide to adjust"},clickable=False),90)
x0,y0,x1,y1 = s.bounds(wheel)
x = x0 + (x1-x0)//4
y = (y0+y1)//2
# 280dpi x 60–80dp; the receipt, not a fixed 2x optical shortcut, verifies actual zoom.
s.shell("input","swipe",str(x),str(y),str(x+145),str(y),"620")
time.sleep(1.2)
capture=s.capture("main-digital-raw","DNG")
report=capture["captureReport"]
q=report["rawCropRatio"]
assert 1.4 < q < 4, ("no real digital crop",q)
# Inspect the encoded JPEG dimensions from its marker, not from its title.
# With this fresh preset (no border/extra opt-in crop), the saved photo must
# keep the actual source field after exactly one zoom crop, without upscale.
decoded, linear = report["decoded"], report["linearCrop"]
encoded = capture["developed"]["dimensions"]
assert all(abs(src-q*out) <= 2.5 for src,out in zip(decoded,linear)), (q,decoded,linear)
assert encoded==linear, ("actual public print changed pixel dimensions",encoded,linear)
neg=capture["verifiedBoundOriginal"]
s.click({"Latest shot"},45)
s.poll("same negative reopened in real editor",lambda:any(neg in t.get("text","") for t in s.nodes().iter("node")),150)
s.poll("developed fit",lambda:any("Fit-to-window preview" in t.get("text","") for t in s.nodes().iter("node")),180)
s.screenshot("developed-crop-open")
s.click({"Menu"},45)
for step in range(6):
    if s.node({"Preview loupe"}) is not None:
        break
    area=next((s.bounds(n) for n in s.nodes().iter("node") if n.get("package")==PACKAGE and n.get("scrollable")=="true" and s.bounds(n) and any(k.get("clickable")=="true" for k in n.iter("node"))),None)
    if area is None: break
    l,t,r,b=area
    s.shell("input","swipe",str((l+r)//2),str(t+(b-t)*4//5),str((l+r)//2),str(t+(b-t)//5),"380")
s.click({"Preview loupe"},35)
def label():
    for n in s.nodes().iter("node"):
        m=re.search(r"(\d+)×(\d+) px · preview pixels 1:1",n.get("text",""))
        if m:return tuple(map(int,m.groups()))
dimensions=s.poll("actual processed crop loupe",label,180)
# Old implementation cropped the 512px patch by the capture recipe a second time.
# Compare against the old upper bound even if the proxy is smaller than the requested loupe.
assert max(dimensions) > 512/q+2, (dimensions,q)
assert max(dimensions)<=512 and min(dimensions)>0
s.screenshot("actual-camera-crop-loupe")
s.results.append({"case":"actual-editor-loupe","zoom":q,"actual":dimensions,"priorUpperEdge":512/q})
s.save_results()
print("REAL_CAMERA_CROP_LOUPE",q,dimensions,"old upper bound",512/q)
