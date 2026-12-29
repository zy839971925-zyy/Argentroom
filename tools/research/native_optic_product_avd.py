#!/usr/bin/env python3
"""Actual user-facing CameraX → native Camera2 → CameraX on an official AVD.
No fake metadata or injected camera original. A single simulated rear sensor
does not demonstrate real OEM physical-child behavior."""
import argparse, json, re
from pathlib import Path
from camera_avd_smoke import Smoke, PACKAGE

def matching_node(smoke,predicate,click=True):
    root=smoke.nodes()
    parents={child:parent for parent in root.iter() for child in parent}
    for node in root.iter("node"):
        if node.get("package")!=PACKAGE or node.get("enabled")!="true" or not predicate(node):
            continue
        actual=node
        while click and actual.get("clickable")!="true":
            actual=parents.get(actual)
            if actual is None or actual.get("package")!=PACKAGE or actual.get("enabled")!="true":
                break
        if actual is not None and smoke.bounds(actual) and (not click or actual.get("clickable")=="true"):
            return actual
    return None

def click_pred(smoke,desc,pred):
    node=smoke.poll(desc,lambda:matching_node(smoke,pred),90)
    a,b,c,d=smoke.bounds(node)
    smoke.shell("input","tap",str((a+c)//2),str((b+d)//2))
    return node

class NativeSmoke(Smoke):
    """Only a real, visible terminal native failure shortens a failed-case wait."""
    def __init__(self,*args):
        super().__init__(*args)
        self.in_native_capture=False
    def capture_native(self,label,expected):
        self.in_native_capture=True
        try:
            return self.capture(label,expected)
        finally:
            self.in_native_capture=False
    def poll(self,description,fn,seconds=90):
        if self.in_native_capture and description=="new retained camera original":
            def check():
                result=fn()
                if result:
                    return result
                failed=matching_node(self,lambda n:any(t in n.get("text","") for t in (
                    "Cannot connect to this lens","This lens and format cannot",
                    "did not deliver a matching original frame","did not finish this exposure",
                    "original could not be verified or saved","Developing could not start")),False)
                if failed is not None:
                    self.screenshot("native-terminal-failure")
                    raise AssertionError("Actual native capture terminal failure: "+failed.get("text",""))
                return result
            return super().poll(description,check,seconds)
        return super().poll(description,fn,seconds)

def native_entry(s):
    click_pred(s,"physical lens menu",lambda n:n.get("content-desc","").startswith("Camera lenses · "))
    click_pred(s,"native optics menu entry",lambda n:any("Native physical optics" in n.get(k,"") for k in ("text","content-desc")))
    s.poll("native module picker",lambda:s.node({"Choose a physical lens"},clickable=False),90)
    # Exact visible module row from the real Android API, not a guessed OEM ID.
    click_pred(s,"public rear module",lambda n:bool(re.match(r"^(?:\d+ mm equivalent · .+|Camera \S+)",n.get("text",""))))
    s.poll("native real preview ready",lambda:s.node({"Take Photo"}),100)

def run(s):
    assert s.shell("getprop","ro.kernel.qemu").strip()=="1"
    s.shell("pm","grant",PACKAGE,"android.permission.CAMERA")
    s.shell("pm","grant",PACKAGE,"android.permission.POST_NOTIFICATIONS",check=False)
    s.shell("am","start","-W","-n",PACKAGE+"/.MainActivity")
    s.click({"Camera"},120,lower_action=True)
    first=s.capture("regular-before-native","DNG")
    repeat=s.capture("regular-repeat-before-native","DNG")
    assert first["verifiedBoundOriginal"]!=repeat["verifiedBoundOriginal"],"ordinary repeat reused an older negative"
    native_entry(s)
    raw=s.capture_native("actual-native-raw","DNG")
    report=raw["captureReport"]
    assert report["choice"]["plan"]=="native_optic_raw" and report["choice"]["strictRaw"] is True, report
    assert re.fullmatch(r"[0-9a-f]{16}",report["choice"]["trace"]),report
    fact=report["nativeCapture"]
    assert fact["raw"] and fact["maximum"] is False and fact["timestampNs"]>0, fact
    assert len(raw["originals"])==1,raw
    s.click({"JPEG"},60)
    jpeg=s.capture_native("actual-native-jpeg","JPEG")
    assert jpeg["captureReport"]["choice"]["plan"]=="native_jpeg",jpeg
    jf=jpeg["captureReport"]["nativeJpegCapture"]
    assert jf["frame"]>=0 and jf["encoded"]==jpeg["originals"][0]["dimensions"] and jf["cameraId"]==fact["cameraId"],jf
    assert len(jpeg["originals"])==1,jpeg
    # Real route and file identity when returning from the native camera's editor.
    s.click({"Latest shot"},45)
    s.poll("native original entered normal shared editor",lambda:s.node({"Export"}),120)
    expected=jpeg["verifiedBoundOriginal"]
    def editor_ready():
        nodes=[n for n in s.nodes().iter("node") if n.get("package")==PACKAGE]
        return any(expected in n.get("text","") for n in nodes) and any("Fit-to-window preview" in n.get("text","") for n in nodes)
    s.poll("native source exact editor identity and preview",editor_ready,180)
    s.screenshot("native-exact-original-editor")
    s.click({"Back to camera"},45)
    s.poll("same native lens restored after editor",lambda:matching_node(s,lambda n:any(t in n.get("text","") for t in ("Physical preview confirmed","Public camera ID confirmed")),False),90)
    s.poll("same native ready",lambda:s.node({"Take Photo"}),90)
    s.screenshot("native-restored-jpeg")
    # Interrupt a newly selected RAW connection and restore ordinary camera,
    # no native auto-shot, no overlapping active app CameraDevice.
    raw_btn=s.poll("RAW button",lambda:s.node({"RAW"}),30)
    back=s.poll("return regular",lambda:s.node({"Return to regular camera"}),30)
    x1,y1,x2,y2=s.bounds(raw_btn);a,b,c,d=s.bounds(back)
    before=s.originals().copy();prints=s.prints().copy()
    s.shell("sh","-c",f"input tap {(x1+x2)//2} {(y1+y2)//2}; input tap {(a+c)//2} {(b+d)//2}")
    s.poll("regular preview after native cancellation",lambda:s.node({"Take Photo"}),100)
    assert s.originals()==before and s.prints()==prints,"lens or format selection automatically shot"
    final=s.capture("regular-after-native",None)
    report=final["captureReport"]
    assert report["choice"]["plan"]!="native_optic_raw",report
    assert report["choice"]["requestedRaw"] is True,report
    first_return=report["input"]
    if first_return=="JPEG":
        # This genuine HAL/CameraX dual-stream failure must be clearly visible.
        # Reconnect only; the next intentional photographer's shutter is a
        # separate action. Do not call the original JPEG a RAW or discard it.
        assert report["fallback"]=="RAW_PAIR_UNAVAILABLE",report
        s.screenshot("regular-return-real-jpeg-fallback")
        before=s.originals().copy();prints=s.prints().copy()
        s.click({"Reopen the same lens"},60)
        s.poll("ordinary same lens reopened without exposure",lambda:s.node({"Take Photo"}),100)
        assert s.originals()==before and s.prints()==prints,"reconnect triggered an exposure"
        final=s.capture("regular-after-explicit-reconnect","DNG")
        report=final["captureReport"]
    assert report["input"]=="DNG" and report["fallback"]=="NONE" and report["precision"]["route"]=="LIBRAW_NATIVE",report
    repeated_final=s.capture("regular-repeat-after-native","DNG")
    assert final["verifiedBoundOriginal"]!=repeated_final["verifiedBoundOriginal"]
    # Verify real per-format CameraX callbacks for these four distinct
    # photographer exposures via exact anonymous trace + intake shot token.
    log=s.out.joinpath("live-logcat.txt").read_text(errors="replace")
    for case in (first,repeat,final,repeated_final):
        trace=case["captureReport"]["choice"]["trace"]
        request=re.search(r"camera shot=(\d+) trace="+trace+r" request ",log)
        assert request,"missing actual ordinary request trace "+trace
        number=request[1]
        assert re.search(r"camera shot="+number+r" saved jpeg .*dualRaw=true",log),"missing JPEG callback "+trace
        assert re.search(r"camera shot="+number+r" trace="+trace+r" savedDngBytes=[1-9][0-9]*",log),"missing actual RAW callback "+trace
    camera=s.shell("dumpsys","media.camera")
    s.out.joinpath("camera-service-after.txt").write_text(camera)
    s.results.append({"case":"ownership-return","ordinaryBefore":first["verifiedBoundOriginal"],
        "nativeRaw":raw["verifiedBoundOriginal"],"nativeJpeg":jpeg["verifiedBoundOriginal"],
        "ordinaryRepeatedBefore":repeat["verifiedBoundOriginal"],"ordinaryRepeatedAfter":repeated_final["verifiedBoundOriginal"],
        "ordinaryAfter":final["verifiedBoundOriginal"],"firstOrdinaryReturnInput":first_return,
        "automaticExposure":False})
    s.save_results()
    print("ACTUAL_NATIVE_PRODUCT_AVD",json.dumps(s.results[-1]),flush=True)

if __name__=="__main__":
    p=argparse.ArgumentParser();p.add_argument("--serial",required=True);p.add_argument("--out",type=Path,required=True);a=p.parse_args()
    s=NativeSmoke(a.serial,a.out)
    try: run(s)
    finally:
        s.save_results()
        try: s.screenshot("native-final")
        except Exception: pass
