#!/usr/bin/env bash
# Disposable AVD only. No physical device, no signing, no build.
set -euo pipefail
serial="${ANDROID_SERIAL:-emulator-5554}"
[[ "$serial" =~ ^emulator-[0-9]+$ ]]
[[ "$(adb -s "$serial" shell getprop ro.kernel.qemu | tr -d '\r')" == "1" ]]
adb -s "$serial" shell wm size 720x1600
adb -s "$serial" shell wm density 280
adb -s "$serial" shell input keyevent KEYCODE_WAKEUP
adb -s "$serial" shell wm dismiss-keyguard
adb -s "$serial" shell settings --user 0 put secure immersive_mode_confirmations confirmed
adb -s "$serial" shell settings --user 0 get secure immersive_mode_confirmations | tr -d '\r' | grep -Fx confirmed
adb -s "$serial" shell settings put global animator_duration_scale 0
adb -s "$serial" shell settings put global window_animation_scale 0
adb -s "$serial" shell settings put global transition_animation_scale 0
run_variant(){
    local variant="$1" apk="$2" rc=0 logpid
    [[ "$(adb -s "$serial" shell getprop ro.kernel.qemu | tr -d '\r')" == "1" ]] || return 1
    mkdir -p "avd-evidence/$variant"
    adb -s "$serial" uninstall com.argentroom.app >/dev/null 2>&1 || true
    adb -s "$serial" logcat -c || return 1
    adb -s "$serial" logcat -v threadtime >"avd-evidence/$variant/live-logcat.txt" 2>&1 &
    logpid=$!
    adb -s "$serial" install -t "$apk" || rc=$?
    if [[ "$rc" == 0 ]]; then
        python3 tools/research/camera_compose_ab_avd.py --serial "$serial" --out "avd-evidence/$variant" || rc=$?
    fi
    kill "$logpid" 2>/dev/null || true
    wait "$logpid" 2>/dev/null || true
    printf '%s\n' "$rc" >"avd-evidence/$variant/result-exit-code.txt"
    return "$rc"
}
old=0; new=0
run_variant baseline baseline-apk/app-debug.apk || old=$?
run_variant candidate candidate-apk/app-debug.apk || new=$?
printf 'baseline=%s candidate=%s\n' "$old" "$new" | tee avd-evidence/ab-exit-codes.txt
[[ "$old" == 0 && "$new" == 0 ]]
