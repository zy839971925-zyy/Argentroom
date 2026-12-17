# Crop windows: meter once, expose once

Turning a 3:2 landscape into a wide print should not restart the film simulation
for every overlapping strip. A crop that retains **all columns** can borrow a
contiguous span of source rows without copying or padding an RGB frame. The
existing shared exposure path already knows how to reuse this work. The
original source still feeds auto exposure; the crop determines the maximum for
the headroom pass. The long-edge film pitch and the original band indices for
DIR, grain and glare do not move.

This is a Fast negative-to-print optimization, **not** a new colour model or
a general crop resampler. The band plan must describe a rectangular slice that
fits in the source and needs no resampling or invented borders. For an
off-axis cut the first pass now steps over unused RGB columns at each row
boundary. It still writes contiguous exposure rows in the existing private
frame. The following passes borrow those rows, not another copy of the RGB
crop. A failed pre-pass clears the slice and uses the normal bounded strip
copies, just like the low-budget path. Keep the [existing memory and feature gates](PERF_EDGE_EXPORT.md#contract-and-fallback-limits).
A low whole-frame limit, an active physical gate plus crop, a
date stamp, incompatible optical processing or a live clean Vulkan film path
stays on the previous route. Nothing disables a requested effect to save time.

## Full-width 16:9 photograph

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

## Off-centre 4:3 photograph

**整张原图测光，选区内计算光晕。** 同一张 Oia 原片，保留 4800 × 3600，
从左上角的 (762, 37) 像素开始。只移动或缩小取景框，不把照片先缩小再放大。
下面记录的是共享 Linux 主机上的原生处理时间，不是手机从点击导出到落盘的时间。

Start from the 16:9-capable version above. Use the same Oia source, recipe,
four bands, two CPU workers, and independent A–B–B–A processes. In each
process run a first pass, then a warm pass. Request Fast Noise GPU export;
the Linux CPU build submitted no GPU commands. The 5856 × 3909 input is
metered before the crop. Its centre (0.54, 0.47) selects 4800 × 3600 input
and output pixels. The row gap is 1056 RGB pixels. No downscale.

| Native processing, mean of two per cell | Existing bands | Shared rectangular window |
|---|---:|---:|
| Cold elapsed | 23.368 s | 13.194 s |
| Warm elapsed | 22.650 s | 10.841 s |
| Cold process CPU | 28.295 s | 17.415 s |
| Warm process CPU | 27.163 s | 14.164 s |
| Cold peak RSS | 1029.956 MiB | 756.765 MiB |
| Warm peak RSS | 1029.992 MiB | 756.789 MiB |

The first-pass elapsed pairs were 19.052 and 27.684 s before, 14.548 and
11.841 s after. Do not treat these noisy numbers as a device guarantee.
As in the 16:9 run, the first and second passes repeat within each build;
across builds the results are **not byte-identical**. Of 17,280,000 pixels,
4,935,166 differ in float RGB. Maximum absolute channel error < 0.00002071;
maximum ΔE00 < 0.00251. Quantizing encoded sRGB with round-half-up changes
521 pixels by at most one code before any compression.

| Float-RGB stream | SHA-256 |
|---|---|
| Existing bands | `a56634ed9a4c6171b440a81ec2f97f6bae5aa6695265b92b97bb05e3ee25728e` |
| Shared rectangular window | `b058fa71fe57b0b799b6f70d650652be4170c88b0f0ae3381ffd472a94a86f6a` |

Control checks agreed byte-for-byte on Oia with **no** crop at
1464 × 977 (Exact clean and Fast grain) and at 2928 × 1647 with the 16:9
crop (Fast grain). The active 5856 × 3294 shared-row control also
retained the original float checksum in the table above.

## Refusal and backend checks

The [native edge test](../engine/spektra-core/src/main/cpp/tests/test_edge_fast.cpp)
also crops a 576 × 768 portrait, with a strong light above the window and
fine structure along the sides. A 576-square crop at y = 0.4375 kept five
bands. Comparing high budget to a forced low-budget retry, largest channel
differences were 0.00000641 without grain and 0.00000796 with grain.
During this first, full-width-only revision a 552-pixel cut stayed on the old path. An instrumented
Mesa software Vulkan build requested GPU export on the square: clean runs
submitted 48 times in each budget and revision, did **not** engage shared
exposure and were bit-identical. With Fast grain the existing compact path
submitted zero times on both builds; only this CPU path with a sufficient
budget started sharing. The forced fallback stayed bit-identical. This is
not native ARM GPU evidence.

The subsequent rectangular check used two additional **odd** widths:
539 × 575 with the bright stripe outside the crop, and 551 × 575 ending at
the last pixel of the source. The latter includes grain and scene latitude.
All source samples survived unchanged. Both passed the five-band sharing and
forced low-budget checks. Largest channel difference from low budget:
< 0.00000263 and < 0.00000248 respectively. The independent Mesa software
Vulkan check on the bottom-right crop requested Fast Noise, without scene
latitude. Each clean run made 48 submissions with no sharing; low-budget
grain also did not share. All three were unchanged byte-for-byte. Only the
sufficient-budget grain route started sharing; both revisions submitted zero
GPU jobs on that route. The maximum difference was < 0.00000284. No hardware
GPU or Android performance result is inferred.

## Repeat from the repository root

Use a trusted local checkout of the predecessor as `before`, and a *fresh*
output directory. Use the **current** photo harness on both source trees.
Only the two known reference JPEGs are accepted by the decoder; this study
specifically requires the unmodified Oia original. The comparison
needs two temporary float-RGB rasters (231,475,968 bytes each for 16:9,
207,360,000 bytes each for 4:3) and Python's NumPy, Pillow and
colour-science as in [the other profile tests](FILM_LAB_VALIDATION.md).
The command below is Bash on Linux, not a release command.

```bash
set -eu
crop="rows-16x9"
before="3b08d740e38f104ae11f099b6584637624dca7ee"
# For the additional off-axis case, replace BOTH of those lines with:
# crop="rect-4x3"
# before="5400ab338bf4628339a4a2d2a4304f454169fbec"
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
  --before "$work/before" --after "$work/after" --crop "$crop"
git worktree remove "$work/previous"
```

Inspect `results/result.json` for raw traces, order, cold/warm timings, image
digests and across-image differences. The script checks the two different
paths actually engaged; it does not approve a performance result based on
one noisy timestamp. Hashes may differ with a different decoder, platform
or compiler. Repeat on the target phone, noting its selected **and actual**
backend, maximum edge, crop, thermal state and click-to-file elapsed time.
