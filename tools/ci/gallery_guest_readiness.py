#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Input readiness for the dedicated, disposable Google API 35 release-test guest."""
from __future__ import annotations

import argparse
from dataclasses import dataclass
import json
from pathlib import Path
import re
import shlex
import subprocess
import time

if __package__:
    from .gallery_save_probe import APP, GATE, TABLE, only_rows, require, validate_guest
else:
    from gallery_save_probe import APP, GATE, TABLE, only_rows, require, validate_guest

SETUP = "com.google.android.googlesdksetup"
SETUP_ANR = "Application Not Responding: " + SETUP
HOME_PACKAGE = "com.google.android.apps.nexuslauncher"
HOME = HOME_PACKAGE + "/" + HOME_PACKAGE + ".NexusLauncherActivity"
HOME_ANR = "Application Not Responding: " + HOME_PACKAGE
PREVIOUS = APP + "/" + APP + ".MainActivity"
HOLD = 2.0
MAX_ANR_AGE = 60
BOOT_WAIT = 75.0
PREVIOUS_WAIT = 24.0

FOCUS = re.compile(r"^\s*mCurrentFocus\s*=\s*Window\{([a-fA-F0-9]+)\s+u0\s+([^}\r\n]+)\}\s*$", re.M)
APP_FOCUS = re.compile(r"^\s*mFocusedApp\s*=\s*ActivityRecord\{[a-fA-F0-9]+\s+u0\s+([\w./]+)(?:\s+t-?\d+)?\}\s*$", re.M)
DISPLAY = re.compile(r"\bmTopFocusedDisplayId\s*=\s*(\d+)\b")
BLOCK = re.compile(r"^\s*Window #\d+ Window\{([a-fA-F0-9]+)\s+u(\d+)\s+([^}\r\n]+)\}:\s*$", re.M)
OWNER = re.compile(r"^\s*mOwnerUid=1000\s+[^\r\n]*?\bpackage=android(?=\s|$)", re.M)
ANR = re.compile(r"^\s*(\d{9,12}\.\d{3,9})\s+\d+\s+\d+\s+[VDIWEF]\s+am_anr\s*:"
                 r"\s*\[\s*0\s*,\s*(\d+)\s*,\s*" + re.escape(SETUP) + r"\s*,", re.M)


def component(name):
    if not re.fullmatch(r"[A-Za-z][\w.]+/\.?[A-Za-z][\w.$]*", name):
        return None
    pkg, klass = name.split("/")
    return pkg + "/" + (pkg + klass if klass.startswith(".") else klass)


@dataclass(frozen=True)
class Focus:
    token: str
    title: str
    activity: str | None

    def has_activity(self, expected):
        # A resumed task behind a system error is not the actual input focus.
        return component(self.title) == self.activity == expected

    def tag(self):
        if self.title == SETUP_ANR:
            return "sdk-setup-anr"
        if self.title == HOME_ANR:
            # Attribution by window title for diagnostics only; never a
            # basis for taking any action against Launcher.
            return "launcher-anr-window-title"
        if self.has_activity(HOME):
            return "launcher"
        if self.has_activity(PREVIOUS):
            return "argentroom-main"
        return "unclassified"


def parse_focus(dump):
    active = FOCUS.findall(dump)
    if len(active) != 1 or any(display != "0" for display in DISPLAY.findall(dump)):
        return None
    activity = APP_FOCUS.findall(dump)
    return Focus(active[0][0], active[0][1], component(activity[0]) if len(activity) == 1 else None)


def system_owns_setup_dialog(focus, windows):
    blocks = list(BLOCK.finditer(windows))
    evidence = [windows[block.end(): blocks[i + 1].start() if i + 1 < len(blocks) else len(windows)]
                for i, block in enumerate(blocks)
                if block[1] == focus.token and block[2] == "0" and block[3] == SETUP_ANR]
    return len(evidence) == 1 and OWNER.search(evidence[0]) is not None


def matching_setup_anr(event_dump, guest_epoch, running_pid):
    if not re.fullmatch(r"[1-9][0-9]{0,7}", running_pid) or not re.fullmatch(r"[0-9]{9,12}", guest_epoch):
        return None
    ages = [int(guest_epoch) - float(timestamp) for timestamp, pid in ANR.findall(event_dump) if pid == running_pid]
    # Guest date is truncated to whole seconds. Do not compare with host time.
    fresh = [age for age in ages if -1 <= age <= MAX_ANR_AGE]
    return max(0, round(min(fresh) * 1000)) if fresh else None


class Hold:
    def __init__(self):
        self.focus = None
        self.since = 0.0
        self.count = 0

    def observe(self, now, state, expected):
        if not state or not state.has_activity(expected):
            self.focus = None
            self.count = 0
            return False
        if state != self.focus:
            self.focus, self.since, self.count = state, now, 0
        self.count += 1
        return self.count >= 3 and now - self.since >= HOLD


class GuestAwaiting(ValueError):
    """A read is not mature yet. The code is fixed evidence, never raw output."""


class GuestRefused(ValueError):
    """Positive evidence contradicts the disposable guest contract."""


def check_read(code, callback, *args):
    try:
        return callback(*args)
    except (ValueError, subprocess.TimeoutExpired):
        raise GuestAwaiting(code) from None


def nonempty(value, reason):
    if not value:
        raise GuestAwaiting(reason)
    return value


class Device:
    def __init__(self, serial, deadline, monotonic=time.monotonic):
        self.serial = serial
        self.deadline = deadline
        self.monotonic = monotonic

    def shell(self, *args, allow_absent=False):
        remaining = self.deadline - self.monotonic()
        if remaining <= 0:
            raise TimeoutError("Guest readiness deadline exceeded")
        # Only fixed, local command paths and allowlisted identifiers reach adb.
        p = subprocess.run(["adb", "-s", self.serial, "shell", shlex.join(args)],
                           capture_output=True, text=True, timeout=min(5, remaining))
        if allow_absent and p.returncode == 1 and not p.stdout.strip() and not p.stderr.strip():
            return ""
        if p.returncode != 0:
            raise ValueError("Guest readiness shell command failed")
        return p.stdout.strip()

    def property(self, key):
        return self.shell("getprop", key)

    def target_packages(self):
        # A settled PM includes the Android framework package. Do not infer
        # that the guest has no app from a failed/empty PackageManager service.
        packages = self.shell("pm", "list", "packages", "--user", "0").splitlines()
        if ("package:android" not in packages
                or any(not re.fullmatch(r"package:[A-Za-z0-9_.]+", item) for item in packages)):
            raise ValueError("PackageManager has no verifiable package list")
        return {item for item in packages if item in ("package:" + APP, "package:" + GATE)}

    def blank_gallery(self):
        return not only_rows(self.shell("content", "query", "--uri", TABLE, "--projection", "_id"))

    def inspect_focus(self):
        # Focus fields live in the display dump; the separate windows dump is
        # only used for the ANR's actual system-owned WindowState record.
        return parse_focus(self.shell("dumpsys", "window", "displays"))

    def check_provisioned(self):
        for code, read, args in (
            ("guest-boot-incomplete", self.property, ("sys.boot_completed",)),
            ("device-not-provisioned", self.shell, ("settings", "get", "global", "device_provisioned")),
            ("primary-user-setup-incomplete", self.shell,
             ("settings", "--user", "0", "get", "secure", "user_setup_complete")),
        ):
            if check_read(code, read, *args) != "1":
                raise GuestAwaiting(code)

    def provisioned(self):
        try:
            self.check_provisioned()
            return True
        except GuestAwaiting:
            return False

    def checked_platform(self, phase):
        qemu = check_read("emulator-properties-unavailable", self.property, "ro.boot.qemu")
        if not qemu:
            qemu = check_read("emulator-properties-unavailable", self.property, "ro.kernel.qemu")
        sdk = check_read("sdk-property-unavailable", self.property, "ro.build.version.sdk")
        try:
            validate_guest(self.serial, nonempty(qemu, "emulator-properties-unavailable"),
                           nonempty(sdk, "sdk-property-unavailable"))
        except GuestAwaiting:
            raise
        except ValueError:
            raise GuestRefused("not-api35-emulator") from None
        name = nonempty(check_read("product-property-unavailable", self.property, "ro.product.name"),
                        "product-property-unavailable")
        hardware = nonempty(check_read("hardware-property-unavailable", self.property, "ro.hardware"),
                            "hardware-property-unavailable")
        if not name.startswith("sdk_gphone") or hardware not in ("ranchu", "goldfish"):
            raise GuestRefused("not-stock-google-emulator")
        abis = nonempty(check_read("abi-property-unavailable", self.property, "ro.product.cpu.abilist"),
                        "abi-property-unavailable")
        if "arm64-v8a" not in abis.split(","):
            raise GuestRefused("arm64-unavailable")

        # The runner's sys.boot_completed is not evidence that the initial
        # user and its provider services are ready to be queried yet.
        self.check_provisioned()
        user = check_read("current-user-unavailable", self.shell, "am", "get-current-user")
        if not re.fullmatch(r"[0-9]+", user):
            raise GuestAwaiting("current-user-unavailable")
        if user != "0":
            raise GuestRefused("not-primary-user")
        if not check_read("gallery-index-unavailable", self.blank_gallery):
            raise GuestRefused("gallery-not-empty")
        installed = check_read("package-index-unavailable", self.target_packages)
        if phase == "boot":
            if installed:
                raise GuestRefused("app-or-gate-already-installed")
        else:
            if installed != {"package:" + APP}:
                raise GuestRefused("unexpected-predecessor-package-state")
            package = check_read("predecessor-manifest-unavailable", self.shell, "dumpsys", "package", APP)
            versions = re.findall(r"(?m)^\s*versionCode=(\d+)(?:\s|$)", package)
            if not versions:
                raise GuestAwaiting("predecessor-manifest-unavailable")
            if versions != ["33"]:
                raise GuestRefused("predecessor-version-mismatch")

    def setup_diagnosis(self, focus):
        """No write; use independent live WMS, PM, PID and event-buffer observations."""
        owned = system_owns_setup_dialog(focus, self.shell("dumpsys", "window", "windows"))
        system = self.shell("pm", "list", "packages", "-s", "--user", "0", SETUP).splitlines() == [
            "package:" + SETUP]
        pid = self.shell("pidof", SETUP, allow_absent=True)
        epoch = self.shell("date", "+%s")
        events = self.shell("logcat", "-d", "-b", "events", "-v", "epoch", "-s", "am_anr:I")
        age = matching_setup_anr(events, epoch, pid)
        return {"systemOwnsFocusedWindow": owned, "sdkSetupIsSystemPackage": system,
                "matchingRecentLivePidEventAgeMs": age}, pid


def may_stop_sdk_setup(phase, opted_in, attempted, ready_guest, focus, refreshed_focus,
                       presence, probe_pid, refreshed_pid, diagnosis):
    return (phase == "boot" and opted_in and not attempted and ready_guest and not presence
            and focus is not None and focus.title == SETUP_ANR and focus == refreshed_focus
            and bool(probe_pid) and probe_pid == refreshed_pid
            and diagnosis["systemOwnsFocusedWindow"] and diagnosis["sdkSetupIsSystemPackage"]
            and diagnosis["matchingRecentLivePidEventAgeMs"] is not None)


def await_checked_platform(device, phase, report, pause):
    # Read-only recovery never extends the existing startup deadline.
    while device.monotonic() < device.deadline:
        try:
            device.checked_platform(phase)
            report["platformValidated"] = True
            return
        except GuestAwaiting as not_ready:
            code = str(not_ready)
            report["lastUnreadyPrecondition"] = code
            counts = report.setdefault("transientPreconditions", {})
            counts[code] = counts.get(code, 0) + 1
        pause(min(0.65, max(0, device.deadline - device.monotonic())))
    raise TimeoutError("The guest platform preconditions did not stabilize")


def await_foreground(device, phase, opted_in, report, pause=time.sleep, record_attempt=lambda: None):
    await_checked_platform(device, phase, report, pause)
    expected = HOME if phase == "boot" else PREVIOUS
    hold = Hold()
    attempted = False
    checked_token = None
    while device.monotonic() < device.deadline:
        try:
            ready_guest = device.provisioned()
            current = device.inspect_focus()
        except (ValueError, subprocess.TimeoutExpired):
            # A busy boot may miss a read; it cannot extend or preserve a
            # stable-focus interval, or cause a mutating retry.
            ready_guest, current = False, None
            report["foregroundReadFailures"] = report.get("foregroundReadFailures", 0) + 1
        report["lastFocus"] = current.tag() if current else "absent-or-ambiguous"
        report["provisioned"] = ready_guest
        if (phase == "boot" and opted_in and ready_guest and not attempted and current
                and current.title == SETUP_ANR and current.token != checked_token):
            # Do not wait the guest out with repeated destructive or diagnostic
            # probes on a stale window token. Only one fully attributed stop.
            checked_token = current.token
            sample_begin = device.monotonic()
            diagnosis, pid = device.setup_diagnosis(current)
            report["sdkSetupAnrEvidence"] = diagnosis
            fresh_guest = (device.shell("am", "get-current-user") == "0" and device.provisioned())
            installed = device.target_packages()
            refreshed = device.inspect_focus()
            latest_pid = device.shell("pidof", SETUP, allow_absent=True)
            age_ms = diagnosis["matchingRecentLivePidEventAgeMs"]
            if age_ms is not None and age_ms + (device.monotonic() - sample_begin) * 1000 > MAX_ANR_AGE * 1000:
                diagnosis["matchingRecentLivePidEventAgeMs"] = None
            if may_stop_sdk_setup(phase, opted_in, attempted, fresh_guest, current, refreshed,
                                  installed, pid, latest_pid, diagnosis):
                # No dialog tap, settings changes, package disable or other
                # target. This exception is confined to the unused ephemeral AVD.
                attempted = True
                report["setupStopAttempted"] = True
                report["setupStopPid"] = int(pid)
                record_attempt()
                device.shell("am", "force-stop", "--user", "0", SETUP)
                hold = Hold()
                continue
        if hold.observe(device.monotonic(), current if ready_guest else None, expected):
            report["result"] = "READY"
            report["expectedForeground"] = expected
            return
        pause(min(0.65, max(0, device.deadline - device.monotonic())))
    raise TimeoutError("The actual guest foreground did not stabilize")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("phase", choices=("boot", "previous"))
    parser.add_argument("--serial", required=True)
    parser.add_argument("--evidence", type=Path, required=True)
    parser.add_argument("--repair-known-setup-anr", action="store_true", help="explicit opt-in; boot phase only")
    args = parser.parse_args()
    if not re.fullmatch(r"emulator-[0-9]+", args.serial):
        parser.error("Only a directly connected disposable emulator is permitted")
    if args.phase != "boot" and args.repair_known_setup_anr:
        parser.error("ANR repair is not allowed after installing the app")
    report = {"phase": args.phase, "repairOptIn": args.repair_known_setup_anr,
              "setupStopAttempted": False, "result": "NOT_READY"}
    try:
        # A second invocation against the same job evidence cannot repeat the
        # scoped stop even if the first invocation is interrupted while acting.
        with args.evidence.open("x", encoding="utf-8") as out:
            json.dump(report, out, indent=2)
            out.write("\n")
    except OSError:
        parser.error("Readiness evidence must be a new writable file")
    start = time.monotonic()
    def record():
        report["elapsedMs"] = round((time.monotonic() - start) * 1000)
        args.evidence.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")

    result = 0
    try:
        await_foreground(Device(args.serial, start + (BOOT_WAIT if args.phase == "boot" else PREVIOUS_WAIT)),
                         args.phase, args.repair_known_setup_anr, report, record_attempt=record)
    except GuestRefused as error:
        report["failureCategory"] = "unsafe-guest-precondition"
        report["refusedPrecondition"] = str(error)
        result = 1
    except (ValueError, TimeoutError, subprocess.SubprocessError, OSError) as error:
        # Do not surface the raw ADB dump or content of unknown dialogs.
        report["failureCategory"] = ("deadline-or-transport" if isinstance(error, (TimeoutError, subprocess.SubprocessError))
                                     else "precondition-or-shell")
        result = 1
    record()
    if result:
        print("Disposable Android guest was not ready. See sanitized readiness evidence.")
    else:
        print(f"Android {args.phase} foreground is stable" + (" after one scoped SDK Setup stop"
              if report["setupStopAttempted"] else ""))
    raise SystemExit(result)


if __name__ == "__main__":
    main()
