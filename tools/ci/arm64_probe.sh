#!/usr/bin/env bash
# Dedicated disposable CI guest only. Never sign, tag, publish or uninstall on a physical device.
set -euo pipefail
test "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" = 1
mkdir -p build/probe
exec > >(tee build/probe/receipt.txt) 2>&1
guest="$(adb shell getprop ro.product.cpu.abilist | tr -d '\r')"
bridge="$(adb shell getprop ro.dalvik.vm.native.bridge | tr -d '\r')"
printf 'guest=%s\nnative_bridge=%s\n' "$guest" "$bridge"
[[ ",$guest," == *,arm64-v8a,* ]]
app=com.argentroom.app
prior=build/upgrade/previous.apk
testapp=app/build/outputs/apk/optimized/app-optimized.apk
engine=engine/spektra-core/build/outputs/apk/androidTest/debug/spektra-core-debug-androidTest.apk
verify_start() {
  local code="$1"
  adb shell dumpsys package "$app" | tr -d '\r' > "build/probe/installed-$code.txt"
  grep -Eq "^[[:space:]]*versionCode=${code}([[:space:]]|$)" "build/probe/installed-$code.txt"
  grep -Eq '^[[:space:]]*primaryCpuAbi=arm64-v8a[[:space:]]*$' "build/probe/installed-$code.txt"
  adb shell am start -W -n "$app/.MainActivity" | tee "build/probe/launch-$code.txt"
  grep -Fq 'Status: ok' "build/probe/launch-$code.txt"
  sleep 5
  adb shell pidof "$app"
}
adb install --no-streaming --abi arm64-v8a "$prior"
verify_start 32
# Different keys by design. This is NOT an in-place signed update test.
adb uninstall "$app"
adb install --no-streaming --abi arm64-v8a "$testapp"
verify_start 33
# Independent native-library boundary workload runs actual ARM64 JNI code.
adb install --no-streaming --abi arm64-v8a "$engine"
adb shell am instrument -w -r com.argentroom.engine.test/com.argentroom.engine.EngineBoundaryInstrumentation | tee build/probe/jni.txt
grep -Fq 'ENGINE_BOUNDARY_INSTRUMENTATION: PASS' build/probe/jni.txt
grep -Fx 'INSTRUMENTATION_CODE: -1' build/probe/jni.txt
if grep -Fq 'ENGINE_BOUNDARY_INSTRUMENTATION: FAIL' build/probe/jni.txt; then exit 1; fi
echo 'PASS: ARM64 eligibility, both separate installs and actual native-engine boundary; production update remains untested.'
