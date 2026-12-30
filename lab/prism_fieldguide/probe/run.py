"""Drive the real native About button into the Flutter screen with Android's accessibility tree.
Reports emulator samples only; includes native host→first Flutter raster, PSS and Flutter-engine
timings. No camera, photos, real user files or account data are opened."""
import json,os,re,statistics,subprocess,time,xml.etree.ElementTree as ET
from pathlib import Path
out=Path(os.environ["PROOF"]);out.mkdir(exist_ok=True)
pkg="com.argentroom.app";app=pkg+"/com.argentroom.app.lab.GuideProbeActivity"
def adb(*a,raw=False):
    r=subprocess.run(["adb",*a],stdout=subprocess.PIPE,stderr=subprocess.PIPE,timeout=35,check=True)
    return r.stdout if raw else r.stdout.decode(errors="replace")
def tree():
    adb("shell","uiautomator","dump","/sdcard/fieldguide-probe.xml")
    return ET.fromstring(adb("exec-out","cat","/sdcard/fieldguide-probe.xml"))
aliases={"Camera field guide":("Camera field guide","相机与取景速查"),"Keep the sensor original":("Keep the sensor original","保留传感器原片"),"Keep the existing tones":("Keep the existing tones","保留照片已有的影调"),"Finder":("Finder","取景"),"Preview without altering RAW":("Preview without altering RAW","只影响取景，不烘焙到 RAW")}
def find(label,timeout=35,tap=False,scroll=False):
    end=time.monotonic()+timeout
    seen=set();packages=set();scrolls=0;cleared_launcher=False
    while time.monotonic()<end:
        try:
            nodes=list(tree().iter("node"))
            packages.update(n.get("package","") for n in nodes)
            if not cleared_launcher and not any(n.get("package")==pkg for n in nodes):
                # A Google Launcher boot ANR can cover the real foreground Activity.
                # Only dismiss the unrelated named launcher in this empty CI emulator.
                focus=adb("shell","dumpsys","window")
                if any("mCurrentFocus=" in v and "Application Not Responding: com.google.android.apps.nexuslauncher" in v for v in focus.splitlines()):
                    adb("shell","am","force-stop","com.google.android.apps.nexuslauncher")
                    cleared_launcher=True
                    continue
            seen.update((n.get("text") or n.get("content-desc") or "")[:72] for n in nodes if n.get("package")==pkg)
            labels=[v.casefold() for v in aliases.get(label,(label,))]
            node=next((n for n in nodes if any(v in (n.attrib.get(s) or "").casefold() for v in labels for s in ("text","content-desc"))),None)
            if node is not None:
                nums=[int(i) for i in re.findall(r"-?\d+",node.get("bounds",""))]
                if len(nums)==4 and nums[2]>nums[0] and nums[3]>nums[1]:
                    if tap:adb("shell","input","tap",str((nums[0]+nums[2])//2),str((nums[1]+nums[3])//2))
                    return
            if scroll and any(n.get("package")==pkg for n in nodes):
                # Read actual viewport; do not fling away a just-appearing optional entry.
                bounds=[list(map(int,re.findall(r"-?\d+",n.get("bounds","")))) for n in nodes if n.get("package")==pkg]
                w=max(b[2] for b in bounds if len(b)==4);h=max(b[3] for b in bounds if len(b)==4)
                y0,y1=(.74,.46) if scrolls%8<4 else (.4,.7)
                adb("shell","input","swipe",str(w//2),str(int(h*y0)),str(w//2),str(int(h*y1)),"330")
                scrolls+=1
        except (ET.ParseError,subprocess.CalledProcessError): pass
        time.sleep(.35)
    focus=[x.strip() for x in adb("shell","dumpsys","window").splitlines() if "mCurrentFocus=" in x][:1]
    crash=[x.strip().split("AndroidRuntime:")[-1][:260] for x in adb("logcat","-b","crash","-d","-t","60").splitlines() if any(t in x for t in ("Exception","Caused by","Error","FATAL"))][:4]
    # This CI uses a disposable empty AVD; do not dump arbitrary windows/logs or upload UI trees.
    print("Synthetic AVD screen:",focus,"packages:",sorted(packages),"app labels:",sorted(seen)[:30],"crash summary:",crash,flush=True)
    if pkg in packages:screenshot("app-only-blocked-" + re.sub(r"[^a-zA-Z0-9-]","-",label))
    raise AssertionError("Unreachable via Android accessibility: "+label)
def screenshot(name):
    (out/(name+".png")).write_bytes(adb("exec-out","screencap","-p",raw=True))
def pss():
    text=adb("shell","dumpsys","meminfo",pkg)
    m=re.search(r"TOTAL PSS:\s*(\d+)",text)
    return int(m.group(1)) if m else None
def draw_ms():
    text=adb("logcat","-d","-s","FieldGuideTiming:I","*:S")
    return [int(x) for x in re.findall(r"activity_to_flutter_draw_ms=(\d+)",text)]
def launch():
    start=adb("shell","am","start","-W","-n",app)
    print("Android launch:",start.strip(),flush=True)
    assert "Status: ok" in start, start
    time.sleep(1.2)
    find('Camera field guide',scroll=True)
def back_to_about():
    adb("shell","input","keyevent","4")
    find('Camera field guide',scroll=False)
adb("shell","am","force-stop",pkg);adb("logcat","-c");launch();before=pss()
samples=[]
for attempt in range(3):
    find('Camera field guide',tap=True)
    find("Keep the sensor original")
    if attempt==0:
        screenshot("flutter-raw")
        flutter_pss=pss()
        find("JPEG",tap=True);find("Keep the existing tones");screenshot("flutter-jpeg")
        find("Finder",tap=True);find("Preview without altering RAW")
    if attempt==0:
        time.sleep(1.3)
        frames=re.findall(r"engine_raster=(\d+),(\d+),(\d+)",adb("logcat","-d","-s","FieldGuideTiming:I","*:S"))
        frames=list(map(int,frames[-1])) if frames else None
    back_to_about();samples=draw_ms()
assert len(samples)>=3,samples
time.sleep(.8);after=pss();screenshot('native-back')
adb("shell","settings","put","system","font_scale","2.0")
try:
    adb("shell","am","force-stop",pkg);launch();find("Camera field guide",tap=True);find("Finder",tap=True,scroll=True)
    find("Preview without altering RAW",scroll=True);screenshot("flutter-double-text");back_to_about()
finally:
    adb("shell","settings","put","system","font_scale","1.0")
result=dict(emulator_only=True,flutter_mode="AOT release embedded in x86 debug host",first_entry_ms=samples[0],later_new_engine_ms=samples[1:3],native_before_pss_kib=before,flutter_open_pss_kib=flutter_pss,native_after_close_pss_kib=after,guest_raster_frame_count_p50_us_p95_us=frames)
print(json.dumps(result));(out/"measurements.json").write_text(json.dumps(result,indent=2))
