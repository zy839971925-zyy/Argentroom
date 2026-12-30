#!/usr/bin/env python3
"""Real disposable CameraX finder method-entry scopes, not a speed/FPS test.
ART method tracing instruments/deoptimizes code; counts establish what
executed within these two short observed input windows only.
SPDX-License-Identifier: GPL-3.0-or-later
"""
import argparse, collections, hashlib, json, re, struct, time
from pathlib import Path
from camera_avd_smoke import Smoke, PACKAGE
from camera_combined_optic_avd import matching_node

METHODS = {
    "SpCameraScreenKt": {"SpCameraContent"},
    "SpCameraBenchKt": {"CameraBench"},
    "SpCameraZoomKt": {"CameraZoomRing", "CameraZoomStopRow", "CameraZoomStopLabel"},
    "SpCameraFinderKt": {"CameraFinder"},
    "SpCameraSignalsKt": {"CameraStatus", "CameraFeedbackLayer", "cameraProgress"},
}
PURE = {"planCameraSession", "cameraReadoutOffer", "resolveActiveCameraOptics",
        "formatZoom", "visibleOpticMarks", "uniqueOpticMarks"}

def parse_trace(path):
    b=path.read_bytes(); methods={};threads={}; summary=""
    interesting={};root_ids=set();observed=collections.Counter();nested=collections.Counter()
    stack=[];events=0
    u2=lambda at:struct.unpack_from("<H",b,at)[0]
    u4=lambda at:struct.unpack_from("<I",b,at)[0]
    def method(line):
        f=line.decode("utf8","replace").rstrip("\n").split("\t")
        if len(f)<3:return
        mid=int(f[0],16);owner=f[1].replace("/",".");name=f[2];methods[mid]=(owner,name)
        simple=owner.rsplit(".",1)[-1].rstrip(";")
        if owner.startswith(("com.argentroom.app.camera.","Lcom.argentroom.app.camera.")) and (
            name in PURE or name in METHODS.get(simple,set())):
            interesting[mid]=f"{simple}.{name}"
            if name=="SpCameraContent":root_ids.add(mid)
    def event(tid,action):
        nonlocal events
        if threads.get(tid)!="main":return
        events+=1;mid=action&~3;kind=action&3
        if kind==0:
            if mid in interesting:
                key=interesting[mid];observed[key]+=1
                if any(x in root_ids for x in stack):nested[key]+=1
            stack.append(mid)
        elif kind in (1,2):
            if stack and stack[-1]==mid:stack.pop()
            elif mid in stack:
                i=len(stack)-1-stack[::-1].index(mid);del stack[i:]
    if b.startswith(b"SLOW"):
        ver=u2(4); assert ver in (0xf2,0xf3),f"unsupported ART streaming version {ver:#x}"
        pos=u2(6); size=14 if ver==0xf3 else 10
        assert pos==32 and (ver!=0xf3 or u2(16)==size)
        while pos<len(b):
            tid=u2(pos)
            if tid:
                event(tid,u4(pos+2));pos+=size;continue
            op=b[pos+2]
            if op==1:
                n=u2(pos+3);start=pos+5;method(b[start:start+n]);pos=start+n
            elif op==2:
                thread=u2(pos+3);n=u2(pos+5);start=pos+7
                threads[thread]=b[start:start+n].decode("utf8","replace");pos=start+n
            elif op==3:
                n=u4(pos+3);start=pos+7;summary=b[start:start+n].decode("utf8","replace")
                pos=start+n;assert pos==len(b),"unexpected data after summary";break
            else:raise AssertionError(f"unknown ART streaming opcode {op}")
    elif b.startswith(b"*version\n"):
        end=b.index(b"*end\n")+len(b"*end\n");summary=b[:end].decode("utf8","replace")
        assert b[end:end+4]==b"SLOW"
        section=""
        for line in b[:end].splitlines():
            if line.startswith(b"*"):section=line.decode();continue
            if section=="*methods":method(line)
            elif section=="*threads":
                f=line.split(b"\t",1)
                if len(f)==2:threads[int(f[0])]=f[1].decode("utf8","replace")
        ver=u2(end+4);assert ver in (2,3),f"unsupported ART trace version {ver}"
        size=14 if ver==3 else 10;pos=end+u2(end+6)
        while pos+size<=len(b):
            event(u2(pos),u4(pos+2));pos+=size
        assert pos==len(b)
    else:raise AssertionError("unrecognized trace header")
    main=[tid for tid,name in threads.items() if name=="main"]
    assert len(main)==1,{"main":main,"threads":len(threads)}
    overflow="data-file-overflow=true" in summary
    assert summary and "data-file-overflow=false" in summary,{"overflow":overflow,"summary":summary[:300]}
    return {"traceSha256":hashlib.sha256(b).hexdigest(),"bytes":len(b),"version":ver,
        "overflow":overflow,"mainEvents":events,"methodEntries":dict(observed),
        "entriesInsideRoot":dict(nested),"traceSummary":[l for l in summary.splitlines() if "=" in l and "pid=" not in l][:10]}

class ScopeProof(Smoke):
    def trace(self,label,gesture=None):
        remote=f"/data/local/tmp/argentroom-{label}.trace"
        self.shell("rm","-f",remote)
        self.shell("am","profile","start","--streaming",PACKAGE,remote,timeout=35)
        try:
            def started():
                size=self.shell("stat","-c","%s",remote,check=False).strip()
                return size.isdigit() and int(size)>32
            self.poll("method trace actual thread/header written",started,25)
            if gesture:
                self.shell("input","swipe",*map(str,gesture),timeout=25)
                # Instrumentation is slow; allow the submitted input and
                # CameraX confirmation to execute before asking ART to stop.
                time.sleep(1.0)
            else:time.sleep(.55)
        finally:self.shell("am","profile","stop",PACKAGE,timeout=45)
        # AM's profile stop is a request to ActivityThread, not an atomic
        # filesystem commit. The first run's 824B SLOW header and thread
        # names were incomplete because we pulled before the summary.
        self.poll("ART stream actual complete summary terminator",
            lambda:self.adb("exec-out","tail","-c","5",remote,check=False)==b"*end\n",45)
        path=self.out/(label+".trace")
        self.adb("pull",remote,str(path),timeout=100)
        self.shell("rm","-f",remote)
        result=parse_trace(path)
        result["label"]=label;self.results.append(result);self.save_results()
        # Compress actual diagnostics after parsing, preserving the independent
        # byte checksum of the trace. Do not report its timings as performance.
        import gzip,shutil
        with path.open("rb") as src,gzip.open(str(path)+".gz","wb",compresslevel=4) as dst:shutil.copyfileobj(src,dst)
        path.unlink()
        return result
    def run(self):
        assert self.shell("getprop","ro.kernel.qemu").strip()=="1"
        self.shell("pm","grant",PACKAGE,"android.permission.CAMERA")
        self.shell("pm","grant",PACKAGE,"android.permission.POST_NOTIFICATIONS",check=False)
        self.shell("am","start","-W","-n",PACKAGE+"/.MainActivity")
        self.click({"Camera"},120,lower_action=True)
        self.poll("real rear finder",lambda:self.node({"Take Photo"}),120)
        def wheel():
            return matching_node(self,lambda n:"Zoom · tap a mark or slide to adjust" in n.get("content-desc",""),False)
        z=self.poll("actual zoom control",wheel,90);a,b,c,d=self.bounds(z);w=c-a;y=(b+d)//2
        assert w>35
        self.trace("idle")
        real=self.trace("zoom",(a+w//8,y,c-w//8,y,550))
        self.poll("real shutter after traced input",lambda:self.node({"Take Photo"}),120)
        shot=self.capture("traced-real-zoom","DNG")
        q=shot["captureReport"]
        assert q["choice"]["confirmedZoom"]>1.01 and q["input"]=="DNG" and q["fallback"]=="NONE",q
        assert any(k.endswith(".SpCameraContent") and n>0 for k,n in real["methodEntries"].items()),real
        self.results.append({"case":"trace-scope-confirmation","zoom":q["choice"]["confirmedZoom"],
            "actualDng":True,"profileInstrumented":True,"timingIsNotBenchmark":True})
        self.save_results()
if __name__=="__main__":
    p=argparse.ArgumentParser();p.add_argument("--serial",required=True);p.add_argument("--out",required=True,type=Path)
    a=p.parse_args();s=ScopeProof(a.serial,a.out)
    try:s.run()
    finally:
        s.save_results()
        try:s.screenshot("final")
        except Exception:pass
