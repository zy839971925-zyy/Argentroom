#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
# Package the test-only runner against an existing, LOCKED debug build. Never modifies Gradle
# configuration, dependency locks or application APK bytes. The paired disposable debug key
# signs only the test package, never the installed app or any Release.
set -euo pipefail
APP=com.argentroom.app
PKG="$APP.draftpreview.test"
RUNNER="$APP.DraftLiquidGlassInstrumentation"
SDK="${ANDROID_HOME:?Android SDK not configured}"
TOOLS="$SDK/build-tools/36.0.0"
PLATFORM="$SDK/platforms/android-37.0/android.jar"
KEY="${ANDROID_USER_HOME:-$HOME/.android}/debug.keystore"
# Match the repository's already-selected public debug signing fixture, if present.
if test -f debug.keystore; then KEY=debug.keystore; fi
OUT="${1:-${RUNNER_TEMP:-liquid-preview-build}/argentroom-glass-preview-test.apk}"
OUT="$(realpath -m "$OUT")"
APP_APK="app/build/outputs/apk/debug/app-debug.apk"
test -f "$APP_APK" || { echo "Build the regular Debug APK first." >&2; exit 1; }
test -r "$PLATFORM" || { echo "Pinned Android compile platform is not installed." >&2; exit 1; }
test -r "$KEY" || { echo "The ordinary Debug signing fixture was not created." >&2; exit 1; }
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
mkdir -p "$tmp/classes" "$tmp/dex" "$(dirname "$OUT")"

# Find the production debug outputs rather than assuming AGP/Kotlin's private intermediate layout.
want="com/argentroom/app/settings/AppSettings.class"
mapfile -t classfiles < <(find app/build -type f -path "*/$want" | sort -u)
(("${#classfiles[@]}" == 1)) || { printf 'Expected exactly one Debug AppSettings.class, got %d\n' "${#classfiles[@]}" >&2; exit 1; }
kotlin_classes="${classfiles[0]%/$want}"
test -f "$kotlin_classes/com/argentroom/app/silverphase/StudioDockBackdropKt.class" ||
    { echo "Missing production dock shader in Debug outputs." >&2; exit 1; }

javac --release 17 -cp "$PLATFORM:$kotlin_classes" -d "$tmp/classes" \
    app/src/draftPreviewTest/java/com/argentroom/app/*.java \
    app/src/androidTest/java/com/argentroom/app/Gallery*.java
jar cf "$tmp/classes.jar" -C "$tmp/classes" .
"$TOOLS/d8" --min-api 35 --lib "$PLATFORM" --classpath "$kotlin_classes" \
    --output "$tmp/dex" "$tmp/classes.jar"
test -s "$tmp/dex/classes.dex"

cat > "$tmp/AndroidManifest.xml" <<MANIFEST
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="$PKG">
  <uses-sdk android:minSdkVersion="35" android:targetSdkVersion="35"/>
  <application android:label="Argentroom synthetic glass preview" android:debuggable="true" />
  <instrumentation android:name="$RUNNER" android:targetPackage="$APP"/>
</manifest>
MANIFEST
"$TOOLS/aapt2" link -I "$PLATFORM" --manifest "$tmp/AndroidManifest.xml" -o "$tmp/raw.apk"
zip -qj "$tmp/raw.apk" "$tmp/dex/classes.dex"
"$TOOLS/zipalign" -f 4 "$tmp/raw.apk" "$tmp/aligned.apk"
"$TOOLS/apksigner" sign --ks "$KEY" --ks-key-alias androiddebugkey \
    --ks-pass pass:android --key-pass pass:android --out "$OUT" "$tmp/aligned.apk"
cert() { "$TOOLS/apksigner" verify --print-certs "$1" | awk '/^Signer #1 certificate SHA-256 digest:/ { print $NF }'; }
app_cert="$(cert "$APP_APK")"
test -n "$app_cert"
test "$app_cert" = "$(cert "$OUT")"
