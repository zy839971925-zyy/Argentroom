#!/usr/bin/env python3
"""Focused actual Android P0 and Auto unity on the fixed release candidate.
Public emulator, no OEM 0.6/50MP claims. GPL-3.0-or-later."""
import argparse,json,re,struct
from collections import Counter
from pathlib import Path
from PIL import Image
from camera_avd_smoke import PACKAGE
from camera_combined_optic_avd import NativeSmoke,native_entry,matching_node

NOTE="Original finder · live film look only in regular camera"

def dng_facts(path):
    # Independent TIFF directory examination of the actual saved emulated
    # RAW, not an invented dimension from the UI or the app's own receipt.
    data=path.read_bytes()
    order={b"II":"<",b"MM":">"}[data[:2]]
    def val(fmt, at): return struct.unpack_from(order+fmt,data,at)[0]
    assert val("H",2)==42
    at=val("I",4)
    n=val("H",at)
    tags={}
    for i in range(n):
        pos=at+2+i*12
        k,t,c=struct.unpack_from(order+"HHI",data,pos)
        if k not in (256,257,258,262,33421,33422,50829): continue
        fmt={1:"B",3:"H",4:"I"}[t]
        unit=struct.calcsize(fmt)
        start=pos+8 if c*unit<=4 else val("I",pos+8)
        tags[k]=list(struct.unpack_from(order+str(c)+fmt,data,start))
    assert tags[258]==[16] and tags[262]==[32803] and tags[33421]==[2,2]
    assert sorted(tags[33422])==[0,1,1,2]
    width,height=tags[256][0],tags[257][0]
    area=tags[50829];assert 0<=area[0]<area[2]<=height and 0<=area[1]<area[3]<=width
    return {"raw":[width,height],"cfa":tags[33422],"activeArea":area}

def generation(s):
    logs=s.shell("logcat","-d","-v","brief")
    rows=re.findall(r"camera bound generation=(\d+)[^\n]*",logs)
    assert rows,"no actual CameraX binding"
    return rows[-1]

def ordinary_state(s):
    return s.node({"Original · look off"},clickable=False)

def run(s):
    assert s.shell("getprop","ro.kernel.qemu").strip()=="1"
    s.shell("pm","grant",PACKAGE,"android.permission.CAMERA")
    s.shell("pm","grant",PACKAGE,"android.permission.POST_NOTIFICATIONS",check=False)
    s.shell("am","start","-W","-n",PACKAGE+"/.MainActivity")
    s.click({"Camera"},120,lower_action=True)
    s.poll("ordinary real rear finder",lambda:s.node({"Take Photo"}),100)
    s.poll("ordinary default-off finder",lambda:ordinary_state(s),45)
    old_generation=generation(s)
    zoom=s.poll("actual accessible zoom wheel",lambda:matching_node(s,
        lambda n:"Zoom · tap a mark or slide to adjust" in n.get("content-desc",""),False),60)
    x1,y1,x2,y2=s.bounds(zoom);w=x2-x1;y=(y1+y2)//2
    assert w>35
    before=s.originals().copy();prints=s.prints().copy()
    s.shell("input","swipe",str(x1+w//8),str(y),str(x2-w//8),str(y),"550")
    s.poll("ordinary zoom drag settles",lambda:s.node({"Take Photo"}),100)
    assert s.originals()==before and s.prints()==prints,"drag fired exposure"
    zoomed=s.capture("p0-ordinary-zoomed-before-unity","DNG")
    zr=zoomed["captureReport"]
    assert zr["choice"]["confirmedZoom"]>1.01 and zr["rawCropRatio"]>1.01,zr
    assert generation(s)==old_generation,"digital zoom rebound CameraX"
    before=s.originals().copy();prints=s.prints().copy()
    # The actual 1x optical shortcut, not a synthetic zoom command or
    # alternate API, must keep the current ordinary Auto camera.
    s.click({"1×"},60)
    s.poll("actual ordinary unity shortcut retains original finder",lambda:ordinary_state(s),45)
    s.poll("actual unity settles with shutter",lambda:s.node({"Take Photo"}),120)
    assert generation(s)==old_generation,"Auto unity opened another camera"
    assert s.originals()==before and s.prints()==prints,"unity shortcut fired exposure"
    logs=s.shell("logcat","-d","-v","brief")
    anchor_logged=bool(re.search(r"optic auto-stop .*target=1\.0(?:\s|$)",logs))
    if not anchor_logged:
        # A single public rear-camera finder can expose just a 1x reset mark:
        # CameraZoomRing calls CameraControl directly when there is no real
        # physical optical anchor. This is a valid user action, not proof of
        # the new multi-camera retainAutoUnityStop branch. Its explicit
        # physical-alias/parent behavior is verified by the host contract.
        ztrace=zr["choice"]["trace"]
        request=next((line for line in logs.splitlines()
            if "trace="+ztrace+" request " in line and "previewChild=null" in line),None)
        assert request and zr["choice"]["selectedEquivalentMm"] is None
        print("AVD single public camera reset: no physical-anchor callback claimed",flush=True)
    first=s.capture("p0-ordinary-unity-before-native","DNG")
    fr=first["captureReport"]
    assert abs(fr["choice"]["confirmedZoom"]-1.0)<.01 and fr["rawCropRatio"]<=1.01,fr
    assert generation(s)==old_generation and ordinary_state(s)
    s.results.append({"case":"actual-auto-unity-no-native-lock","zoomed":zr["choice"]["confirmedZoom"],
        "zoomedCrop":zr["rawCropRatio"],"unity":fr["choice"]["confirmedZoom"],
        "unityCrop":fr["rawCropRatio"],"sameGeneration":True,"noAutomaticExposure":True,
        "physicalAnchorCallbackObserved":anchor_logged})
    s.save_results()
    before=s.originals().copy();prints=s.prints().copy()
    native_entry(s)
    assert s.originals()==before and s.prints()==prints,"navigation triggered exposure"
    s.poll("native real original-only finder",lambda:s.node({NOTE},clickable=False),45)
    s.screenshot("native-pre-exposure")
    raw=s.capture_native("p0-real-native-raw","DNG")
    rp=raw["captureReport"]
    assert rp["choice"]["plan"]=="native_optic_raw" and rp["choice"]["strictRaw"] is True
    assert rp["nativeCapture"]["raw"] and rp["nativeCapture"]["maximum"] is False
    assert rp["nativeCapture"]["timestampNs"]>0 and len(raw["originals"])==1
    # Independently parse the same actual retained DNG, not its JPEG or
    # reported output resolution. This is the shared plane/active-area gate.
    facts=dng_facts(s.out/("p0-real-native-raw-"+raw["verifiedBoundOriginal"]))
    assert facts["raw"]==rp["nativeCapture"]["raw"],(facts,rp)
    raw["independentDng"]=facts
    s.save_results()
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
    assert len({x["verifiedBoundOriginal"] for x in (zoomed,first,raw,jpeg,final)})==5
    log=s.out.joinpath("live-logcat.txt").read_text(errors="replace")
    for x in (zoomed,first,final):
        trace=x["captureReport"]["choice"]["trace"]
        request=re.search(r"camera shot=(\d+) trace="+trace+r" request ",log)
        assert request
        n=request[1]
        assert re.search(r"camera shot="+n+r" saved jpeg .*dualRaw=true",log)
        assert re.search(r"camera shot="+n+r" trace="+trace+r" savedDngBytes=[1-9][0-9]*",log)
    trace=rp["choice"]["trace"]
    assert re.search(r"trace="+trace+r" geometry=ok",log),"native active-area geometry gate not observed"
    assert re.search(r"trace="+trace+r" raw-samples-matched=[1-9][0-9]*",log),"native RAW sample witness missing"
    assert re.search(r"trace="+trace+r" same-frame=true",log),"native same-frame evidence missing"
    s.out.joinpath("camera-service-after.txt").write_text(s.shell("dumpsys","media.camera"))
    s.results.append({"case":"p0-physical-ordinary-native-return","ordinary":first["verifiedBoundOriginal"],
        "nativeRaw":raw["verifiedBoundOriginal"],"nativeJpeg":jpeg["verifiedBoundOriginal"],
        "ordinaryReturnedRaw":final["verifiedBoundOriginal"],"noAutomaticExposure":True})
    s.save_results()
    print("ACTUAL_DEC30_UNITY_P0",json.dumps(s.results[-1]),flush=True)

if __name__=="__main__":
    p=argparse.ArgumentParser();p.add_argument("--serial",required=True);p.add_argument("--out",required=True,type=Path)
    a=p.parse_args();s=NativeSmoke(a.serial,a.out)
    try:run(s)
    finally:
        s.save_results()
        try:s.screenshot("p0-final")
        except Exception:pass
