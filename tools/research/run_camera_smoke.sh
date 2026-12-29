#!/usr/bin/env bash
# Disposable official AVD only. Reuses the exact previously compiled test APK.
set -euo pipefail
serial="${ANDROID_SERIAL:-emulator-5554}"
[[ "$serial" =~ ^emulator-[0-9]+$ ]]
[[ "$(adb -s "$serial" shell getprop ro.kernel.qemu | tr -d '\r')" == "1" ]]
mkdir -p avd-evidence
# No Gradle daemon or full-resolution software UI buffers are held by this runner.
adb -s "$serial" shell wm size 720x1600
adb -s "$serial" shell wm density 280
# A system_server ImmersiveModeConfirmation input ANR obscured the first
# hosted run. This is disposable emulator provisioning, never product code.
adb -s "$serial" shell input keyevent KEYCODE_WAKEUP
adb -s "$serial" shell wm dismiss-keyguard
adb -s "$serial" shell settings --user 0 put secure immersive_mode_confirmations confirmed
adb -s "$serial" shell settings --user 0 get secure immersive_mode_confirmations | tr -d '\r' | grep -Fx confirmed
adb -s "$serial" shell settings put global animator_duration_scale 0
adb -s "$serial" shell settings put global window_animation_scale 0
adb -s "$serial" shell settings put global transition_animation_scale 0
adb -s "$serial" logcat -c
# Stream logcat while ADB is actually alive. Preserve it even if the emulator dies.
adb -s "$serial" logcat -v threadtime >avd-evidence/live-logcat.txt 2>&1 &
logpid=$!
trap 'kill "$logpid" 2>/dev/null || true; wait "$logpid" 2>/dev/null || true' EXIT
adb -s "$serial" install -t apk/app-debug.apk
if [[ "${ARGENTROOM_CAMERA_TEST:-}" == "current-optics" ]]; then
    python3 tools/research/current_optic_product_avd.py --serial "$serial" --out avd-evidence
else
    python3 tools/research/camera_avd_smoke.py --serial "$serial" --out avd-evidence
fi
