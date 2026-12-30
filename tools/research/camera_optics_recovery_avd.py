#!/usr/bin/env python3
"""A real, disposable API35 AVD test of the ordinary/native capture fence.
No physical OEM device or multi-sensor HAL is simulated or claimed. The
external optical-choice and full active-area compatibility cases have
independent topology/TIFF unit fixtures. GPL-3.0-or-later.
"""
import argparse, re, struct
from pathlib import Path
from camera_avd_smoke import PACKAGE
from camera_combined_optic_avd import NativeSmoke, matching_node, native_entry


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

class Proof(NativeSmoke):
    def generation(self):
        logs=self.shell("logcat","-d","-v","brief")
        rows=re.findall(r"camera bound generation=(\d+)[^\n]*",logs)
        assert rows,"no actual CameraX binding"
        return rows[-1]

    def unchanged(self, before, stage):
        assert (self.originals(),self.prints())==before, stage+" initiated an unrequested exposure"

    def run(self):
        assert self.shell("getprop","ro.kernel.qemu").strip()=="1"
        self.shell("pm","grant",PACKAGE,"android.permission.CAMERA")
        self.shell("pm","grant",PACKAGE,"android.permission.POST_NOTIFICATIONS",check=False)
        self.shell("am","start","-W","-n",PACKAGE+"/.MainActivity")
        self.click({"Camera"},120,lower_action=True)
        self.poll("ordinary real rear finder",lambda:self.node({"Take Photo"}),120)
        first=self.capture("ordinary-auto-before","DNG")
        old=self.generation()
        # Exercise the actual production zoom wheel, not a fake state
        # injection. A single simulated camera cannot prove OEM hand-off.
        zoom=self.poll("actual accessible zoom wheel",lambda:matching_node(self,
            lambda n:"Zoom · tap a mark or slide to adjust" in n.get("content-desc",""),False),60)
        x1,y1,x2,y2=self.bounds(zoom);w=x2-x1;y=(y1+y2)//2
        assert w>35
        before=(self.originals(),self.prints())
        self.shell("input","swipe",str(x1+w//8),str(y),str(x2-w//8),str(y),"550")
        self.poll("actual zoom drag settles with shutter available",lambda:self.node({"Take Photo"}),100)
        self.unchanged(before,"zoom drag")
        zoomed=self.capture("ordinary-auto-zoomed","DNG")
        report=zoomed["captureReport"]
        confirmed=report["choice"]["confirmedZoom"]
        assert confirmed>1.01 and report["rawCropRatio"]>1.01,report
        assert self.generation()==old,"single-sensor zoom reopened CameraX"
        before=(self.originals(),self.prints())
        native_entry(self)
        self.unchanged(before,"native owner transition")
        raw=self.capture_native("native-same-sensor-raw","DNG")
        report=raw["captureReport"]
        assert report["choice"]["plan"]=="native_optic_raw" and report["choice"]["strictRaw"] is True,report
        fact=report["nativeCapture"]
        assert fact["maximum"] is False and fact["timestampNs"]>0 and len(raw["originals"])==1,fact
        dng=dng_facts(self.out/("native-same-sensor-raw-"+raw["verifiedBoundOriginal"]))
        assert dng["raw"]==fact["raw"],(dng,fact)
        raw["independentDng"]=dng
        before=(self.originals(),self.prints())
        self.click({"JPEG"},60)
        self.poll("explicit same-sensor JPEG ready",lambda:self.node({"Take Photo"}),120)
        self.unchanged(before,"explicit native format switch")
        jpeg=self.capture_native("native-same-sensor-jpeg","JPEG")
        jf=jpeg["captureReport"]["nativeJpegCapture"]
        assert jpeg["captureReport"]["choice"]["plan"]=="native_jpeg" and jf["cameraId"]==fact["cameraId"],jf
        assert jf["encoded"]==jpeg["originals"][0]["dimensions"] and len(jpeg["originals"])==1,jf
        before=(self.originals(),self.prints())
        self.click({"Return to regular camera"},45)
        self.poll("ordinary finder restored after actual native close",lambda:self.node({"Take Photo"}),120)
        self.unchanged(before,"return to ordinary camera")
        returning=self.capture("ordinary-auto-return",None)
        result=returning["captureReport"]
        if result["input"]=="JPEG":
            # A genuine dual-output failure must be explicitly recorded,
            # never disguised as RAW or followed by an automatic new shot.
            assert result["fallback"]=="RAW_PAIR_UNAVAILABLE",result
            before=(self.originals(),self.prints())
            self.click({"Reopen the same lens"},60)
            self.poll("same ordinary camera reconnect",lambda:self.node({"Take Photo"}),100)
            self.unchanged(before,"explicit reconnect")
            returning=self.capture("ordinary-auto-explicit-reconnect","DNG")
            result=returning["captureReport"]
        assert result["input"]=="DNG" and result["fallback"]=="NONE",result
        assert len({first["verifiedBoundOriginal"],zoomed["verifiedBoundOriginal"],raw["verifiedBoundOriginal"],jpeg["verifiedBoundOriginal"],returning["verifiedBoundOriginal"]})==5
        logs=self.out.joinpath("live-logcat.txt").read_text(errors="replace")
        logs+=self.shell("logcat","-d","-v","threadtime")
        self.out.joinpath("camera-logcat-at-pass.txt").write_text(logs)
        trace=report["choice"]["trace"]
        assert re.search(r"trace="+trace+r" geometry=ok",logs),"missing actual ordinary native geometry gate"
        assert re.search(r"trace="+trace+r" raw-samples-matched=[1-9][0-9]*",logs),"missing actual plane witness"
        assert re.search(r"trace="+trace+r" same-frame=true",logs),"missing actual native same-frame result"
        self.results.append({"case":"owner-and-format-integrity","sameCameraXGenerationDuringZoom":True,
            "actualZoom":confirmed,"ordinaryRestored":True,"physicalOemVerified":False,
            "noAutomaticExposureOnTransitions":True})
        self.save_results()

if __name__=="__main__":
    p=argparse.ArgumentParser();p.add_argument("--serial",required=True);p.add_argument("--out",required=True,type=Path)
    a=p.parse_args();proof=Proof(a.serial,a.out)
    try:proof.run()
    finally:
        proof.save_results()
        try:proof.screenshot("final")
        except Exception:pass
