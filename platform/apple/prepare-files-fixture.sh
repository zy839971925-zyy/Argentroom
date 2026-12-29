#!/bin/bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Test-only independent Files provider. Never bundled/shipped in Argentroom.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
DEVICE="${1:?pass an already booted simulator UDID}"
MODE="${2:-}"
FIXTURE="$ROOT/ArgentroomTests/Fixtures/sony_a7iii.arw"
# The Android document round trip selects only its pinned .argentroom file.
# The two-source Files tests continue to require the exact separate Sony ARW.
if [[ "$MODE" != "--android-project-only" ]]; then
    test -f "$FIXTURE"
    echo "250784580ea527442c09004417bb0eead484f2bf3ee8f9121a776ac65bb50d0f  $FIXTURE" | shasum -a 256 -c
fi
BUNDLE="$ROOT/build/ArgentroomFixture.app"
mkdir -p "$BUNDLE"
cat > "$ROOT/build/FixtureHost.swift" <<'SWIFT'
import SwiftUI
@main struct FixtureHost:App {
    var body:some Scene { WindowGroup { Text("Independent test negatives").padding() } }
}
SWIFT
SDK="$(xcrun --sdk iphonesimulator --show-sdk-path)"
# The native Apple workflow uses an arm64 macOS runner and simulator.
ARCH="$(uname -m)"
case "$ARCH" in arm64|x86_64) ;; *) exit 2 ;; esac
xcrun --sdk iphonesimulator swiftc -parse-as-library -sdk "$SDK"     -target "$ARCH-apple-ios17.0-simulator" -o "$BUNDLE/FixtureHost" "$ROOT/build/FixtureHost.swift"
python3 - "$BUNDLE/Info.plist" <<'PLIST'
import plistlib,sys
with open(sys.argv[1],'wb') as f:
    plistlib.dump({
        'CFBundleIdentifier':'com.argentroom.fixture',
        'CFBundleName':'Argentroom Test Negatives',
        'CFBundleDisplayName':'Argentroom Test Negatives',
        'CFBundleExecutable':'FixtureHost',
        'CFBundlePackageType':'APPL',
        'CFBundleVersion':'1',
        'CFBundleShortVersionString':'1.0',
        'CFBundleSupportedPlatforms':['iPhoneSimulator'],
        'MinimumOSVersion':'17.0',
        'LSRequiresIPhoneOS':True,
        'UIDeviceFamily':[1,2],
        'UIFileSharingEnabled':True,
        'LSSupportsOpeningDocumentsInPlace':True,
        'UILaunchScreen':{},
    },f)
PLIST
# Only an ad-hoc local simulator seal, no user identity or distribution key.
codesign --force --sign - "$BUNDLE"
xcrun simctl install "$DEVICE" "$BUNDLE"
xcrun simctl launch "$DEVICE" com.argentroom.fixture
DATA="$(xcrun simctl get_app_container "$DEVICE" com.argentroom.fixture data)"
mkdir -p "$DATA/Documents"
if [[ "$MODE" != "--android-project-only" ]]; then
    cp "$FIXTURE" "$DATA/Documents/Argentroom-Test-Sony-A7III.ARW"
    echo "250784580ea527442c09004417bb0eead484f2bf3ee8f9121a776ac65bb50d0f  $DATA/Documents/Argentroom-Test-Sony-A7III.ARW" | shasum -a 256 -c
fi
PROJECT="$ROOT/ArgentroomTests/Fixtures/android-standard-materials.argentroom"
if [[ "$MODE" == "--require-android-project" || "$MODE" == "--android-project-only" || -f "$PROJECT" ]]; then
    test -f "$PROJECT"
    echo "b127ea35d3cf135cb046c83688b69d9627f9fe1b047963ac16de789f4abf08c6  $PROJECT" | shasum -a 256 -c
    cp "$PROJECT" "$DATA/Documents/Argentroom-Test-Android-Project.argentroom"
    echo "b127ea35d3cf135cb046c83688b69d9627f9fe1b047963ac16de789f4abf08c6  $DATA/Documents/Argentroom-Test-Android-Project.argentroom" | shasum -a 256 -c
fi
xcrun simctl terminate "$DEVICE" com.argentroom.fixture || true
echo "Verified selected exact CC0 test document(s) in independent simulator Files container (not production app)."
