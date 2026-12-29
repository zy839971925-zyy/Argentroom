#!/usr/bin/env python3
"""Actual public CameraX ordinary and opt-in fresh RAW on a disposable API35 AVD.
No injected CameraResult, source pixels or test-only application camera path.
Each intentional shutter goes through the real app and its durable print receipt.
"""
import argparse
from pathlib import Path
import datetime as dt
import hashlib
import json
import re
import struct
import time
from camera_avd_smoke import Smoke, PACKAGE
from native_optic_product_avd import matching_node, click_pred

FRESH = "Same-frame CameraX RAW (experimental)"


def read_tiff(file):
    data=file.read_bytes()
    endian={b"II":"<",b"MM":">"}[data[:2]]
    def unpack(fmt,pos):
        return struct.unpack_from(endian+fmt,data,pos)
    assert unpack("H",2)[0]==42
    widths={1:1,2:1,3:2,4:4,5:8,7:1,9:4,10:8,11:4,12:8,13:4}
    fmt={1:"B",3:"H",4:"I",9:"i",11:"f",13:"I"}
    def ifd(offset):
        count=unpack("H",offset)[0]; assert count<=1024
        tags={}
        for i in range(count):
            slot=offset+2+12*i
            key,typ,n=unpack("HHI",slot)
            if not 0<n<=32768 or typ not in widths:
                continue
            size=n*widths[typ]
            pos=slot+8 if size<=4 else unpack("I",slot+8)[0]
            assert 0<=pos<=len(data)-size
            if typ==2: value=data[pos:pos+size].rstrip(b"\0").decode("ascii",errors="replace")
            elif typ in (5,10): value=[list(unpack("II" if typ==5 else "ii",pos+8*j)) for j in range(n)]
            elif typ in fmt: value=list(unpack(fmt[typ]*n,pos))
            else: continue
            tags[key]=value
        return tags
    primary=ifd(unpack("I",4)[0])
    exif=dict(primary)
    if 34665 in primary:
        exif.update(ifd(primary[34665][0]))
    raw=primary
    if raw.get(262)!=[32803]:
        candidates=[ifd(x) for x in primary.get(330,[]) if x]
        raw,= [x for x in candidates if x.get(262)==[32803]]
    assert raw[258]==[16] and raw[259]==[1],raw.get(259)
    offsets=raw.get(273,raw.get(324));sizes=raw.get(279,raw.get(325))
    assert offsets and sizes and len(offsets)==len(sizes)
    h=hashlib.sha256()
    for p,n in zip(offsets,sizes):
        assert p>=8 and n>0 and p+n<=len(data)
        h.update(data[p:p+n])
    return {"dateTime":exif.get(306),"dateTimeOriginal":exif.get(36867),
            "exposureFraction":exif[33434][0],"iso":exif[34855][0],
            "encodedRawSize":[raw[256][0],raw[257][0]],"mosaicSha256":h.hexdigest()}


def camera_ev(s,up,steps):
    s.click({"Develop metering"},45)
    name="Increase camera exposure" if up else "Decrease camera exposure"
    target=s.poll("actual public hardware-exposure button",lambda:s.node({name}),45)
    for _ in range(steps):
        target=s.poll("hardware EV step acknowledged and enabled",lambda:s.node({name}),60)
        x1,y1,x2,y2=s.bounds(target)
        s.shell("input","tap",str((x1+x2)//2),str((y1+y2)//2))
        time.sleep(.6)
    s.screenshot("sensor-ev-"+("raised" if up else "lowered"))
    s.shell("input","keyevent","KEYCODE_BACK")
    s.poll("real camera shutter after changing hardware EV",lambda:s.node({"Take Photo"}),90)


def open_fresh(s):
    s.click({"Capture output"},60)
    s.click({"Sections"},45)
    s.click({"Sensor experiments"},45)
    s.click({"Sensor experiments"},45)
    # Section navigation scrolls to the heading. Its expanded contents can
    # extend beyond the dialog on a smaller screen. Scroll ONLY this live
    # application's real scroll area, never use a guessed device coordinate.
    for attempt in range(8):
        button=matching_node(s,lambda n:FRESH in n.get("text","") or FRESH in n.get("content-desc",""))
        if button is not None:
            a,b,c,d=s.bounds(button)
            s.shell("input","tap",str((a+c)//2),str((b+d)//2))
            s.screenshot("fresh-real-option-selected")
            break
        root=s.nodes()
        areas=[s.bounds(n) for n in root.iter("node") if n.get("package")==PACKAGE and n.get("scrollable")=="true"]
        areas=[x for x in areas if x]
        if not areas: raise AssertionError("capture-output scroll area not visible")
        a,b,c,d=max(areas,key=lambda z:(z[2]-z[0])*(z[3]-z[1]))
        s.shell("input","swipe",str((a+c)//2),str(b+(d-b)*4//5),str((a+c)//2),str(b+(d-b)//5),"450")
    else: raise AssertionError("same-frame experiment not reachable")
    s.click({"Apply to following shots"},45)
    s.poll("exact new real RAW session ready",lambda:s.node({"Take Photo"}),100)


def evidence(s,row,label,fresh):
    report=row["captureReport"]
    trace=report["choice"]["trace"]
    assert report["input"]=="DNG" and report["fallback"]=="NONE",report
    path=s.out/(label+"-"+row["verifiedBoundOriginal"])
    tags=read_tiff(path)
    log=(s.out/"live-logcat.txt").read_text(errors="replace")
    # The app reports the exact same-frame result and an independent
    # RAW_SENSOR-plane vs emitted TIFF sparse value comparison.
    if fresh:
        assert report["choice"]["plan"]=="fresh_camerax_raw",report
        match=re.search(r"trace="+trace+r" fresh raw-frame frame=(\d+) exposureNs=(\d+) iso=(\d+) aeIndex=(-?\d+|null) pixelMode=(\d+|null) width=(\d+) height=(\d+) samples=(\d+)",log)
        assert match,"no exact RAW-frame verifier trace for "+trace
        frame,ns,iso,ae,mode,w,h,samples=match.groups()
        assert int(samples)>=200 and tags["encodedRawSize"]==[int(w),int(h)]
        n,d=tags["exposureFraction"]; assert d>0
        assert abs(n*1_000_000_000-int(ns)*d)<=d*2,(tags,match[0])
        assert tags["iso"]==int(iso),(tags,match[0])
        fact=report.get("nativeCapture") or {}
        assert fact.get("timestampNs",0)>0,report
        assert fact.get("sensorExposure",{}).get("index")==int(ae),report
        assert re.search(r"fresh dedicated still callback frame="+frame+r" sameSession=true",log),trace
        assert re.search(r"trace="+trace+r" fresh companion width=\d+ height=\d+",log),trace
        tags.update({"verifiedFrame":int(frame),"verifiedExposureNs":int(ns),"verifiedIso":int(iso),"aeIndex":ae,"verifiedSamples":int(samples),
                     "timestampNs":report["nativeCapture"]["timestampNs"]})
    else:
        assert report["choice"]["plan"]!="fresh_camerax_raw",report
        assert report.get("nativeCapture") is None,report
    tags.update({"case":label,"trace":trace,"originalSha256":hashlib.sha256(path.read_bytes()).hexdigest(),
                 "requestedHardwareEv":report["choice"].get("requestedSensorExposure")})
    print("ACTUAL_DNG_METADATA",json.dumps(tags),flush=True)
    (s.out/(label+"-dng-metadata.json")).write_text(json.dumps(tags,indent=2))
    return tags

def run(s):
    assert s.shell("getprop","ro.kernel.qemu").strip()=="1"
    s.shell("pm","grant",PACKAGE,"android.permission.CAMERA")
    s.shell("pm","grant",PACKAGE,"android.permission.POST_NOTIFICATIONS",check=False)
    s.shell("am","start","-W","-n",PACKAGE+"/.MainActivity")
    s.click({"Camera"},120,lower_action=True)
    label="ordinary-control"
    baseline=[evidence(s,s.capture(label,"DNG"),label,False)]
    open_fresh(s)
    camera_ev(s,True,8)
    corrected=[]
    for i in range(2):
        if i:camera_ev(s,False,16)
        label="fresh-"+str(i+1)
        row=s.capture(label,"DNG")
        corrected.append(evidence(s,row,label,True))
    a,b=corrected
    assert a["originalSha256"]!=b["originalSha256"] and a["mosaicSha256"]!=b["mosaicSha256"]
    assert a["verifiedFrame"]<b["verifiedFrame"] and a["timestampNs"]<b["timestampNs"],corrected
    assert a["dateTimeOriginal"]!=b["dateTimeOriginal"],corrected
    assert a["aeIndex"]!=b["aeIndex"] and a["aeIndex"]!="null" and b["aeIndex"]!="null",corrected
    # On this virtual HAL, a real hardware compensation SHOULD change the
    # actual sensor exposure/ISO. Don't infer that from the control index.
    actualVaried=(a["verifiedExposureNs"]!=b["verifiedExposureNs"] or a["verifiedIso"]!=b["verifiedIso"])
    result={"legacy":baseline,"fresh":corrected,"realSensorExposureOrIsoVaried":actualVaried}
    print("ACTUAL_FRESH_CALIBRATION",json.dumps(result),flush=True)
    (s.out/"calibration-summary.json").write_text(json.dumps(result,indent=2))
    s.save_results()

class FreshSmoke(Smoke):
    def poll(self,description,fn,seconds=90):
        if description=="new actual public developed JPEG":
            def checked():
                value=fn()
                if value:return value
                log=(self.out/"live-logcat.txt").read_text(errors="replace")
                fresh=re.findall(r"camera shot=(\d+) trace=([0-9a-f]{16}) request [^\n]* plan=fresh_camerax_raw ",log)
                if fresh:
                    number,trace=fresh[-1]
                    refused=re.search(r"camera shot="+number+r" trace="+trace+r" intake=(RETAIN_JPEG_ONLY|RETAIN_RAW_ONLY|FAILED)",log)
                    if refused:
                        self.screenshot("fresh-terminal-refusal")
                        raise AssertionError("Actual fresh terminal result: "+refused[1])
                return None
            return super().poll(description,checked,seconds)
        return super().poll(description,fn,seconds)

if __name__=="__main__":
    p=argparse.ArgumentParser();p.add_argument("--serial",required=True);p.add_argument("--out",type=Path,required=True);a=p.parse_args()
    s=FreshSmoke(a.serial,a.out)
    try:run(s)
    finally:
        s.save_results()
        try:s.screenshot("fresh-final")
        except Exception:pass
