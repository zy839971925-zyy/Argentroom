#!/usr/bin/env python3
"""Actual final camera cap, focus, Auto unity, native RAW/JPEG and ownership chain.
Public emulator, no OEM 0.6/50MP claims. GPL-3.0-or-later."""
import argparse,json,re,struct
from pathlib import Path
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

class FinalProof(NativeSmoke):
    def logs(self):return self.shell("logcat","-d","-v","brief")
    def bind(self):
        rows=re.findall(r"camera bound generation=(\d+)[^\n]*format=(RAW_JPEG|JPEG)",self.logs())
        assert rows,"missing actual camera binding diagnostic"
        return rows[-1]
    def snapshot(self):return self.originals(),self.prints()
    def unchanged(self,before,stage):assert self.snapshot()==before,stage+" initiated an extra exposure"

    def ordinary(self,unity=False):
        # One real hierarchy, no Element truthiness mistake and no fixed wait.
        root=self.nodes()
        parents={child:parent for parent in root.iter() for child in parent}
        def nodes(label):return [n for n in root.iter('node') if n.get('package')==PACKAGE and n.get('enabled')=='true' and self.bounds(n) and label in (n.get('text',''),n.get('content-desc',''))]
        def clickable(n):
            while n is not None and n.get('package')==PACKAGE and n.get('enabled')=='true':
                if n.get('clickable')=='true':return True
                n=parents.get(n)
            return False
        def checked(n):
            while n is not None and n.get('package')==PACKAGE and n.get('enabled')=='true':
                if n.get('selected')=='true' or (n.get('checkable')=='true' and n.get('checked')=='true'):return True
                n=parents.get(n)
            return False
        return (bool(nodes('Raw viewfinder · film look appears when developed')) and
            bool(nodes('Original · look off')) and any(clickable(n) for n in nodes('Take Photo')) and
            (not unity or any(checked(n) for n in nodes('1×'))))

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
        s=self
        assert s.shell("getprop","ro.kernel.qemu").strip()=="1"
        s.shell("pm","grant",PACKAGE,"android.permission.CAMERA")
        s.shell("pm","grant",PACKAGE,"android.permission.POST_NOTIFICATIONS",check=False)
        s.shell("am","start","-W","-n",PACKAGE+"/.MainActivity")
        s.click({"Camera"},120,lower_action=True)
        s.poll("ordinary real rear finder with usable shutter",lambda:s.ordinary(True),120)
        generation=s.bind();assert generation[1]=="RAW_JPEG",generation
        before=s.snapshot()
        zoom=s.poll("actual accessible zoom wheel",lambda:matching_node(s,
            lambda n:"Zoom · tap a mark or slide to adjust" in n.get("content-desc",""),False),60)
        a,b,c,d=s.bounds(zoom);w=c-a;y=(b+d)//2;assert w>35
        s.shell("input","swipe",str(a+w//8),str(y),str(c-w//8),str(y),"550")
        s.poll("ordinary zoom settles with shutter",lambda:s.ordinary(),100)
        s.unchanged(before,"ordinary zoom");assert s.bind()==generation
        # Know the default in this clean disposable app from its actual
        # persisted first receipt, not a guessed setting.
        base=s.capture("joint-raw-original-cap","DNG")
        q=base["captureReport"];oldcap=q["cap"]; assert oldcap in ("MP12","MAX"),oldcap
        newcap="MAX" if oldcap=="MP12" else "MP12"
        labels={"MAX":"Highest available","MP12":"12 MP"}
        zoom_value=q["choice"]["confirmedZoom"]
        assert zoom_value>1.01 and q["rawCropRatio"]>1.01 and s.bind()==generation,q
        s.poll("actual finder recovered after base shutter",lambda:s.ordinary(),100)
        # Genuine AF/AE gesture; success is not fabricated on this virtual
        # camera, and a rejected lock must not close the ordinary shutter.
        finder=s.poll("actual camera finder",lambda:matching_node(s,
            lambda n:"Raw viewfinder · film look appears when developed" in n.get("content-desc",""),False),60)
        a,b,c,d=s.bounds(finder);x=(a+c)//2;y=(b+d)//2
        previous=len(re.findall(r"camera meter request=",s.logs()))
        before=s.snapshot();s.shell("input","swipe",str(x),str(y),str(x),str(y),"750")
        def meter_event():
            all=re.findall(r"camera meter request=(\d+) asksAf=(true|false) hold=(true|false) outcome=(\w+) elapsedMs=(\d+)",s.logs())
            return all[-1] if len(all)>previous else None
        focus=s.poll("actual metering callback",meter_event,35)
        assert focus[2]=="true",focus
        if focus[1]=="false":assert focus[3] in ("METER_ONLY_HELD","REJECTED"),focus
        s.poll("metering never gates ordinary shutter",lambda:s.ordinary(),60)
        s.unchanged(before,"held meter gesture")
        held=focus[3] in ("HELD","METER_ONLY_HELD")
        if held:s.poll("actual held marker",lambda:s.node({"Point held","Metering point held · no AF trigger"},clickable=False),25)
        s.cap(labels[newcap],oldcap,newcap,"RAW_JPEG",False)
        s.unchanged(before,"RAW cap change");assert s.bind()==generation
        if held:s.poll("same held point after print-only RAW cap",lambda:s.node({"Point held","Metering point held · no AF trigger"},clickable=False),25)
        zoomed=s.capture("joint-raw-new-cap","DNG");zr=zoomed["captureReport"]
        assert zr["cap"]==newcap and zr["fallback"]=="NONE" and abs(zr["choice"]["confirmedZoom"]-zoom_value)<.0001,zr
        assert zr["decoded"]==q["decoded"] and zr["linearCrop"]==q["linearCrop"] and zr["encoded"]==q["encoded"],(q,zr)
        s.poll("ordinary returns after cap shutter",lambda:s.ordinary(),100)
        assert s.bind()==generation
        before=s.snapshot();s.click({"1×"},60)
        s.poll("actual ordinary unity shortcut retains original finder",lambda:s.ordinary(True),100)
        s.unchanged(before,"unity shortcut");assert s.bind()==generation
        # This public AVD may only expose a standalone single-sensor 1x
        # reset; physical-child anchor dispatch is separately host-tested.
        anchor_logged=bool(re.search(r"optic auto-stop .*target=1\.0(?:\s|$)",s.logs()))
        if not anchor_logged:
            assert zr["choice"]["selectedEquivalentMm"] is None
            assert any("trace="+zr["choice"]["trace"]+" request " in line and "previewChild=null" in line for line in s.logs().splitlines())
        first=s.capture("joint-ordinary-unity-before-native","DNG");fr=first["captureReport"]
        assert abs(fr["choice"]["confirmedZoom"]-1.0)<.01 and fr["rawCropRatio"]<=1.01 and fr["cap"]==newcap,fr
        s.poll("actual ordinary unity returned after completed publication",lambda:s.ordinary(True),120)
        assert s.bind()==generation,"Auto unity opened another camera"
        s.screenshot("joint-ordinary-unity-restored")
        s.results.append({"case":"actual-cap-focus-auto-unity","rawGeneration":generation[0],"oldCap":oldcap,"newCap":newcap,
            "zoomed":zr["choice"]["confirmedZoom"],"zoomedCrop":zr["rawCropRatio"],"unity":fr["choice"]["confirmedZoom"],
            "unityCrop":fr["rawCropRatio"],"sameGeneration":True,"noAutomaticExposure":True,"physicalAnchorCallbackObserved":anchor_logged,
            "meter":{"asksAf":focus[1],"hold":focus[2],"outcome":focus[3],"elapsedMs":int(focus[4]),"heldAcrossCap":held}})
        s.save_results()
        before=s.snapshot();native_entry(s);s.unchanged(before,"native preview navigation")
        s.poll("native real original-only finder",lambda:s.node({NOTE},clickable=False),45)
        s.screenshot("native-pre-exposure")
        raw=s.capture_native("joint-real-native-raw","DNG");rp=raw["captureReport"]
        assert rp["choice"]["plan"]=="native_optic_raw" and rp["choice"]["strictRaw"] is True
        assert rp["nativeCapture"]["raw"] and rp["nativeCapture"]["maximum"] is False
        assert rp["nativeCapture"]["timestampNs"]>0 and len(raw["originals"])==1
        facts=dng_facts(s.out/("joint-real-native-raw-"+raw["verifiedBoundOriginal"]))
        assert facts["raw"]==rp["nativeCapture"]["raw"],(facts,rp)
        raw["independentDng"]=facts;s.save_results()
        s.click({"JPEG"},60)
        jpeg=s.capture_native("joint-real-native-jpeg","JPEG");jp=jpeg["captureReport"];fact=jp["nativeJpegCapture"]
        assert jp["choice"]["plan"]=="native_jpeg"
        assert fact["frame"]>=0 and fact["cameraId"]==rp["nativeCapture"]["cameraId"]
        assert fact["encoded"]==jpeg["originals"][0]["dimensions"] and len(jpeg["originals"])==1
        before=s.snapshot();s.click({"Return to regular camera"},50)
        s.poll("ordinary camera ready after native",lambda:s.ordinary(),120);s.unchanged(before,"native return")
        final=s.capture("joint-ordinary-after-native",None);fp=final["captureReport"]
        assert fp["choice"]["plan"]!="native_optic_raw" and fp["choice"]["requestedRaw"] is True
        if fp["input"]=="JPEG":
            assert fp["fallback"]=="RAW_PAIR_UNAVAILABLE",fp
            before=s.snapshot();s.click({"Reopen the same lens"},60)
            s.poll("ordinary reconnect without shutter",lambda:s.ordinary(),100);s.unchanged(before,"explicit reconnect")
            final=s.capture("joint-ordinary-after-explicit-reconnect","DNG");fp=final["captureReport"]
        assert fp["input"]=="DNG" and fp["fallback"]=="NONE" and fp["precision"]["route"]=="LIBRAW_NATIVE"
        assert len({x["verifiedBoundOriginal"] for x in (base,zoomed,first,raw,jpeg,final)})==6
        s.poll("actual ordinary usable after returned RAW publication",lambda:s.ordinary(),120)
        log=s.out.joinpath("live-logcat.txt").read_text(errors="replace")
        for x in (base,zoomed,first,final):
            trace=x["captureReport"]["choice"]["trace"]
            request=re.search(r"camera shot=(\d+) trace="+trace+r" request ",log);assert request
            n=request[1]
            assert re.search(r"camera shot="+n+r" saved jpeg .*dualRaw=true",log)
            assert re.search(r"camera shot="+n+r" trace="+trace+r" savedDngBytes=[1-9][0-9]*",log)
        trace=rp["choice"]["trace"]
        assert re.search(r"trace="+trace+r" geometry=ok",log),"native active-area geometry gate not observed"
        assert re.search(r"trace="+trace+r" raw-samples-matched=[1-9][0-9]*",log),"native RAW sample witness missing"
        assert re.search(r"trace="+trace+r" same-frame=true",log),"native same-frame evidence missing"
        s.out.joinpath("camera-service-after.txt").write_text(s.shell("dumpsys","media.camera"))
        s.results.append({"case":"final-joint-native-ordinary-return","ordinary":first["verifiedBoundOriginal"],
            "nativeRaw":raw["verifiedBoundOriginal"],"nativeJpeg":jpeg["verifiedBoundOriginal"],
            "ordinaryReturnedRaw":final["verifiedBoundOriginal"],"noAutomaticExposure":True})
        s.save_results();print("ACTUAL_DEC30_JOINED_CAMERA",json.dumps(s.results[-1]),flush=True)

if __name__=="__main__":
    p=argparse.ArgumentParser();p.add_argument("--serial",required=True);p.add_argument("--out",required=True,type=Path)
    a=p.parse_args();s=FinalProof(a.serial,a.out)
    try:s.run()
    finally:
        s.save_results()
        try:s.screenshot("p0-final")
        except Exception:pass
