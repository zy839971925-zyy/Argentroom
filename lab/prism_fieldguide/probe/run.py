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
def find(label,timeout=18,tap=False,scroll=False):
    end=time.monotonic()+timeout
    while time.monotonic()<end:
        try:
            nodes=tree().iter("node")
            node=next((n for n in nodes if any(label.casefold() in (n.attrib.get(s) or "").casefold() for s in ("text","content-desc"))),None)
            if node is not None:
                nums=[int(i) for i in re.findall(r"-?\d+",node.get("bounds",""))]
                if len(nums)==4 and nums[2]>nums[0] and nums[3]>nums[1]:
                    if tap:adb("shell","input","tap",str((nums[0]+nums[2])//2),str((nums[1]+nums[3])//2))
                    return
            if scroll:adb("shell","input","swipe","510","1450","510","900","260")
        except (ET.ParseError,subprocess.CalledProcessError): pass
        time.sleep(.35)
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
    adb("shell","am","start","-W","-n",app)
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
