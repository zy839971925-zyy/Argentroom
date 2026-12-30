#!/usr/bin/env python3
"""Focused actual Android P0 plus native finder contrast on the fixed release candidate.
Public emulator, no OEM 0.6/50MP claims. GPL-3.0-or-later."""
import argparse,json,re
from collections import Counter
from pathlib import Path
from PIL import Image
from camera_avd_smoke import PACKAGE
from camera_combined_optic_avd import NativeSmoke,native_entry

NOTE="Original finder · live film look only in regular camera"

def luminance(rgb):
    v=[x/255. for x in rgb]
    a=[x/12.92 if x<=.04045 else ((x+.055)/1.055)**2.4 for x in v]
    return sum(x*y for x,y in zip(a,(.2126,.7152,.0722)))

def note_contrast(s):
    node=s.poll("native explicit original-only note",lambda:s.node({NOTE},clickable=False),45)
    rect=s.bounds(node)
    s.screenshot("native-original-note-contrast")
    with Image.open(s.out/"native-original-note-contrast.png") as image:
        colors=Counter(image.convert("RGB").crop(rect).getdata())
    background,n=colors.most_common(1)[0]
    assert background==(24,24,24),"unexpected native bench background"
    # Real interior glyph pixels occur many times; never use a lone edge hot pixel.
    solid=max((color for color,count in colors.items() if count>=20),key=luminance)
    ratio=(luminance(solid)+.05)/(luminance(background)+.05)
    print("ACTUAL_NATIVE_NOTE_CONTRAST",background,solid,ratio,rect,flush=True)
    assert ratio>=4.5,"essential native capture note is below WCAG AA"
    s.results.append({"case":"real-native-note-contrast","background":background,
        "glyph":solid,"contrast":ratio,"bounds":rect})
    s.save_results()

def run(s):
    assert s.shell("getprop","ro.kernel.qemu").strip()=="1"
    s.shell("pm","grant",PACKAGE,"android.permission.CAMERA")
    s.shell("pm","grant",PACKAGE,"android.permission.POST_NOTIFICATIONS",check=False)
    s.shell("am","start","-W","-n",PACKAGE+"/.MainActivity")
    s.click({"Camera"},120,lower_action=True)
    first=s.capture("p0-ordinary-before-native","DNG")
    before=s.originals().copy();prints=s.prints().copy()
    native_entry(s)
    assert s.originals()==before and s.prints()==prints,"navigation triggered exposure"
    note_contrast(s)
    raw=s.capture_native("p0-real-native-raw","DNG")
    rp=raw["captureReport"]
    assert rp["choice"]["plan"]=="native_optic_raw" and rp["choice"]["strictRaw"] is True
    assert rp["nativeCapture"]["raw"] and rp["nativeCapture"]["maximum"] is False
    assert rp["nativeCapture"]["timestampNs"]>0 and len(raw["originals"])==1
    s.click({"JPEG"},60)
    jpeg=s.capture_native("p0-real-native-jpeg","JPEG")
    jp=jpeg["captureReport"];fact=jp["nativeJpegCapture"]
    assert jp["choice"]["plan"]=="native_jpeg"
    assert fact["frame"]>=0 and fact["cameraId"]==rp["nativeCapture"]["cameraId"]
    assert fact["encoded"]==jpeg["originals"][0]["dimensions"] and len(jpeg["originals"])==1
    before=s.originals().copy();prints=s.prints().copy()
    s.click({"Return to regular camera"},50)
    s.poll("ordinary camera ready after native",lambda:s.node({"Take Photo"}),120)
    assert s.originals()==before and s.prints()==prints,"return triggered exposure"
    s.poll("ordinary original look default",lambda:s.node({"Original · look off"},clickable=False),45)
    final=s.capture("p0-ordinary-after-native",None)
    fp=final["captureReport"]
    assert fp["choice"]["plan"]!="native_optic_raw" and fp["choice"]["requestedRaw"] is True
    if fp["input"]=="JPEG":
        assert fp["fallback"]=="RAW_PAIR_UNAVAILABLE",fp
        before=s.originals().copy();prints=s.prints().copy()
        s.click({"Reopen the same lens"},60)
        s.poll("ordinary reconnect without shutter",lambda:s.node({"Take Photo"}),100)
        assert s.originals()==before and s.prints()==prints
        final=s.capture("p0-ordinary-after-explicit-reconnect","DNG")
        fp=final["captureReport"]
    assert fp["input"]=="DNG" and fp["fallback"]=="NONE" and fp["precision"]["route"]=="LIBRAW_NATIVE"
    assert len({x["verifiedBoundOriginal"] for x in (first,raw,jpeg,final)})==4
    log=s.out.joinpath("live-logcat.txt").read_text(errors="replace")
    for x in (first,final):
        trace=x["captureReport"]["choice"]["trace"]
        request=re.search(r"camera shot=(\d+) trace="+trace+r" request ",log)
        assert request
        n=request[1]
        assert re.search(r"camera shot="+n+r" saved jpeg .*dualRaw=true",log)
        assert re.search(r"camera shot="+n+r" trace="+trace+r" savedDngBytes=[1-9][0-9]*",log)
    s.out.joinpath("camera-service-after.txt").write_text(s.shell("dumpsys","media.camera"))
    s.results.append({"case":"p0-physical-ordinary-native-return","ordinary":first["verifiedBoundOriginal"],
        "nativeRaw":raw["verifiedBoundOriginal"],"nativeJpeg":jpeg["verifiedBoundOriginal"],
        "ordinaryReturnedRaw":final["verifiedBoundOriginal"],"noAutomaticExposure":True})
    s.save_results()
    print("ACTUAL_DEC30_P0",json.dumps(s.results[-1]),flush=True)

if __name__=="__main__":
    p=argparse.ArgumentParser();p.add_argument("--serial",required=True);p.add_argument("--out",required=True,type=Path)
    a=p.parse_args();s=NativeSmoke(a.serial,a.out)
    try:run(s)
    finally:
        s.save_results()
        try:s.screenshot("p0-final")
        except Exception:pass
