# Full-width crops: meter once, expose once

Turning a 3:2 landscape into a wide print should not restart the film simulation
for every overlapping strip. A crop that retains **all columns** can borrow a
contiguous span of source rows without copying or padding an RGB frame. The
existing shared exposure path already knows how to reuse this work. The
original source still feeds auto exposure; the crop determines the maximum for
the headroom pass. The long-edge film pitch and the original band indices for
DIR, grain and glare do not move.

This is a Fast negative-to-print optimization, **not** a new colour model or
a general crop resampler. The band plan must describe one input window with no
lateral offset, no missing columns, no border invention and no out-of-range
rows. Keep the [existing memory and feature gates](PERF_EDGE_EXPORT.md#contract-and-fallback-limits).
A low whole-frame limit, a column crop, an active physical gate plus crop, a
date stamp, incompatible optical processing or a live clean Vulkan film path
stays on the previous route. Nothing disables a requested effect to save time.

## Matched photograph

[Joe deSousa, Oia](https://commons.wikimedia.org/wiki/File:Oia,_Santorini_%2835375544490%29.jpg),
CC0. The source is 5856 × 3909. **Process and output 5856 × 3294**, centred at
(0.50, 0.47), size (1, 9/16) in long-edge units. Both variants use 800T → 2383,
Classic, centre-weighted auto exposure, EDR, 4 EV highlight headroom, 0.6 EV
boost, Fast grain, glare and four bands. The previous engine includes the same
[scanner protection](HALATION_RIMS.md). Only sharing the exposure changes.

Shared Linux host, two CPU workers. ABBA: one fresh process per leg, first
pass then warm repeat in each process. Arithmetic means of **two observations
per cell**. Real time on a shared machine varies considerably; CPU time helps
separate that noise from repeated work. Process peak RSS is a high-water mark,
not incremental per-pass memory. Times start inside the native harness after
loading and exclude validation, file writing, compression and Android UI.

| Native processing | Before | After |
|---|---:|---:|
| Cold elapsed | 46.158 s | 28.110 s |
| Warm elapsed | 51.348 s | 24.722 s |
| Cold process CPU | 32.099 s | 17.739 s |
| Warm process CPU | 33.084 s | 16.388 s |
| Cold peak RSS | 981.127 MiB | 826.178 MiB |
| Warm peak RSS | 981.139 MiB | 836.890 MiB |

Both orderings reproduced their respective raw output hashes. Over all
19,289,664 output pixels, 6,439,370 differ in float RGB. The largest component
difference is 0.00001087 and the largest CIEDE2000 difference is 0.00221
(rounded upward). Quantizing sRGB to 8 bits before compression changes
655 pixels by **at most one code**. These are not byte-identical results,
a phone benchmark, or a claim for arbitrary crops.

| Linux host raster | SHA-256 (native float32 sRGB, RGB interleaved) |
|---|---|
| Before | `7f0657aa4edc0234dbe133109f7155f1b3b56ee26b8c9b9b042ca3ff362cb1db` |
| After | `0cda7021b4fb471a0fc211e3545aefb594c95e6ce7bdce438124a0062caa94c8` |

## Refusal and backend checks

The [native edge test](../engine/spektra-core/src/main/cpp/tests/test_edge_fast.cpp)
also crops a 576 × 768 portrait, with a strong light above the window and
fine structure along the sides. A 576-square crop at y = 0.4375 kept five
bands. Comparing high budget to a forced low-budget retry, largest channel
differences were 0.00000641 without grain and 0.00000796 with grain.
A narrower 552-pixel window does not share the frame. An instrumented
Mesa software Vulkan build requested GPU export on the square: clean runs
submitted 48 times in each budget and revision, did **not** engage shared
exposure and were bit-identical. With Fast grain the existing compact path
submitted zero times on both builds; only this CPU path with a sufficient
budget started sharing. The forced fallback stayed bit-identical. This is
not native ARM GPU evidence.

## Repeat from the repository root

Use a trusted local checkout of the predecessor as `before`, and a *fresh*
output directory. Use the **current** photo harness on both source trees.
Only the two known reference JPEGs are accepted by the decoder; this study
specifically requires the unmodified Oia original. The optional comparison
needs two temporary 231,475,968-byte rasters and Python's NumPy, Pillow and
colour-science as in [the other profile tests](FILM_LAB_VALIDATION.md).
The command below is Bash on Linux, not a release command.

```bash
set -eu
before="3b08d740e38f104ae11f099b6584637624dca7ee"
work="$(mktemp -d)"
git worktree add --detach "$work/previous" "$before"
export OPENBLAS_NUM_THREADS=1 OMP_NUM_THREADS=1 PYTHONDONTWRITEBYTECODE=1
for leg in before after; do
  root="$PWD"
  if [ "$leg" = before ]; then root="$work/previous"; fi
  tool="$PWD/tools/quality"
  (
    cd "$root/engine/spektra-core/src/main/cpp"
    "${CXX:-c++}" -std=c++17 -pthread -O3 -ffast-math -fno-finite-math-only \
      -I. -I"$root/tools/parity" "$tool/photo_pair.cpp" spektra.cpp gpu/*.cpp \
      kernels/*.cpp io/*.cpp model/*.cpp profiles/*.cpp runtime/*.cpp runtime/stages/*.cpp \
      -o "$work/$leg"
  )
done
python3 tools/quality/crop_pair.py "$work/results" --photo /path/to/Oia.jpg \
  --before "$work/before" --after "$work/after"
git worktree remove "$work/previous"
```

Inspect `results/result.json` for raw traces, order, cold/warm timings, image
digests and across-image differences. The script checks the two different
paths actually engaged; it does not approve a performance result based on
one noisy timestamp. Hashes may differ with a different decoder, platform
or compiler. Repeat on the target phone, noting its selected **and actual**
backend, maximum edge, crop, thermal state and click-to-file elapsed time.
