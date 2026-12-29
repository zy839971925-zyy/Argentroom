#!/usr/bin/env bash
# Actual disposable Android emulator only. No signing or device modification.
set -euo pipefail
serial="${ANDROID_SERIAL:-emulator-5554}"
[[ "$serial" =~ ^emulator-[0-9]+$ ]]
[[ "$(adb -s "$serial" shell getprop ro.kernel.qemu | tr -d '\r')" == "1" ]]
mkdir -p avd-evidence
adb -s "$serial" shell wm size 720x1600
adb -s "$serial" shell wm density 280
adb -s "$serial" shell settings put global animator_duration_scale 0
adb -s "$serial" shell settings put global window_animation_scale 0
adb -s "$serial" shell settings put global transition_animation_scale 0
adb -s "$serial" logcat -c
adb -s "$serial" logcat -v threadtime >avd-evidence/live-logcat.txt 2>&1 &
logpid=$!
trap 'kill "$logpid" 2>/dev/null || true; wait "$logpid" 2>/dev/null || true' EXIT
adb -s "$serial" install -t apk/app-debug.apk
python3 tools/research/camera_unknown_sdr_avd.py --serial "$serial" --out avd-evidence
