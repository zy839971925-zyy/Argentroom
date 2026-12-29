#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
out=${1:?supply an empty build directory}
mkdir -p "$out/classes" "$out/dex"
out=$(cd "$out" && pwd)
jar="$ANDROID_HOME/platforms/android-35/android.jar"; bt="$ANDROID_HOME/build-tools/35.0.0"
javac -source 8 -target 8 -cp "$jar" -d "$out/classes" "$here"/src/*.java
jar cf "$out/classes.jar" -C "$out/classes" .
"$bt/d8" --lib "$jar" --min-api 31 --output "$out/dex" "$out/classes.jar"
"$bt/aapt2" link -I "$jar" --manifest "$here/AndroidManifest.xml" -o "$out/unsigned.apk"
(cd "$out/dex" && zip -q "$out/unsigned.apk" classes.dex)
"$bt/zipalign" -f 4 "$out/unsigned.apk" "$out/aligned.apk"
# Ephemeral debug identity for a separate instrument-only application. No release signing env/secrets.
keytool -genkeypair -alias disposable -dname 'CN=Argentroom disposable camera probe' -keyalg RSA -keysize 2048 -validity 2 -storepass android -keypass android -keystore "$out/disposable.jks" >/dev/null
"$bt/apksigner" sign --ks "$out/disposable.jks" --ks-key-alias disposable --ks-pass pass:android --out "$out/probe.apk" "$out/aligned.apk"
