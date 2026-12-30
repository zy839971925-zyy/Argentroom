#!/usr/bin/env python3
"""One disposable actual API35 CameraX1.7 + native Camera2 integration.
Uses real UI, original/print receipts and actual SurfaceTexture metadata;
does not claim OEM optical zoom or physical phone results. GPL-3.0-or-later.
"""
import argparse,json,re,time
from pathlib import Path
from camera_avd_smoke import Smoke,PACKAGE

OFF="Raw viewfinder · film look appears when developed"
OPTION="Live film look (approximate)"
ASSUME="Assume sRGB for unknown SDR (experiment)"
OFF_CHIP="Original · look off"
UNAVAILABLE="Original finder · look unavailable"
ASSUMED="Approx. film look · assumed sRGB"
ACTIVE_DESC="SDR viewfinder · approximate film look, sRGB assumed"
NATIVE_ORIGINAL="Original finder · live film look only in regular camera"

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
        # Independent native shutter proof doesn't perform this image comparison.
        from PIL import Image, ImageStat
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


class CombinedProof(LiveProof,NativeSmoke):
    def observed(self,want=None):
        logs=self.shell("logcat","-d","-v","brief")
        rows=re.findall(r"camera live look source surface=(\d+) dataspace=(\d+) admission=(\w+)",logs)
        return rows[-1] if rows and (want is None or rows[-1][2]==want) else None

    def grant(self):
        actual=self.poll("actual UNKNOWN source denied by default",lambda:self.observed("DENIED"),65)
        assert int(actual[1])==0, f"this actual camera source is not UNKNOWN: {actual}"
        self.poll("unknown source keeps ordinary original view",lambda:self.find(UNAVAILABLE),40)
        assert not self.find(ASSUMED)
        self.click({"Original & composition"},45)
        self.poll("separate explicit assumption action",lambda:self.node({ASSUME}),35)
        self.click({ASSUME},35)
        self.poll("actual assumed effect label",lambda:self.find(ASSUMED),120)
        real=self.poll("same actual unknown admitted only after consent",lambda:self.observed("ASSUMED"),35)
        assert real[:2]==actual[:2]
        logs=self.shell("logcat","-d","-v","brief")
        assert re.search(r"camera live look render-node active=true surface="+real[0]+r" range=SDR admission=ASSUMED",logs)
        return real

    def run(self):
        assert self.shell("getprop","ro.kernel.qemu").strip()=="1"
        self.shell("pm","grant",PACKAGE,"android.permission.CAMERA")
        self.shell("pm","grant",PACKAGE,"android.permission.POST_NOTIFICATIONS",check=False)
        self.shell("am","start","-W","-n",PACKAGE+"/.MainActivity")
        self.click({"Camera"},120,lower_action=True)
        self.poll("ordinary default shutter",lambda:self.node({"Take Photo"}),100)
        self.poll("default off",lambda:self.find(OFF_CHIP),40)
        ordinary=self.capture("ordinary-look-off","DNG")
        generation=self.generation()
        before_box,before=self.frame_sequence("ordinary-original",OFF)
        self.click({OPTION},45)
        real=self.grant()
        active_box,active=self.frame_sequence("ordinary-assumed",ACTIVE_DESC)
        assert self.generation()==generation,"look request rebound ordinary camera"
        with_look=self.capture("ordinary-look-assumed","DNG")
        assert with_look["verifiedBoundOriginal"]!=ordinary["verifiedBoundOriginal"]
        self.poll("real look after deliberate shutter",lambda:self.find(ASSUMED),100)
        self.click({OPTION},45)
        self.poll("turn off",lambda:self.find(OFF_CHIP),40)
        after_box,after=self.frame_sequence("ordinary-revoked",OFF)
        assert before_box==active_box==after_box
        assert generation==self.generation(),"look toggle/consent changed CameraX generation"
        baseline=self.hist_distance(before,after)
        delta1=self.hist_distance(before,active);delta2=self.hist_distance(active,after)
        assert min(delta1,delta2)>max(.015,baseline*1.25),"no real effect above emulated scene motion"
        self.click({OPTION},45)
        self.poll("same surface requires new consent",lambda:self.find(UNAVAILABLE),40)
        assert self.poll("same UNKNOWN again denied",lambda:self.observed("DENIED"),35)[0]==real[0]
        # Re-consent deliberately, leave the actual effect active, and THEN
        # enter Camera2. Native cannot inherit even this actual live grant.
        real2=self.grant();assert real2[0]==real[0] and generation==self.generation()
        self.results.append({"case":"ordinary-look-consent-cross","realDataSpace":int(real[1]),
            "originalRaw":ordinary["verifiedBoundOriginal"],"assumedRaw":with_look["verifiedBoundOriginal"],
            "sameGeneration":True,"baseline":baseline,"offToOn":delta1,"onToOff":delta2,
            "sameSurfaceRevocation":True})
        self.save_results()
        before_native=self.originals().copy();prints_native=self.prints().copy()
        native_entry(self)
        self.poll("native explicitly original and unavailable look",lambda:self.node({NATIVE_ORIGINAL},clickable=False),45)
        assert not self.find(ASSUMED) and not self.find(OPTION)
        assert self.originals()==before_native and self.prints()==prints_native,"native routing fired an exposure"
        self.screenshot("native-original-no-look-grant")
        raw=self.capture_native("native-raw-after-actual-look","DNG")
        report=raw["captureReport"]
        assert report["choice"]["plan"]=="native_optic_raw" and report["choice"]["strictRaw"] is True, report
        assert re.fullmatch(r"[0-9a-f]{16}",report["choice"]["trace"]),report
        fact=report["nativeCapture"]
        assert fact["raw"] and fact["maximum"] is False and fact["timestampNs"]>0 and len(raw["originals"])==1,fact
        self.click({"JPEG"},60)
        self.poll("native format change retains original-only label",lambda:self.node({NATIVE_ORIGINAL},clickable=False),40)
        jpeg=self.capture_native("native-jpeg-after-actual-look","JPEG")
        assert jpeg["captureReport"]["choice"]["plan"]=="native_jpeg"
        jf=jpeg["captureReport"]["nativeJpegCapture"]
        assert jf["frame"]>=0 and jf["encoded"]==jpeg["originals"][0]["dimensions"] and jf["cameraId"]==fact["cameraId"],jf
        assert len(jpeg["originals"])==1
        # Same bound original enters common editor, then returns to native
        # mode without transferring permission or applying another LUT.
        self.click({"Latest shot"},45)
        self.poll("native original entered shared editor",lambda:self.node({"Export"}),120)
        expected=jpeg["verifiedBoundOriginal"]
        def exact_editor():
            nodes=[n for n in self.nodes().iter("node") if n.get("package")==PACKAGE]
            return any(expected in n.get("text","") for n in nodes) and any("Fit-to-window preview" in n.get("text","") for n in nodes)
        self.poll("native exact bound original and actual preview",exact_editor,180)
        self.screenshot("native-original-edit-no-look")
        self.click({"Back to camera"},45)
        self.poll("restored native original-only",lambda:self.node({NATIVE_ORIGINAL},clickable=False),90)
        self.poll("restored native shutter",lambda:self.node({"Take Photo"}),100)
        assert not self.find(ASSUMED)
        before=self.originals().copy();prints=self.prints().copy()
        self.click({"Return to regular camera"},45)
        self.poll("ordinary preview after native handoff",lambda:self.node({"Take Photo"}),120)
        self.poll("return ordinary defaults look off",lambda:self.find(OFF_CHIP),45)
        assert self.originals()==before and self.prints()==prints,"return triggered an exposure"
        self.screenshot("ordinary-after-native-look-off")
        self.click({OPTION},45)
        self.poll("return request requires fresh unknown consent",lambda:self.find(UNAVAILABLE),60)
        assert self.poll("actual new session denied",lambda:self.observed("DENIED"),35)[1]=="0"
        assert not self.find(ASSUMED)
        returning=self.capture("ordinary-after-native-no-reused-grant",None)
        result=returning["captureReport"]
        assert result["choice"]["plan"]!="native_optic_raw" and result["choice"]["requestedRaw"] is True,result
        if result["input"]=="JPEG":
            # A real CameraX dual-stream companion failure remains truthful;
            # explicit reconnect is not a hidden replacement exposure.
            assert result["fallback"]=="RAW_PAIR_UNAVAILABLE",result
            before=self.originals().copy();prints=self.prints().copy()
            self.click({"Reopen the same lens"},60)
            self.poll("same ordinary lens reopened",lambda:self.node({"Take Photo"}),100)
            assert self.originals()==before and self.prints()==prints
            returning=self.capture("ordinary-after-explicit-reconnect","DNG")
            result=returning["captureReport"]
        assert result["input"]=="DNG" and result["fallback"]=="NONE" and result["precision"]["route"]=="LIBRAW_NATIVE",result
        assert len({ordinary["verifiedBoundOriginal"],with_look["verifiedBoundOriginal"],
            raw["verifiedBoundOriginal"],jpeg["verifiedBoundOriginal"],returning["verifiedBoundOriginal"]})==5
        self.click({OPTION},45)
        self.poll("return final look off",lambda:self.find(OFF_CHIP),60)
        log=self.out.joinpath("live-logcat.txt").read_text(errors="replace")
        for case in (ordinary,with_look,returning):
            trace=case["captureReport"]["choice"]["trace"]
            request=re.search(r"camera shot=(\d+) trace="+trace+r" request ",log)
            assert request,"missing ordinary distinct capture trace "+trace
            number=request[1]
            assert re.search(r"camera shot="+number+r" saved jpeg .*dualRaw=true",log),"missing genuine dual JPEG callback "+trace
            assert re.search(r"camera shot="+number+r" trace="+trace+r" savedDngBytes=[1-9][0-9]*",log),"missing genuine DNG callback "+trace
        self.out.joinpath("camera-service-after.txt").write_text(self.shell("dumpsys","media.camera"))
        self.results.append({"case":"native-ownership-look-revocation-return",
            "nativeRaw":raw["verifiedBoundOriginal"],"nativeJpeg":jpeg["verifiedBoundOriginal"],
            "nativeOriginalOnly":True,"ordinaryReturnedRaw":returning["verifiedBoundOriginal"],
            "returnDefaultOff":True,"returnRequiresNewConsent":True,"noAutomaticExposure":True})
        self.save_results()
        print("ACTUAL_COMBINED_CAMERA_AVD",json.dumps(self.results[-1]),flush=True)

if __name__=="__main__":
    p=argparse.ArgumentParser();p.add_argument("--serial",required=True);p.add_argument("--out",required=True,type=Path)
    a=p.parse_args();proof=CombinedProof(a.serial,a.out)
    try:proof.run()
    finally:
        proof.save_results()
        try:proof.screenshot("combined-final")
        except Exception:pass
