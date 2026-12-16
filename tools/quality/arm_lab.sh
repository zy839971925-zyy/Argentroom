#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
# Exercise the numerical code as AArch64 machine instructions, not a phone
# or a graphics driver. No system image, installation or downloads.
set -euo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
: "${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME to an installed NDK}"
host="${NDK_HOST_TAG:-linux-x86_64}"
compiler="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/$host/bin/aarch64-linux-android24-clang++"
qemu="${QEMU_AARCH64:-qemu-aarch64}"
case_set="${2:-all}"
if [[ $# -lt 1 || $# -gt 2 || ! "$case_set" =~ ^(halo|gamut|all)$ ]]; then
  echo "Usage: bash tools/quality/arm_lab.sh NEW_OUTPUT_DIRECTORY [halo|gamut|all]" >&2
  exit 2
fi
mkdir "$1"
out="$(cd "$1" && pwd)"
"$compiler" --version | head -n1
"$qemu" --version | head -n1
cpp="$root/engine/spektra-core/src/main/cpp"
flags=(-std=c++17 -pthread -I"$cpp" -I"$root/tools/parity" -O3 -ffast-math -fno-finite-math-only
       -ffunction-sections -fdata-sections)
if [[ "$case_set" != gamut ]]; then
  "$compiler" "${flags[@]}" -static -Wl,--gc-sections -DSPK_HALO_FEEDBACK_ONLY=1 -o "$out/halo" \
    "$cpp/tests/test_edge_fast.cpp" "$cpp"/kernels/{gaussian,gaussian_hwy,parallel}.cpp
  for workers in 1 2; do
    echo "Back reflection: $workers requested workers"
    SPK_NUM_THREADS=$workers "$qemu" -cpu cortex-a76 "$out/halo"
  done
  echo "AArch64 back reflection: OK (QEMU user mode; no device or GPU claims)"
fi
[[ "$case_set" != halo ]] || exit 0
objects=()
for unit in kernels/parallel kernels/spectral_upsampling io/npy_lut model/gamut_compression model/spectral; do
  obj="$out/${unit##*/}.o"
  "$compiler" "${flags[@]}" -c "$cpp/$unit.cpp" -o "$obj"
  objects+=("$obj")
done
for mode in in_xy out_oklch out_cam16ucs; do
  test="test_gamut_$mode"
  bin="$out/$test"
  fixture="${mode%_xy}"
  fixture="${fixture#out_}"
  "$compiler" "${flags[@]}" -static -Wl,--gc-sections "$cpp/tests/$test.cpp" "${objects[@]}" -o "$bin"
  SPK_NUM_THREADS=2 "$qemu" -cpu cortex-a76 "$bin" "$cpp/tests/gamut_${fixture}_cases.bin"
done
echo "AArch64 input + scanner fixtures: OK (QEMU user mode; no device or GPU claims)"
