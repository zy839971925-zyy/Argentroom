#!/usr/bin/env bash
set -euo pipefail
mkdir -p avd-evidence
# Preserve the real failure before the hosted emulator is destroyed.
trap 'rc=$?; adb logcat -d -v threadtime > avd-evidence/logcat.txt || true; exit "$rc"' EXIT
adb shell getenforce | tr -d '\r' | tee avd-evidence/selinux.txt
grep -Fx Enforcing avd-evidence/selinux.txt
adb install -t apk/app-debug.apk
adb shell pm list instrumentation | tee avd-evidence/instrumentation.txt
runner=$(sed -n 's/^instrumentation:\([^ ]*NightPortablePrivateStorageInstrumentation\) .*/\1/p' avd-evidence/instrumentation.txt | tr -d '\r')
test -n "$runner"
adb shell 'run-as com.argentroom.app mkdir -p files/shared-sources'
adb shell -T 'run-as com.argentroom.app sh -c "cat > files/shared-sources/cc0-camera-fixture.dng"' < apk/cc0-camera-fixture.dng
adb shell 'run-as com.argentroom.app sha256sum files/shared-sources/cc0-camera-fixture.dng' | tee avd-evidence/input-sha256.txt
grep -q '^50bc64ee8cfbbfb6c0531e29ab428ff985506a16fe2d1d2e74656f21b54505f6' avd-evidence/input-sha256.txt
adb shell am instrument -w -r -e night_private_restore_phase seed "$runner" | tee avd-evidence/seed.txt
grep -q 'NIGHT_PORTABLE_SEED: PASS' avd-evidence/seed.txt
adb shell am force-stop com.argentroom.app
# This separate incarnation intentionally kills itself after exact same-inode
# original rename and sync but before any working edit or finally cleanup.
# A success would be a failure here. Recovery must find the predicted exact URI.
set +e
adb shell am instrument -w -r -e night_private_restore_phase kill "$runner" | tee avd-evidence/kill.txt
set -e
! grep -q 'INSTRUMENTATION_CODE: -1' avd-evidence/kill.txt
grep -Ei 'Process crashed|Process died|Instrumentation force stopped|INSTRUMENTATION_FAILED' avd-evidence/kill.txt
adb shell am force-stop com.argentroom.app
adb shell am instrument -w -r -e night_private_restore_phase recover "$runner" | tee avd-evidence/recover.txt
grep -q 'NIGHT_PORTABLE_RECOVER: PASS' avd-evidence/recover.txt
adb shell 'run-as com.argentroom.app sha256sum files/camera/Argentroom_20260102_030405_006_30003.dng' | tee avd-evidence/recovered-kill-sha256.txt
grep -q '^50bc64ee8cfbbfb6c0531e29ab428ff985506a16fe2d1d2e74656f21b54505f6' avd-evidence/recovered-kill-sha256.txt
