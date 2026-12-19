#!/usr/bin/env bash
# Exact-candidate device smoke for .github/workflows/release.yml.
# See tools/ci/emulator_smoke.sh for why this is a file and not inline YAML.
set -euo pipefail

mkdir -p build/device-smoke

# On any failure, retain the whole device log and process/memory state. The
# instrumentation stream alone cannot explain a provider-side death: release run
# 34841467586 attempt 2 failed with "MediaStore pending-row discovery returned no
# cursor" (ContentResolver.query returns null only when the provider's binder is
# gone) after the same query had succeeded earlier in the same process, and no
# logcat had been kept to say why MediaProvider went away. Every call is bounded:
# a wedged guest answers nothing, and 34859171425/1 sat 26 minutes in this trap
# before the job cap killed it.
retain_failure_evidence() {
  local status=$?
  if [ "$status" -ne 0 ]; then
    timeout 120 adb logcat -d -v threadtime > build/device-smoke/failure-logcat.txt 2>/dev/null || true
    timeout 60 adb shell dumpsys meminfo > build/device-smoke/failure-meminfo.txt 2>/dev/null || true
    timeout 60 adb shell dumpsys activity processes > build/device-smoke/failure-processes.txt 2>/dev/null || true
  fi
}
trap retain_failure_evidence EXIT

# Do not install over a boot-time System UI/Launcher error. ADB transport
# readiness is not foreground readiness. The gate is deliberately read-only,
# including on this disposable guest: never close or hide a system/target ANR.
serial="${ANDROID_SERIAL:?expected the Android emulator runner serial}"
python3 tools/ci/gallery_guest_readiness.py boot --serial "$serial" \
  --evidence build/device-smoke/boot-readiness.json

# Run the *shipping* ARM64 code, not a rebuilt x86 APK. An x86 guest may
# advertise ARM64 via the Android native bridge; do not infer it from the host.
guest_abis="$(adb shell getprop ro.product.cpu.abilist | tr -d '\r')"
bridge="$(adb shell getprop ro.dalvik.vm.native.bridge | tr -d '\r')"
printf 'advertised=%s\nnative_bridge=%s\n' "$guest_abis" "$bridge" > build/device-smoke/arm64-runtime.txt
if [[ ",$guest_abis," != *,arm64-v8a,* ]]; then
  echo "::error::This Android image does not advertise arm64-v8a. Do not substitute an x86 build."
  exit 1
fi
package=com.argentroom.app
device_identity() {
  local listing installed uid
  listing="$(adb shell dumpsys package "$package" | tr -d '\r')"
  installed="$(awk -F= '/^[[:space:]]*firstInstallTime=/{print $2; exit}' <<< "$listing")"
  uid="$(adb shell pm list packages -U "$package" | tr -d '\r' | awk '$1=="package:com.argentroom.app" && $2 ~ /^uid:[0-9]+$/ {print $2}')"
  [[ "$installed" =~ ^[0-9]{4}- && "$uid" =~ ^uid:[0-9]+$ ]] || return 1
  printf '%s\n%s\n' "$installed" "$uid"
}
verify_installed() {
  local code="$1" listing
  listing="$(adb shell dumpsys package "$package" | tr -d '\r')"
  grep -Eq "^[[:space:]]*versionCode=${code}([[:space:]]|$)" <<< "$listing"
  grep -Eq '^[[:space:]]*primaryCpuAbi=arm64-v8a[[:space:]]*$' <<< "$listing"
}
# The predecessor is authenticated by the workflow (digest, signer, package,
# version). A plain install on a fresh guest must succeed before the update.
adb install --no-streaming --abi arm64-v8a build/upgrade/previous.apk
verify_installed 34
adb shell am start -W -n "$package/.MainActivity" > build/device-smoke/previous-start.txt
grep -Fq 'Status: ok' build/device-smoke/previous-start.txt
python3 tools/ci/gallery_guest_readiness.py previous --serial "$serial" \
  --evidence build/device-smoke/previous-readiness.json
device_identity > build/device-smoke/previous-install-id.txt
adb install --no-streaming --abi arm64-v8a -r signed/app-release.apk
verify_installed 35
device_identity > build/device-smoke/current-install-id.txt
cmp build/device-smoke/previous-install-id.txt build/device-smoke/current-install-id.txt
adb install --no-streaming -r signed/app-release-gate-androidTest.apk
adb install --no-streaming -r candidate/engine-boundary-debug-androidTest.apk

# First save must go through the real system chooser on a pristine gallery.
# The probe does not reinstall/clear the app or grant media/installer permissions.
# It independently pulls and compares BOTH installed, officially signed APKs.
python3 tools/ci/gallery_save_probe.py \
  --apk signed/app-release.apk --gate-apk signed/app-release-gate-androidTest.apk \
  --apksigner "$ANDROID_HOME/build-tools/36.0.0/apksigner" \
  --evidence build/device-smoke/gallery-save

set +e
adb shell am instrument -w -r \
  com.argentroom.engine.test/com.argentroom.engine.EngineBoundaryInstrumentation \
  | tee build/device-smoke/engine-boundary-instrumentation.txt
ENGINE_INSTRUMENT_STATUS=${PIPESTATUS[0]}
set -e
if [ "$ENGINE_INSTRUMENT_STATUS" -ne 0 ]; then
  echo "::error::Engine boundary instrumentation transport failed"
  exit 1
fi
grep -Fq 'ENGINE_BOUNDARY_INSTRUMENTATION: PASS' \
  build/device-smoke/engine-boundary-instrumentation.txt
grep -Fx 'INSTRUMENTATION_CODE: -1' \
  build/device-smoke/engine-boundary-instrumentation.txt
if grep -Fq 'ENGINE_BOUNDARY_INSTRUMENTATION: FAIL' \
    build/device-smoke/engine-boundary-instrumentation.txt; then
  echo "::error::Engine boundary instrumentation reported failure"
  exit 1
fi
printf 'PASS\n' \
  > build/device-smoke/engine-boundary-instrumentation-api35.txt

mapfile -t INSTALLED_PATHS < <(
  adb shell pm path com.argentroom.app \
    | tr -d '\r' | sed 's/^package://'
)
mapfile -t BASE_PATHS < <(
  printf '%s\n' "${INSTALLED_PATHS[@]}" | grep '/base\.apk$'
)
if [ "${#BASE_PATHS[@]}" -ne 1 ]; then
  echo "::error::Installed package did not expose exactly one base APK"
  exit 1
fi
adb pull "${BASE_PATHS[0]}" build/device-smoke/installed-base.apk
cmp signed/app-release.apk build/device-smoke/installed-base.apk
sha256sum signed/app-release.apk \
  build/device-smoke/installed-base.apk \
  > build/device-smoke/installed-base.sha256

set +e
adb shell am instrument -w -r \
  com.argentroom.app.test/com.argentroom.app.ReleaseCandidateSmokeInstrumentation \
  | tee build/device-smoke/instrumentation.txt
INSTRUMENT_STATUS=${PIPESTATUS[0]}
set -e
if [ "$INSTRUMENT_STATUS" -ne 0 ]; then
  echo "::error::adb instrumentation transport failed"
  exit 1
fi
grep -Fq 'RELEASE_CANDIDATE_INSTRUMENTATION: PASS' \
  build/device-smoke/instrumentation.txt
grep -Fx 'INSTRUMENTATION_CODE: -1' \
  build/device-smoke/instrumentation.txt
if grep -Fq 'RELEASE_CANDIDATE_INSTRUMENTATION: FAIL' \
    build/device-smoke/instrumentation.txt; then
  echo "::error::Release-candidate instrumentation reported failure"
  exit 1
fi

# Use the same prepared guest and the exact installed signed app/gate already
# attested above. The fixture is locally generated (no package or network fetch)
# and never indexed by MediaStore. Exercise two bounded JPEG exports after the
# original gallery and instrumentation oracles, with no further UI startup.
runner="$package.test/$package.ReleaseCandidateSmokeInstrumentation"
fixture=build/device-smoke/argentroom-test-50mp.jpg
device_fixture="/sdcard/Android/data/$package/files/argentroom-test-50mp.jpg"
python3 tools/ci/sampled_sdr_fixture.py --out "$fixture" > build/device-smoke/sampled-sdr-fixture.sha256
timeout 40 adb shell am instrument -w -r -e ticket177_phase prepare "$runner" \
  | tee build/device-smoke/sampled-sdr-prepare.txt
grep -Fq 'TICKET177_PREPARE: PASS' build/device-smoke/sampled-sdr-prepare.txt
grep -Fxq 'INSTRUMENTATION_CODE: -1' build/device-smoke/sampled-sdr-prepare.txt
timeout 20 adb shell test ! -e "$device_fixture"
timeout 30 adb push "$fixture" "$device_fixture"
app_digest="$(sha256sum signed/app-release.apk | cut -d' ' -f1)"
timeout 150 adb shell am instrument -w -r -e ticket177_phase sampled-sdr \
  -e ticket177_expect_app_sha256 "$app_digest" "$runner" \
  | tee build/device-smoke/sampled-sdr-api35.txt
grep -Fq 'SAMPLED_SDR_50MP: PASS' build/device-smoke/sampled-sdr-api35.txt
grep -Fxq 'INSTRUMENTATION_CODE: -1' build/device-smoke/sampled-sdr-api35.txt

adb shell am force-stop com.argentroom.app
adb shell am start -W -S \
  -n com.argentroom.app/.MainActivity \
  | tee build/device-smoke/activity-start.txt
grep -F 'Status: ok' build/device-smoke/activity-start.txt
adb shell dumpsys activity activities \
  > build/device-smoke/dumpsys-activities.txt
grep -E 'topResumedActivity=|ResumedActivity:' \
  build/device-smoke/dumpsys-activities.txt \
  | grep -F 'com.argentroom.app/.MainActivity'
APP_PID="$(adb shell pidof -s com.argentroom.app | tr -d '\r')"
if [[ ! "$APP_PID" =~ ^[0-9]+$ ]]; then
  echo "::error::Exact candidate process is not alive after cold launch"
  exit 1
fi
adb logcat -d --pid "$APP_PID" -v threadtime \
  > build/device-smoke/app-logcat.txt
if grep -E \
    'FATAL EXCEPTION|UnsatisfiedLinkError|JNI DETECTED ERROR|SIG(SEGV|ABRT)' \
    build/device-smoke/app-logcat.txt; then
  echo "::error::Fatal Java/JNI/native failure in exact candidate"
  exit 1
fi
printf 'PASS\n' > build/device-smoke/api35-device-smoke.txt

