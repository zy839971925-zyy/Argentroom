#!/usr/bin/env python3
"""Record actual UI on a disposable Android 15 guest. GPL-3.0-or-later.
Only public user-visible navigation and a repository-owned real photo.
"""
import hashlib
import json
from pathlib import Path
import re
import shlex
import subprocess
import time
from camera_avd_smoke import Smoke, PACKAGE

OUT = Path("avd-motion")
NAME = "ArgentroomMotionProof.webp"
SOURCE = Path("docs/images/camera-samples/sunset-platform.webp")
REMOTE = "/sdcard/Pictures/" + NAME
sm = Smoke("emulator-5554", OUT)


def locate(label):
    """A custom Compose rail may expose selected/focusable on its tab node,
    while UIAutomator puts text on the child and says clickable=false.
    Locate the actual displayed label and owning tab; tap actual bounds."""
    root = sm.nodes()
    parents = {ch: p for p in root.iter() for ch in p}
    found = []
    for n in root.iter("node"):
        if n.get("package") != PACKAGE or n.get("enabled") != "true" or not sm.bounds(n):
            continue
        if label not in (n.get("text"), n.get("content-desc")):
            continue
        target = n
        while target is not None and target.get("package") == PACKAGE:
            if target.get("focusable") == "true" or target.get("clickable") == "true":
                break
            target = parents.get(target)
        if target is not None and target.get("package") == PACKAGE and sm.bounds(target):
            found.append(target)
        else:
            found.append(n)
    return max(found, key=lambda n: sm.bounds(n)[3]) if found else None


def selected(label):
    n = locate(label)
    return n is not None and n.get("selected") == "true"


def tap_pt(label):
    n = sm.poll("actual " + label + " tab", lambda: locate(label), 60)
    a, b, c, d = sm.bounds(n)
    return ((a + c) // 2, (b + d) // 2)


def tap(label):
    x,y = tap_pt(label)
    sm.shell("input", "tap", str(x), str(y))


def record(name, labels, coords):
    # The Motion proof may use screenrecord if this guest supports MediaCodec.
    # Selection assertions and real stills are mandatory even when it cannot.
    remote = "/sdcard/argentroom-motion-" + name + ".mp4"
    sm.shell("rm", "-f", remote)
    path = OUT / (name + ".mp4")
    proc = subprocess.Popen(["adb", "-s", sm.serial, "shell", "screenrecord",
                             "--time-limit", "8", "--size", "540x1200",
                             "--bit-rate", "3000000", remote],
                            stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    events = []
    try:
        time.sleep(.8)
        for label in labels:
            x, y = coords[label]
            t = time.monotonic()
            sm.shell("input", "tap", str(x), str(y))
            events.append({"target": label, "x": x, "y": y, "hostMonotonic": t})
            time.sleep(.45)
        sm.poll(name + " selected final target", lambda: selected(labels[-1]), 30)
        sm.screenshot(name + "-selected")
    finally:
        try: _, err = proc.communicate(timeout=15)
        except subprocess.TimeoutExpired:
            proc.terminate()
            _, err = proc.communicate(timeout=10)
        if proc.returncode == 0:
            sm.adb("pull", remote, str(path), check=False, timeout=35)
        recorded = path.exists() and path.stat().st_size > 1024 and path.read_bytes()[4:8] == b"ftyp"
        if path.exists() and not recorded:
            path.unlink()
        (OUT / (name + "-events.json")).write_text(json.dumps({
            "actualInput": events, "recorded": recorded,
            "recorderResult": proc.returncode, "recorderStderr": err.decode(errors="replace")[-1000:],
            "videoBytes": path.stat().st_size if recorded else 0}, indent=2) + "\n")
        sm.shell("rm", "-f", remote, check=False)


def main():
    assert sm.shell("getprop", "ro.kernel.qemu").strip() == "1"
    digest = hashlib.sha256(SOURCE.read_bytes()).hexdigest()
    sm.shell("mkdir", "-p", "/sdcard/Pictures")
    sm.adb("push", str(SOURCE), REMOTE)
    sm.shell("am", "broadcast", "-a", "android.intent.action.MEDIA_SCANNER_SCAN_FILE",
             "-d", "file://" + REMOTE)
    def public_id():
        uri = "content://media/external/images/media"
        where = shlex.quote("_display_name='" + NAME + "'")
        row = sm.shell("content", "query", "--uri", uri, "--projection", "_id", "--where", where)
        ids = re.findall(r"_id=(\d+)", row)
        return ids[0] if len(ids) == 1 else None
    media_id = sm.poll("one actual scanner row", public_id, 45)
    for perm in ("READ_MEDIA_IMAGES", "CAMERA", "POST_NOTIFICATIONS"):
        sm.shell("pm", "grant", PACKAGE, "android.permission." + perm, check=False)
    # Onboarding has a perpetual ambient bloom; waitForIdle in UiAutomator
    # cannot consistently dump it while animating. Disable motion only while
    # selecting the initial screen, then restore/record real normal motion.
    scales = ("animator_duration_scale", "window_animation_scale", "transition_animation_scale")
    for setting in scales:
        sm.shell("settings", "put", "global", setting, "0")
    sm.shell("am", "start", "-W", "-n", PACKAGE + "/.MainActivity")
    initial = sm.poll("actual initial screen", lambda: "first" if locate("Skip") is not None else
        ("home" if locate("Albums") is not None else None), 90)
    if initial == "first":
        if not selected("Gallery"):
            tap("Gallery")
            sm.poll("actual onboarding Gallery selected", lambda: selected("Gallery"), 30)
        tap("Skip")
    sm.poll("actual home dock ready", lambda: locate("Albums") is not None, 80)
    sm.poll("actual home selected Gallery", lambda: selected("Gallery"), 50)
    for setting in scales:
        sm.shell("settings", "put", "global", setting, "1")
    time.sleep(1.5)
    for setting in scales:
        value = sm.shell("settings","get","global",setting).strip()
        assert float(value)==1.0, "normal motion not restored"
    home = {x: tap_pt(x) for x in ["Gallery", "Albums", "Folder"]}
    sm.screenshot("gallery-before")
    record("home-dock", ["Albums", "Folder", "Albums", "Gallery"], home)
    # Public standard VIEW with a true MediaStore URI, rather than an injected editor state.
    sm.shell("am", "start", "-W", "-a", "android.intent.action.VIEW",
             "-d", "content://media/external/images/media/" + media_id, "-t", "image/webp",
             "--grant-read-uri-permission", "-n", PACKAGE + "/.MainActivity")
    sm.poll("editor export control", lambda: locate("Export"), 120)
    sm.poll("actual imported source identity", lambda: any(NAME in n.get("text", "") or
        NAME in n.get("content-desc", "") for n in sm.nodes().iter("node") if n.get("package") == PACKAGE), 120)
    light = next((x for x in ("Light", "Camera") if locate(x) is not None), None)
    other = next((x for x in ("Color", "Scan", "Composition") if locate(x) is not None), None)
    assert light and other, "actual process tabs not exposed"
    film = "Film"
    coords = {x: tap_pt(x) for x in (light, film, other)}
    if not selected(light):
        x, y = coords[light]
        sm.shell("input", "tap", str(x), str(y))
        sm.poll(light + " selected", lambda: selected(light), 30)
    sm.screenshot("editor-before")
    record("editor-pane", [film, other, film, light], coords)
    assert hashlib.sha256(sm.adb("exec-out", "cat", REMOTE)).hexdigest() == digest, "original changed"
    (OUT / "journey.json").write_text(json.dumps({"mediaId": media_id, "sourceSha256": digest,
        "actualGalleryRoute": True, "actualEditorRoute": True, "sourceUnchanged": True,
        "physicalHardware": False, "testOnlyX86": True}, indent=2) + "\n")


if __name__ == "__main__":
    try:
        main()
    except Exception:
        sm.screenshot("failure")
        try: sm.nodes()
        except Exception: pass
        raise
