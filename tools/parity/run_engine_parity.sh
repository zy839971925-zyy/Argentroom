#!/usr/bin/env bash
# A single stage-parity table for local checks, CI and release.
# Usage: [JOBS=4] bash tools/parity/run_engine_parity.sh [build_dir]
# The default leg uses -O2. For the shipping leg:
#   SPK_PARITY_EXTRA_FLAGS="-O3 -ffast-math -fno-finite-math-only" \
#     bash tools/parity/run_engine_parity.sh
# Extra optimization flags come last. Objects are shared only WITHIN a fresh
# invocation, never across flag legs or different checkouts.
set -euo pipefail
shopt -s nullglob

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
CPP="$ROOT/engine/spektra-core/src/main/cpp"
ASSET="$ROOT/engine/spektra-core/src/main/assets/spektra"
G="$ROOT/tools/parity/goldens"
LUT="$ASSET/luts/spectral_upsampling/irradiance_xy_tc.npy"
OUT="${1:-${TMPDIR:-/tmp}/spk-parity}"
JOBS="${JOBS:-$(nproc 2>/dev/null || sysctl -n hw.ncpu)}"
if [[ ! $JOBS =~ ^[1-9][0-9]*$ ]]; then
  echo "engine-parity: JOBS must be a positive integer" >&2
  exit 2
fi

mkdir -p "$OUT"
# Resolve to an absolute path BEFORE the cd below. A relative build_dir (as
# release.yml passes) would otherwise be created here, under the caller's cwd,
# and then re-resolved against $CPP after the cd -- so every compile's -o and
# its .build log would land in a directory that does not exist. The default is
# absolute, which is why a plain local run never hit this.
OUT="$(cd "$OUT" && pwd)"
cd "$CPP"
SRC=(spektra.cpp gpu/*.cpp kernels/*.cpp io/*.cpp model/*.cpp profiles/*.cpp runtime/*.cpp runtime/stages/*.cpp)
DEF=(-DSPK_TEST_DIR="\"$CPP/tests\"")

# Optional extra compile flags + sources, so an OPT-IN build variant can be gated
# against the SAME table CI runs rather than a hand-picked subset. The default is
# empty, so a plain invocation is byte-for-byte the CI build.
#
#   SPK_PARITY_EXTRA_FLAGS="-DSPK_ENABLE_HIGHWAY -I/path/to/highway ..." \
#   SPK_PARITY_EXTRA_SRC="/path/to/highway/hwy/*.cc" \
#     bash tools/parity/run_engine_parity.sh
#
read -r -a EXTRA_FLAGS <<< "${SPK_PARITY_EXTRA_FLAGS:-}"
read -r -a EXTRA_SRC <<< "${SPK_PARITY_EXTRA_SRC:-}"

# The source of truth for the (test, argv) table. CI calls this script directly.
TESTS=(
  "test_simulate_e2e|$ASSET|$G/scan_portra|tests/scan_portra_input_rgb.f64|$G"
  "test_filming|$ASSET/profiles/kodak_portra_400.json|$G/scan_portra|$LUT|tests/scan_portra_input_rgb.f64"
  "test_spatial|$ASSET/profiles/kodak_portra_400.json|$G/scan_portra_spatial|$LUT|tests/scan_portra_input_rgb.f64"
  "test_crop_resize|$ASSET|$G/scan_portra_crop|tests/scan_portra_input_rgb.f64"
  "test_downscale|$ASSET|$G/scan_portra_downscale|tests/scan_portra_input_rgb.f64"
  "test_autoexposure|$ASSET|$G/scan_portra_autoexp|tests/scan_portra_input_rgb.f64|$G"
  "test_small_preview_aa|$ASSET|$G/small_preview_aa|tests/small_preview_aa_input_rgb.f64|$G"
  "test_diffusion|$G"
  "test_diffusion_e2e|$ASSET|$G/scan_diffusion|tests/scan_portra_input_rgb.f64|$G"
  "test_fft_convolve"
  "test_spectral_blur_e2e|$ASSET|$G/scan_spectral_blur|tests/scan_portra_input_rgb.f64|$G"
  "test_hanatos_surface_e2e|$ASSET|$G/scan_portra_surface|tests/scan_portra_input_rgb.f64|$G"
  "test_camera_uvir_e2e|$ASSET|$G/scan_portra_uvir|tests/scan_portra_input_rgb.f64|$G"
  "test_preflash_e2e|$ASSET|$G/print_portra_preflash|tests/scan_portra_input_rgb.f64|$G"
  "test_print_evcomp_e2e|$ASSET|$G/print_portra_evcomp|tests/scan_portra_input_rgb.f64|$G"
  "test_print_curves_morph|$ASSET|$G/print_curves_morph|$G"
  "test_scanner_bwcorr_e2e|$ASSET|$G/print_portra_bwcorr|tests/scan_portra_input_rgb.f64|$G"
  "test_provia_couplers_e2e|$ASSET|$G/scan_provia_couplers|tests/scan_portra_input_rgb.f64"
  "test_np_interp|tests/np_interp_cases.bin"
  "test_gamut_out_aces|tests/gamut_aces_cases.bin"
  "test_gamut_out_oklch|tests/gamut_oklch_cases.bin"
  "test_gamut_out_oklrab|tests/gamut_oklrab_cases.bin"
  "test_gamut_out_jzazbz|tests/gamut_jzazbz_cases.bin"
  "test_gamut_out_cam16ucs|tests/gamut_cam16ucs_cases.bin"
  "test_gamut_in_xy|tests/gamut_in_cases.bin"
  "test_lut_accel|$G"
  "test_lut_cache_e2e|$ASSET|tests/scan_portra_input_rgb.f64"
  "test_scanner_lut_e2e|$ASSET|$G/scan_portra|tests/scan_portra_input_rgb.f64"
  "test_enlarger_lut_e2e|$ASSET|$G/print_portra|tests/scan_portra_input_rgb.f64"
  "test_output_spaces|$ASSET/profiles/kodak_portra_400.json|$G/scan_portra|$CPP/tests"
  "test_lensblur|$ASSET/profiles/kodak_portra_400.json|$G/scan_portra_lensblur|$LUT|tests/scan_portra_input_rgb.f64"
  "test_parallel|$ASSET|tests/scan_portra_input_rgb.f64"
  "test_tonecurve|$ASSET/profiles/kodak_portra_400.json|$G/scan_portra"
  "test_half"
  "test_pack_display"
  "test_unpack_srgb"
  "test_bake_lut|$ASSET"
  "test_params_passthrough|$ASSET|tests/scan_portra_input_rgb.f64"
  "test_highlight_boost_e2e|$ASSET|$G/scan_portra_boost|tests/scan_portra_input_rgb.f64|$G"
  "test_scene_latitude_e2e|$ASSET|$G/scan_portra|tests/scan_portra_input_rgb.f64"
  "test_date_stamp_e2e|$ASSET|$G/scan_portra|tests/scan_portra_input_rgb.f64"
  "test_contrast_mask_e2e|$ASSET|$G/scan_portra|tests/scan_portra_input_rgb.f64"
  "test_bw_print_e2e|$ASSET"
  "test_spatial_decouple_e2e|$ASSET|$G/scan_portra_lensblur_nohalation|tests/scan_portra_input_rgb.f64|$G"
  "test_print_spatial_e2e|$ASSET|$G/print_portra_spatial|tests/scan_portra_input_rgb.f64|$G"
  "test_stage_timings|$ASSET"
  "test_band_render|$ASSET"
  "test_band_partition"
  "test_band_seam_sweep|$ASSET"
  "test_fast_route|$ASSET"
  "test_fast_windows|$ASSET"
  "test_edge_fast|$ASSET"
  "test_grain|$G/scan_portra/film_density_cmy.spkvec|tests/grain_ref_density.spkvec"
  "test_grain_sublayer|$G/scan_portra/film_density_cmy.spkvec|tests/grain_sublayer_ref_density.spkvec|$ASSET/profiles/kodak_portra_400.json"
  "test_glare_sampler"
  "test_normal_generator"
  "test_binomial_shortcircuit"
)

# GNU ld wrapping simulates an available backend that declines the fused
# sampler. Other hosts still run the normal no-device and edge gates.
if [[ "$(uname -s)" == Linux ]]; then
  TESTS+=("test_grain_refusal|$ASSET")
fi

echo "engine-parity: ${#TESTS[@]} tests -> $OUT (jobs=$JOBS)"

# A new directory per invocation prevents stale objects or old executables from
# turning a failed compile into a pass. Keep build logs and run output in OUT.
OBJ=$(mktemp -d "$OUT/.engine-objects.XXXXXXXX")
trap 'rm -f -- "$OBJ"/*.o; rmdir -- "$OBJ"' EXIT
COMMON=(-std=c++17 -O2 -pthread -I. -I"$ROOT/tools/parity" "${DEF[@]}"
        ${EXTRA_FLAGS[@]+"${EXTRA_FLAGS[@]}"})
SRC+=(${EXTRA_SRC[@]+"${EXTRA_SRC[@]}"})
objects=()
fft_objects=()
hook=-DSPK_FFT_CONVOLVE_TEST_HOOKS=1
pids=()

# Bash 3.2 on macOS has no wait -n. Throttle by the running count, then check
# each child status explicitly: a bare 'wait' loses individual failures.
track() {
  pids+=("$1")
  while [ "$(jobs -rp | wc -l)" -ge "$JOBS" ]; do sleep 0.1; done
}
join_all() {
  local pid failed=0
  for pid in "${pids[@]}"; do
    wait "$pid" || failed=1
  done
  pids=()
  if [ "$failed" -ne 0 ]; then
    echo "engine-parity: BUILD FAILURES" >&2
    exit 1
  fi
}
build() {
  local log="$1" label="$2"
  shift 2
  if ! g++ "${COMMON[@]}" "$@" > "$log" 2>&1; then
    echo "$label: FAIL (build)" >&2
    sed -n '1,15p' "$log" >&2
    return 1
  fi
}

# All tests share the same engine. Only test_fft_convolve and the corresponding
# implementation TU need the hook; retain normal linking order for both.
for i in "${!SRC[@]}"; do
  src="${SRC[$i]}"
  obj="$OBJ/$i.o"
  build "$OUT/engine-$i.build" "$src" -c "$src" -o "$obj" &
  track "$!"
  objects+=("$obj")
  if [ "$src" = kernels/fft_convolve.cpp ]; then
    obj="$OBJ/fft-hook.o"
    build "$OUT/fft-hook.build" "$src (test hooks)" "$hook" -c "$src" -o "$obj" &
    track "$!"
  fi
  fft_objects+=("$obj")
done
join_all
# Measurement-only branch. Rebuild precisely the five changed units from
# v1.3.6, keep flags, runner, cancellable owner, inputs and assets identical.
if [[ "${GITHUB_ACTIONS:-}" == true && "${SPK_PARITY_EXTRA_FLAGS:-}" == -O3* ]]; then
  mkdir -p "$OBJ/base"
  cp --parents spektra.cpp kernels/gaussian.cpp model/fast_film.cpp model/fast_grain.cpp runtime/stages/filming.cpp "$OBJ/base/"
  patch --quiet -d "$OBJ/base" -p1 < "$ROOT/tools/perf_lab/baseline.patch"
  baseline=("${objects[@]}")
  for i in "${!SRC[@]}"; do
    src="${SRC[$i]}"
    if [[ -f "$OBJ/base/$src" ]]; then
      echo "Recompile v1.3.6 $src"
      build "$OUT/base-$i.build" "$src" -iquote "$(dirname "$src")" -c "$OBJ/base/$src" -o "$OBJ/base-$i.o"
      baseline[i]="$OBJ/base-$i.o"
    fi
  done
  build "$OUT/before.build" before "$ROOT/tools/perf_lab/edge_host.cpp" "${baseline[@]}" -o "$OUT/before"
  build "$OUT/after.build" after "$ROOT/tools/perf_lab/edge_host.cpp" "${objects[@]}" -o "$OUT/after"
  rm -r -- "$OBJ/base"
  export SPK_BENCH_CANCELLABLE=1
  for edge in 1 0; do
    for version in before after after before; do
      echo "8192x6144 / edge=$edge / $version"
      "$OUT/$version" "$ASSET" 8192 "$edge"
    done
  done
fi

for entry in "${TESTS[@]}"; do
  name="${entry%%|*}"
  if [ "$name" = test_grain_refusal ]; then
    build "$OUT/$name.build" "$name" "tests/$name.cpp" "${objects[@]}" \
      -Wl,--wrap=_ZN3spk3gpu9availableEv \
      -Wl,--wrap=_ZN3spk20try_gpu_grain_layersEPKfiiS1_S1_ibPKddRKNS_11GrainParamsEPfS7_ \
      -o "$OUT/$name" &
  elif [ "$name" = test_fft_convolve ]; then
    build "$OUT/$name.build" "$name" "$hook" "tests/$name.cpp" "${fft_objects[@]}" -o "$OUT/$name" &
  else
    build "$OUT/$name.build" "$name" "tests/$name.cpp" "${objects[@]}" -o "$OUT/$name" &
  fi
  track "$!"
done
join_all
fail=0
# --- run --------------------------------------------------------------------
for entry in "${TESTS[@]}"; do
  name="${entry%%|*}"
  rest="${entry#"$name"}"; rest="${rest#|}"
  args=()
  if [ -n "$rest" ]; then IFS='|' read -r -a args <<< "$rest"; fi
  rc=0
  # ${args[@]+...} keeps an EMPTY array from tripping `set -u` on bash 3.2.
  "$OUT/$name" ${args[@]+"${args[@]}"} > "$OUT/$name.out" 2>&1 || rc=$?
  if [ "$rc" -ne 0 ]; then
    echo "$name: FAIL (exit $rc)"; tail -n 12 "$OUT/$name.out"; fail=1
  elif [ ! -s "$OUT/$name.out" ]; then
    echo "$name: FAIL (no output)"; fail=1
  elif grep -qiE "FAIL" "$OUT/$name.out"; then
    echo "$name: FAIL"; grep -im 6 "FAIL" "$OUT/$name.out"; fail=1
  else
    echo "$name: ok"
    # Keep conditional toolchain-only reference skips visible in CI.
    grep -iE "^SKIP( |:)" "$OUT/$name.out" || true
  fi
done

if [ "$fail" -ne 0 ]; then echo "engine-parity: FAILED"; else echo "engine-parity: ALL OK"; fi
exit $fail
