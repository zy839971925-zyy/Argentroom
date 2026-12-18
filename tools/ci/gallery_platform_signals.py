#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Filter read-only Android QA system evidence. Never copy raw logcat, titles or DropBox entries."""
import argparse
import collections
import json
import re
import sys

# Android API 35 event-log field positions, with user then PID in every row.
PROCESS_INDEX = {
    "am_anr": 2, "am_crash": 2, "am_kill": 2, "am_proc_died": 2,
    "am_proc_start": 3, "am_process_start_timeout": 3,
}
SCOPES = {
    "com.argentroom.app": "target",
    "com.android.systemui": "system-ui",
    "com.google.android.googlesdksetup": "sdk-setup",
    "system_server": "system-server",
}
SIGNALS = {
    "ImmersiveModeConfirmation": "immersive-lesson",
    "DeprecatedAbiDialog": "abi-warning",
    "UnsupportedCompileSdkDialog": "compile-sdk-warning",
    "DeprecatedTargetSdkVersionDialog": "target-sdk-warning",
    "UnsupportedDisplaySizeDialog": "display-warning",
    "Application Error: com.argentroom.app": "target-error",
    "Application Not Responding: com.argentroom.app": "target-anr",
    "Application Error: com.android.systemui": "system-ui-error",
    "Application Not Responding: com.android.systemui": "system-ui-anr",
    "Application Not Responding: com.google.android.googlesdksetup": "sdk-setup-anr",
    "com.argentroom.app/com.argentroom.app.MainActivity": "target-main",
    "com.argentroom.app/.MainActivity": "target-main",
}
DROP_TAG = re.compile(r"^(\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2})\s+"
                      r"(data_app_anr|data_app_crash|data_app_native_crash|system_app_anr|"
                      r"system_app_crash|system_server_anr|system_server_crash|"
                      r"system_server_watchdog|SYSTEM_TOMBSTONE)(?=\s|$)")
STAMP = r"(\d{2}-\d{2} \d{2}:\d{2}:\d{2}\.\d{3})"
EVENT = re.compile(r"^" + STAMP + r"\s+\d+\s+\d+\s+[VIDWEF]\s+(am_[a-z_]+)\s*:\s*\[([^\]\r\n]*)\]")
NATIVE = re.compile(r"^" + STAMP + r"\s+(\d+)\s+\d+\s+[VIDWEF]\s+"
                    r"(nativebridge|native_bridge|ndk_translation|libndk_translation)\s*:\s*(.*)$", re.I)
WINDOW = re.compile(r"^\s*(?:mCurrentFocus=|mFocusedApp=|Window #\d+ )"
                    r"(?:Window|ActivityRecord)\{[0-9a-f]+\s+u\d+\s+([^}]+)\}\s*:?\s*$")
INPUT_ANR = re.compile(r"^" + STAMP + r"\s+(\d+)\s+\d+\s+[VIDWEF]\s+"
    r"WindowManager\s*:\s*ANR in Window\{[0-9a-f]+\s+u0\s+([^}]+)\}.*?Waited (\d+)ms")
EXIT = re.compile(r"\bpid=(\d+)\b[^\r\n]*?\bprocess=com\.argentroom\.app(?=\s|,)"
                  r"[^\r\n]*?\breason=(\d+)\b(?:\s*\([^)]+\))?[^\r\n]*?\bstatus=(-?\d+)\b")


def filter_evidence(mode, lines):
    result = collections.deque(maxlen=40)
    for raw in lines:
        if len(raw) > 32768:
            continue
        if mode == "events":
            event = EVENT.match(raw)
            if not event or event[2] not in PROCESS_INDEX:
                continue
            fields = [part.strip() for part in event[3].split(",", maxsplit=5)]
            ix = PROCESS_INDEX[event[2]]
            if len(fields) <= ix or fields[0] != "0" or not fields[1].isdigit() or fields[ix] not in SCOPES:
                continue
            result.append(dict(time=event[1], event=event[2], pid=int(fields[1]), scope=SCOPES[fields[ix]]))
        elif mode == "windows":
            window = WINDOW.match(raw)
            if not window:
                continue
            title = window[1].removesuffix(" t-1")
            title = re.sub(r" t\d+$", "", title)
            focus = raw.lstrip().startswith(("mCurrentFocus=", "mFocusedApp="))
            result.append(dict(surface="focus" if focus else "listed", signal=SIGNALS.get(title, "unclassified")))
        elif mode == "dropbox":
            entry = DROP_TAG.match(raw)
            if entry:
                # Time/tag only. The index has no package; never attribute this to the app.
                result.append(dict(time=entry[1], tag=entry[2], scope="guest-unattributed"))
        elif mode == "exits":
            entry = EXIT.search(raw)
            if entry:
                result.append(dict(pid=int(entry[1]), reason=int(entry[2]), status=int(entry[3]), scope="target"))
        elif mode == "input":
            event = INPUT_ANR.match(raw)
            if event:
                result.append(dict(time=event[1], systemPid=int(event[2]), event="window-input-anr",
                                   surface=SIGNALS.get(event[3], "unclassified"), timeoutMs=int(event[4])))
        elif mode == "native":
            event = NATIVE.match(raw)
            if event:
                msg = event[4].lower()
                category = next((label for label, pattern in (
                    ("unsupported", r"unsupported|not supported|incompatible"),
                    ("initialization", r"initiali[sz]"),
                    ("load-failure", r"failed|cannot load|error"),
                ) if re.search(pattern, msg)), "other")
                result.append(dict(time=event[1], pid=int(event[2]), event="native-bridge", category=category))
    return list(result)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("mode", choices=("events", "windows", "dropbox", "exits", "input", "native"))
    args = parser.parse_args()
    json.dump(filter_evidence(args.mode, sys.stdin), sys.stdout, indent=2)
    print()
