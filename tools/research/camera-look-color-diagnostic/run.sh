#!/usr/bin/env bash
set -euo pipefail
serial="${ANDROID_SERIAL:-emulator-5554}"
[[ "$serial" =~ ^emulator-[0-9]+$ ]]
[[ "$(adb -s "$serial" shell getprop ro.kernel.qemu | tr -d '\r')" == "1" ]]
adb -s "$serial" install -t "$RUNNER_TEMP/look-proof/look-proof.apk"
adb -s "$serial" logcat -c
adb -s "$serial" shell am instrument -w org.argentroom.camera.lookproof/.ProofInstrumentation | tee gpu-evidence/instrumentation.txt
adb -s "$serial" logcat -d -v threadtime > gpu-evidence/logcat.txt
grep -Fq 'ARGENTROOM_GPU_LOOK_DIAGNOSTIC_PASS supportedCases=6 wideSourceDiagnostics=3' gpu-evidence/instrumentation.txt
! grep -Fq 'ARGENTROOM_GPU_LOOK_FAIL' gpu-evidence/instrumentation.txt
