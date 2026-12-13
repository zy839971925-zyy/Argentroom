#!/usr/bin/env bash
# Linux host only. Build both checkouts with one driver, then interleave
# separate cold processes. Run on an otherwise idle machine.
# Usage: bash tools/perf_lab/edge_host.sh OLD_ROOT NEW_ROOT FRESH_OUTPUT_DIR
# REPEAT=0 builds just the replay binaries for edge_quality.py.
set -euo pipefail
if (( $# != 3 )); then
  echo "usage: $0 OLD_ROOT NEW_ROOT FRESH_OUTPUT_DIR" >&2
  exit 2
fi
here=$(cd "$(dirname "$0")" && pwd)
old=$(cd "$1" && pwd)
new=$(cd "$2" && pwd)
mkdir "$3"
out=$(cd "$3" && pwd)
export SPK_NUM_THREADS=${SPK_NUM_THREADS:-4} LC_ALL=C
export CXX=${CXX:-g++} HOST_FLAGS=${HOST_FLAGS:-}
export ENGINE_FLAGS=${ENGINE_FLAGS:-"-O3 -ffast-math -fno-finite-math-only -DNDEBUG"}
read -r -a host <<<"$HOST_FLAGS"
exec > >(tee "$out/samples.log")
echo "compiler=$("$CXX" --version | head -1) flags=$HOST_FLAGS $ENGINE_FLAGS"
echo "threads=$SPK_NUM_THREADS cpu=$(uname -m) logical=$(nproc --all) Linux CPU; no Vulkan"
awk -F ': ' '/^model name/ { print "model=" $2; exit }' /proc/cpuinfo
echo "camera_seed=1 frame_seed=1 default grain/glare seeds; fresh process per sample"
for leg in before after; do
  root=$old
  if [[ $leg == after ]]; then root=$new; fi
  revision='source archive'
  if [[ -e "$root/.git" ]]; then
    revision=$(git -C "$root" rev-parse HEAD)
    git -C "$root" diff --quiet HEAD -- engine/spektra-core/src/main/cpp || revision+=" (modified)"
  fi
  echo "$leg: $revision"
  cd "$root/engine/spektra-core/src/main/cpp"
  export build="$out/$leg-objects"
  mkdir "$build"
  printf '%s\0' spektra.cpp gpu/*.cpp kernels/*.cpp io/*.cpp model/*.cpp profiles/*.cpp \
    runtime/*.cpp runtime/stages/*.cpp | xargs -0 -P "${JOBS:-4}" -n1 bash -ec '
      read -r -a flags <<< "$HOST_FLAGS $ENGINE_FLAGS"
      "$CXX" -std=c++17 "${flags[@]}" -pthread -I. \
          -c "$1" -o "$build/${1//\//_}.o"' _
  "$CXX" "${host[@]}" -std=c++17 -O3 -pthread -I. "$here/edge_host.cpp" "$build"/*.o -o "$out/$leg"
  (cd "$out" && sha256sum "$leg")
done
# Hold the profiles and LUTs fixed across both binaries.
assets="$new/engine/spektra-core/src/main/assets/spektra"
for w in ${WIDTHS:-4096 6000 8192}; do
  for ((i=1; i<=${REPEAT:-3}; ++i)); do
    if (( i % 2 )); then legs="before after"; edges="1 0"
    else legs="after before"; edges="0 1"; fi
    for edge in $edges; do
      for leg in $legs; do
        printf 'pair=%s leg=%s ' "$i" "$leg"
        "$out/$leg" "$assets" "$w" "$edge"
      done
    done
  done
done
