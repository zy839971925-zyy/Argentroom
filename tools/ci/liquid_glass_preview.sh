#!/usr/bin/env bash
# Synthetic-data Android 35 Gallery smoke. No signing keys or release controls.
set -euo pipefail
OUT=liquid-preview-evidence
mkdir -p "$OUT"
APP=com.argentroom.app
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r "${RUNNER_TEMP:-liquid-preview-build}/argentroom-glass-preview-test.apk"
adb shell pm grant "$APP" android.permission.READ_MEDIA_IMAGES
adb shell input keyevent 82
adb shell settings put global animator_duration_scale 1.0
adb shell settings put global transition_animation_scale 1.0
adb shell settings put system font_scale 1.0
set +e
adb shell am instrument -w -r \
  "$APP.draftpreview.test/$APP.DraftLiquidGlassInstrumentation" | tee "$OUT/android-instrumentation.txt"
STATUS=${PIPESTATUS[0]}
set -e
for sample in entry before scroll drag; do
  path="files/liquid-glass-preview/liquid-glass-gallery-$sample.png"
  if adb shell run-as "$APP" test -s "$path"; then
    adb exec-out run-as "$APP" cat "$path" > "$OUT/gallery-$sample.png"
  fi
done
adb logcat -d -t 250 -s AndroidRuntime OpenGLRenderer RenderThread LiquidGlassPreview > "$OUT/render-log.txt" || true
# The photo export is independent of the optics assertion. Run it even if
# the first task failed, after that task has cleaned up its synthetic photos.
adb shell pm revoke "$APP" android.permission.READ_MEDIA_IMAGES
EXPORT_STATUS=0
python3 tools/ci/liquid_glass_picker_probe.py --evidence "$OUT" || EXPORT_STATUS=$?
test "$STATUS" -eq 0
test "$EXPORT_STATUS" -eq 0
grep -Fq 'LIQUID_GLASS_PREVIEW: PASS' "$OUT/android-instrumentation.txt"
grep -Fxq 'INSTRUMENTATION_CODE: -1' "$OUT/android-instrumentation.txt"
for sample in before scroll drag; do test -s "$OUT/gallery-$sample.png"; done
