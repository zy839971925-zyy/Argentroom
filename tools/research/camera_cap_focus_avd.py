#!/usr/bin/env python3
"""Actual single-sensor API35 camera: print ceiling is not a RAW rebind.
Uses real CameraX shutter, output dialog, zoom, and focus gesture on a
software-generated scene. The AVD has <12 MP: cap is proven through its
immutable recipe/print receipt; high resolution resizing is tested on host.
No OEM AF speed or physical multi-lens coverage is claimed. GPL-3.0-or-later.
"""
import argparse,re
from pathlib import Path
from camera_avd_smoke import Smoke,PACKAGE
from camera_combined_optic_avd import matching_node

class Proof(Smoke):
    def logs(self):return self.shell("logcat","-d","-v","brief")
    def bind(self):
        rows=re.findall(r"camera bound generation=(\d+)[^\n]*format=(RAW_JPEG|JPEG)",self.logs())
        assert rows,"missing actual camera binding diagnostic"
        return rows[-1]

    def unchanged(self,before,stage):
        assert (self.originals(),self.prints())==before,stage+" initiated an extra exposure"

    def cap(self,label,oldcap,newcap,actual,rebind):
        self.click({"Capture output"},60)
        self.click({"Sections"},60)
        self.click({"Developed image size"},60)
        # Compose exposes a partially clipped FilterChip as a semantics
        # node even when only its rounded top sliver is visible. Confirm
        # real centered, visible click bounds, AND the selected state before
        # Apply. The prior run's screenshot and absent output-cap log
        # demonstrated precisely this fixture error, not a shutter result.
        def locate():
            root=self.nodes()
            parents={child:parent for parent in root.iter() for child in parent}
            scroll=[self.bounds(n) for n in root.iter("node") if n.get("package")==PACKAGE and n.get("scrollable")=="true"]
            scroll=[m for m in scroll if m]
            if not scroll:return None
            area=max(scroll,key=lambda b:(b[2]-b[0])*(b[3]-b[1]))
            for n in root.iter("node"):
                if n.get("package")!=PACKAGE or n.get("enabled")!="true" or label not in (n.get("text",""),n.get("content-desc","")):continue
                chip=n
                while chip is not None and chip.get("package")==PACKAGE and chip.get("clickable")!="true":
                    chip=parents.get(chip)
                if chip is None or chip.get("package")!=PACKAGE or chip.get("clickable")!="true":continue
                bounds=self.bounds(chip)
                if bounds and bounds[3]-bounds[1]>=40 and bounds[1]>=area[1]+8 and bounds[3]<=area[3]-8:
                    # Android exposes Compose selectable checkbox-role
                    # controls through checked semantics on some API levels.
                    def selected_state(node):
                        return node.get("selected")=="true" or (node.get("checkable")=="true" and node.get("checked")=="true")
                    return ("chip",bounds,selected_state(chip) or selected_state(n))
            return ("scroll",area,False)
        for attempt in range(8):
            kind,bounds,selected=self.poll("fully visible real cap chip or dialog scroll area",locate,45)
            a,b,c,d=bounds
            if kind=="chip":
                self.screenshot("cap-before-"+actual+"-"+label.replace(" ","-"))
                if not selected:self.shell("input","tap",str((a+c)//2),str((b+d)//2))
                def chosen():
                    result=locate()
                    return result if result is not None and result[0]=="chip" and result[2] else None
                self.poll("real UI selected "+label,chosen,30)
                self.screenshot("cap-selected-"+actual+"-"+label.replace(" ","-"))
                (self.out/("cap-selected-"+actual+"-"+label.replace(" ","-")+".xml")).write_bytes((self.out/"latest-window.xml").read_bytes())
                break
            self.shell("input","swipe",str((a+c)//2),str(b+(d-b)*3//4),str((a+c)//2),str(b+(d-b)//3),"400")
        else:raise AssertionError("fully visible output cap not reachable: "+label)
        expected=f"camera output cap {oldcap}->{newcap} actual={actual} rebind={str(rebind).lower()}"
        previous=self.logs().count(expected)
        self.click({"Apply to following shots"},60)
        self.poll("actual applied cap policy "+expected,lambda:self.logs().count(expected)>previous,45)
        self.poll("camera shutter after applying print limit",lambda:self.node({"Take Photo"}),120)

    def run(self):
        assert self.shell("getprop","ro.kernel.qemu").strip()=="1"
        self.shell("pm","grant",PACKAGE,"android.permission.CAMERA")
        self.shell("pm","grant",PACKAGE,"android.permission.POST_NOTIFICATIONS",check=False)
        self.shell("am","start","-W","-n",PACKAGE+"/.MainActivity")
        self.click({"Camera"},120,lower_action=True)
        self.poll("ordinary real rear finder",lambda:self.node({"Take Photo"}),120)
        generation=self.bind();assert generation[1]=="RAW_JPEG",generation
        zoom=self.poll("actual accessible zoom wheel",lambda:matching_node(self,
            lambda n:"Zoom · tap a mark or slide to adjust" in n.get("content-desc",""),False),60)
        a,b,c,d=self.bounds(zoom);w=c-a;y=(b+d)//2;assert w>35
        self.shell("input","swipe",str(a+w//8),str(y),str(c-w//8),str(y),"550")
        self.poll("real zoom and shutter",lambda:self.node({"Take Photo"}),100)
        first=self.capture("raw-original-cap","DNG")
        q=first["captureReport"];oldcap=q["cap"];assert oldcap in ("MP12","MAX"),oldcap
        newcap="MAX" if oldcap=="MP12" else "MP12"
        labels={"MAX":"Highest available","MP12":"12 MP"}
        zoom_value=q["choice"]["confirmedZoom"];assert zoom_value>1.01
        assert self.bind()==generation,"ordinary zoom caused a rebind"
        # Request a real focus/meter point via the actual finder.  A software
        # emulator may have no manual AF, or return an unsuccessful focus;
        # neither outcome should disable the normal shutter. Do not infer AF
        # speed or success on physical phones from this operation.
        finder=self.poll("actual camera finder",lambda:matching_node(self,
            lambda n:"Raw viewfinder · film look appears when developed" in n.get("content-desc",""),False),60)
        a,b,c,d=self.bounds(finder);x=(a+c)//2;y=(b+d)//2
        before_meter=len(re.findall(r"camera meter request=",self.logs()))
        self.shell("input","swipe",str(x),str(y),str(x),str(y),"750")
        def meter_event():
            all=re.findall(r"camera meter request=(\d+) asksAf=(true|false) hold=(true|false) outcome=(\w+) elapsedMs=(\d+)",self.logs())
            return all[-1] if len(all)>before_meter else None
        focus=self.poll("actual metering callback",meter_event,35)
        assert focus[2]=="true",focus
        if focus[1]=="false":assert focus[3] in ("METER_ONLY_HELD","REJECTED"),focus
        self.poll("metering never gates ordinary shutter",lambda:self.node({"Take Photo"}),60)
        held=self.poll("actual held marker or finished meter",lambda:True if focus[3] not in ("HELD","METER_ONLY_HELD") else
            self.node({"Point held","Metering point held · no AF trigger"},clickable=False),25)
        before=(self.originals(),self.prints());self.cap(labels[newcap],oldcap,newcap,"RAW_JPEG",False);self.unchanged(before,"RAW cap change")
        assert self.bind()==generation,"a print-only RAW cap re-bound CameraX"
        if focus[3] in ("HELD","METER_ONLY_HELD"):
            self.poll("same held point after print-only RAW cap",lambda:self.node({"Point held","Metering point held · no AF trigger"},clickable=False),25)
        second=self.capture("raw-new-cap","DNG");qq=second["captureReport"]
        assert qq["cap"]==newcap and qq["input"]=="DNG" and qq["fallback"]=="NONE",qq
        assert abs(qq["choice"]["confirmedZoom"]-zoom_value)<.0001
        assert qq["decoded"]==q["decoded"] and qq["linearCrop"]==q["linearCrop"] and qq["encoded"]==q["encoded"],(q,qq)
        assert self.bind()==generation
        # A real JPEG target (unlike a RAW print ceiling) must actually
        # execute the negotiated capture configuration and preserve the new
        # user cap on that next photo. No hidden automatic exposure.
        before=(self.originals(),self.prints());self.click({"Original & composition"},60);self.click({"Camera JPEG"},60)
        jpeg_gen=self.poll("actual explicit JPEG session",lambda:(b if (b:=self.bind())[1]=="JPEG" and b[0]!=generation[0] else None),120)
        self.poll("JPEG finder ready",lambda:self.node({"Take Photo"}),120);self.unchanged(before,"explicit format change")
        before=(self.originals(),self.prints());self.cap(labels[oldcap],newcap,oldcap,"JPEG",True);self.unchanged(before,"normal JPEG target change")
        jpeg_new=self.poll("new actual normal JPEG capture target",lambda:(b if (b:=self.bind())[1]=="JPEG" and b[0]!=jpeg_gen[0] else None),120)
        jpeg=self.capture("jpeg-new-target","JPEG");assert jpeg["captureReport"]["cap"]==oldcap
        before=(self.originals(),self.prints());self.click({"Original & composition"},60);self.click({"Prefer RAW capture"},60)
        restored=self.poll("actual restored RAW session",lambda:(b if (b:=self.bind())[1]=="RAW_JPEG" and b[0]!=jpeg_new[0] else None),120)
        self.poll("restored ordinary RAW ready",lambda:self.node({"Take Photo"}),120);self.unchanged(before,"return to RAW")
        last=self.capture("raw-restored-current-cap","DNG");assert last["captureReport"]["cap"]==oldcap
        self.results.append({"case":"real-output-cap-and-meter","rawGeneration":generation[0],"rawCapChangedWithoutRebind":True,
            "actualZoom":zoom_value,"oldCap":oldcap,"newCap":newcap,"jpegGeneration":jpeg_gen[0],"jpegChangedGeneration":jpeg_new[0],
            "restoredRawGeneration":restored[0],"actualMeter":{"asksAf":focus[1],"hold":focus[2],"outcome":focus[3],"elapsedMs":int(focus[4])},
            "actualPhysicalOemAfVerified":False,"nativePixelsBelow12Mp":True,"noAutomaticExposure":True})
        self.save_results()

if __name__=="__main__":
    p=argparse.ArgumentParser();p.add_argument("--serial",required=True);p.add_argument("--out",required=True,type=Path)
    a=p.parse_args();s=Proof(a.serial,a.out)
    try:s.run()
    finally:
        s.save_results()
        try:s.screenshot("final")
        except Exception:pass
