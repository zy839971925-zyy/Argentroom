# Temporary AVD harness; no OEM claims and no production code or credentials.
import argparse
from pathlib import Path
from camera_combined_optic_avd import NativeSmoke,native_entry,PACKAGE

a=argparse.ArgumentParser();a.add_argument("--serial",required=True);a.add_argument("--out",required=True,type=Path)
a=a.parse_args()
s=NativeSmoke(a.serial,a.out)
try:
    assert s.shell("getprop","ro.kernel.qemu").strip()=="1"
    s.shell("pm","grant",PACKAGE,"android.permission.CAMERA")
    s.shell("pm","grant",PACKAGE,"android.permission.POST_NOTIFICATIONS",check=False)
    s.shell("am","start","-W","-n",PACKAGE+"/.MainActivity")
    s.click({"Camera"},120,lower_action=True)
    s.poll("ordinary default shutter",lambda:s.node({"Take Photo"}),120)
    native_entry(s)
    before=s.originals().copy()
    raw=s.capture_native("selected-native-raw","DNG")
    r=raw["captureReport"]; assert r["choice"]["plan"]=="native_optic_raw" and r["fallback"]=="NONE"
    assert r["nativeCapture"]["timestampNs"]>0 and len(raw["originals"])==1,r
    s.click({"JPEG"},60)
    jpeg=s.capture_native("same-module-native-jpeg","JPEG")
    j=jpeg["captureReport"];assert j["choice"]["plan"]=="native_jpeg"
    assert j["nativeJpegCapture"]["cameraId"]==r["nativeCapture"]["cameraId"],j
    assert j["nativeJpegCapture"]["encoded"]==jpeg["originals"][0]["dimensions"],j
    assert len(s.originals()-before)==2,"unexpected exposure"
    s.click({"Return to regular camera"},45)
    s.poll("returned to working regular shutter",lambda:s.node({"Take Photo"}),120)
    s.screenshot("returned-to-ordinary-finder")
finally:
    s.save_results();s.screenshot("end")
