#!/usr/bin/env bash
# Native static XCFramework, one shared renderer and the exact pinned RAW decoder.
# No credentials or provisioning; do not confuse this with a signed distributable.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
APPLE="$ROOT/platform/apple"
OUT="$APPLE/build"
mkdir -p "$OUT"
command -v cmake
command -v ninja
# Simulator-only engineering checks need neither an iphoneos static slice
# nor a device package. The default remains the full two-slice build.
sdks=(iphonesimulator iphoneos)
if [[ "${1:-}" == "--simulator-only" && "$#" == 1 ]]; then
  sdks=(iphonesimulator)
elif [[ "$#" != 0 ]]; then
  echo "usage: $0 [--simulator-only]" >&2; exit 2
fi
create=(-create-xcframework)
for sdk in "${sdks[@]}"; do
  build="$OUT/native-$sdk"
  cmake -S "$ROOT/platform/common" -B "$build" -G Ninja \
    -DCMAKE_SYSTEM_NAME=iOS -DCMAKE_OSX_SYSROOT="$(xcrun --sdk "$sdk" --show-sdk-path)" \
    -DCMAKE_OSX_ARCHITECTURES=arm64 -DCMAKE_SYSTEM_PROCESSOR=arm64 \
    -DCMAKE_OSX_DEPLOYMENT_TARGET=17.0 -DCMAKE_BUILD_TYPE=Release -DAR_ENABLE_RAW=ON -DAR_BUILD_TESTS=OFF
  cmake --build "$build" --parallel 4
  xcrun libtool -static -o "$build/libArgentroomNative.a" \
    "$build/libargentroom_portable.a" "$build/libar_libraw.a" \
    "$build/sfraw-libjpeg-turbo/install/lib/libjpeg.a"
  xcrun lipo -info "$build/libArgentroomNative.a"
  create+=(-library "$build/libArgentroomNative.a" -headers "$ROOT/platform/common/include")
done
rm -rf "$OUT/ArgentroomNative.xcframework"
xcodebuild "${create[@]}" -output "$OUT/ArgentroomNative.xcframework"
