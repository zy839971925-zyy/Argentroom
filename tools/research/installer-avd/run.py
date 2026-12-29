# SPDX-License-Identifier: GPL-3.0-only
"""Actual Android API35 cross-UID APK handoff proof. Never confirm an installation."""
import argparse
import hashlib
import pathlib
import re
import subprocess
import time
import xml.etree.ElementTree as ET

p = argparse.ArgumentParser()
p.add_argument("--fixture", required=True, type=pathlib.Path)
p.add_argument("--out", required=True, type=pathlib.Path)
a = p.parse_args()
a.out.mkdir(parents=True, exist_ok=True)
digest = hashlib.sha256(a.fixture.read_bytes()).hexdigest()
size = a.fixture.stat().st_size
state = "com.argentroom.app/com.argentroom.app.update.InstallerHandoffProbeActivity"

def adb(*args):
    return subprocess.check_output(["adb", "-s", "emulator-5554", *args], text=True, timeout=55)
def capture(name):
    (a.out / (name + ".png")).write_bytes(subprocess.check_output(["adb", "-s", "emulator-5554", "exec-out", "screencap", "-p"],timeout=20))
def xml():
    adb("shell", "uiautomator", "dump", "/sdcard/test-installer-ui.xml")
    return adb("shell", "cat", "/sdcard/test-installer-ui.xml")
def find(text, timeout=30):
    end = time.monotonic() + timeout
    while time.monotonic() < end:
        try:
            doc = ET.fromstring(xml())
            for n in doc.iter("node"):
                if text.lower() in (n.get("text","") + " " + n.get("content-desc","")).lower():
                    b = [int(i) for i in re.findall("[0-9]+", n.get("bounds",""))]
                    if len(b) == 4 and b[2] > b[0] and b[3] > b[1]:
                        return b
        except (ET.ParseError, subprocess.SubprocessError):
            pass
        time.sleep(1)
    raise AssertionError("UI item not found: " + text)
def click(b):
    adb("shell","input","tap",str((b[0]+b[2])//2),str((b[1]+b[3])//2))
def logs():
    return adb("logcat","-d","-s","InstallerSenderProbe:I","InstallerReaderProbe:I","*:S")
def wait_for(regex, timeout=60):
    end = time.monotonic()+timeout
    while time.monotonic()<end:
        log = logs()
        if " FAIL" in log: raise AssertionError(log)
        matches = re.findall(regex, log)
        if matches: return matches[-1]
        time.sleep(1)
    raise AssertionError("missing "+regex+"\n"+logs())
def launch(route):
    adb("shell","am","force-stop","com.argentroom.app")
    # Force a new activity, preserve private data and prepared file.
    adb("shell","am","start","-n",state,"--es","route",route,"--es","sha256",digest,"--el","size",str(size))
    return wait_for(r"READY uid=(\d+) route="+route+r" reuse=(\w+) uri=(\S+) sha="+digest+r" entries=1")
def pass_receiver(uid):
    result = wait_for(r"PASS uid=(\d+) sha="+digest+r" size="+str(size)+r" writeDenied=true deleteDenied=true siblingDenied=true")
    assert result != uid, "receiver must have a separate UID"
    return result
def version():
    return re.search(r"versionCode=(\d+)",adb("shell","dumpsys","package","com.argentroom.app")).group(1)

try:
    baseline=version()
    adb("logcat","-c")
    sender,reuse,uri=launch("ALWAYS_ASK")
    assert reuse=="false"
    b=find("Argentroom Test Reader")
    capture("01-actual-os-chooser")
    adb("shell","input","keyevent","4")  # cancel the native resolver
    time.sleep(2)
    assert "PASS uid=" not in logs()
    assert version()==baseline
    adb("logcat","-c")
    sender2,reuse2,uri2=launch("ALWAYS_ASK")
    assert (sender2,reuse2,uri2)==(sender,"true",uri)
    b=find("Argentroom Test Reader")
    click(b)
    receiver=pass_receiver(sender)
    capture("02-cross-uid-read-only-result")
    click(find("Return without installing"))
    assert version()==baseline
    adb("logcat","-c")
    sender3,reuse3,uri3=launch("ANDROID_DEFAULT")
    assert (sender3,reuse3,uri3)==(sender,"true",uri)
    # The direct ACTION_VIEW may resolve immediately; on a pristine system,
    # allow the real Android resolver to show this handler and select it.
    if not re.search(r"PASS uid=",logs()):
        click(find("Argentroom Test Reader"))
        # Some ROMs offer a Just once/Always pair; record the preferred-app choice
        # if it exists and is selectable, otherwise only assert direct resolver.
        try:
            always=find("Always",timeout=8)
            capture("03-direct-resolver-default-choice")
            click(always)
            default_persisted=True
        except AssertionError:
            default_persisted=False
            if not re.search(r"PASS uid=",logs()):
                click(find("Just once",timeout=8))
    else:
        default_persisted=True
    assert pass_receiver(sender)==receiver
    capture("04-direct-view")
    click(find("Return without installing"))
    assert version()==baseline
    if default_persisted:
        adb("logcat","-c")
        sender4,reuse4,uri4=launch("ANDROID_DEFAULT")
        assert (sender4,reuse4,uri4)==(sender,"true",uri)
        assert pass_receiver(sender)==receiver
        assert version()==baseline
    result=(f"Android API35; sender uid={sender}; receiver uid={receiver}; size={size}; sha256={digest}; "
            f"chooser cancel did not open a target; reused single file URI; write/delete/sibling denied by OS; "
            f"direct ACTION_VIEW worked; remembered default proven={default_persisted}; installed versionCode unchanged={baseline}\n")
    print(result)
    (a.out/"proof.txt").write_text(result)
finally:
    (a.out/"logcat.txt").write_text(logs())
