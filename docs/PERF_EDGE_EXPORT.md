# 800T · Fast physical-edge export / 片边导出性能与画质核验

## v1.3.7 · Fast 路线与验证范围

合适的宽分块 Fast 配方会复用曝光和光晕。内存预算不足时仍可按分块计算。部分 Fast Noise 配方会让 CPU 处理胶片阶段，以减少 GPU 往返。Exact 保留原路线。

| 测试条件 | 对照 | 优化后 |
| --- | ---: | ---: |
| Redmi K80 Ultra，512 × 384，645 片边，单核，三次中位数 | 1.399 s | 0.487 s |
| Linux，8192 × 6144，带 645 片边 | 32.04 s | 16.18 s |
| Linux，8192 × 6144，无片边 | 22.37 s | 12.26 s |

The phone test used a synthetic gradient, 800T and Kodak 2383, 4 EV headroom, 0.6 EV boost,
grain and halation. It forced seven bands and compared the automatic route in the 1.3.6 APK
with the [optimized ARM64 build](https://github.com/zy839971925-zyy/Argentroom/actions/runs/49516056950).
It timed the native engine only. No full-size export was attempted with this build on the phone.

The [8K run](https://github.com/zy839971925-zyy/Argentroom/actions/runs/49516242993/job/152443726267)
compares the same CPU engine under a forced low whole-frame limit and its normal limit.
The output sizes were 8912 × 6585 with the edge and 8192 × 6144 without it.
These timings exclude Android decode, encoding and gallery writes.

## Earlier measurements · 旧版基线

**Linux x86-64 CPU measurements.** The test input is synthetic. No original photograph, Android decoder, gallery writer, thermal controller or device GPU was involved. 测试保留片边、光晕、颗粒、EDR 与最终尺寸；这些是主机引擎计时，不代表手机端的保存耗时。

## What ran

- Reference: `507c6b61bc823c1e5658c31b709235e792b5c120`. Measured candidate: `83747f65bbd64b84a74bfd8db5877d84b7e76ae6`. Native source tree: `619e10c277b33e319e73ae8fb627c2c74c798e6b`. Both legs use the same profile/LUT assets, CLI and settings. The candidate hash identifies the pre-documentation performance branch; use the native tree hash if the changes are squashed.
- Intel Xeon Platinum 8573C Linux guest (9 logical CPUs visible), **4 engine threads**, GCC 14.2.0. All engine objects built at `-std=c++17 -O3 -ffast-math -fno-finite-math-only -DNDEBUG -pthread`; driver at `-O3`. No Vulkan backend. Each run starts a fresh process. Wall time covers **spk_simulate only**. Peak RSS is the Linux process high-water mark including the input; no claim that filesystem caches were cold.
- ProPhoto 4:3 linear RGB float gradient, 800T negative, Kodak 2383, 56 mm, print, Fast + Fast Noise requested, grain and print glare on, 4 EV headroom / 0 boost, EDR on, default seeds, memo writes disabled. The `120_645` strip uses the default camera and frame seeds (1). Band planner defaults; whole-frame cap 32 Mi pixels, as in EngineHolder. Each width has a separate edge-off control. Its canvas is *smaller* and its stage route may differ.
- Source sizes and profile choices are a reproduction, not proof of a particular original recipe. The 8192 case must produce exactly **8912 × 6585**; no pre-shrink, effect bypass or JPEG-quality change counts as a speedup.

## Paired results

Three runs per leg; order alternates. The 6000 edge-off control used 18 MiB more at peak on the candidate. Do not generalize the edge-on memory reduction to all routes. Times are medians [range], RSS is the largest observed MiB, and speedup is old median / new median. There is no GPU timing here. The 4K and 6K medians are below 15 s on this host only, not a 15-second Android guarantee.

| Input | Strip | Output | Bands | Max prepasses | Old s | New s | Ratio | Peak MiB |
|---|---|---|---|---|---|---|---|---|
| 4096 × 3072 | on | 4456 × 3293 | 0→0 | 0→0 | 5.230 [4.506–6.331] | 3.235 [3.026–3.239] | 1.62× | 1331→796 |
| 4096 × 3072 | off | 4096 × 3072 | 0→0 | 0→0 | 2.441 [2.306–2.514] | 2.342 [2.269–2.410] | 1.04× | 686→686 |
| 6000 × 4500 | on | 6527 × 4824 | 8→8 | 1→0 | 26.065 [24.714–26.500] | 8.122 [8.080–8.147] | 3.21× | 1532→1323 |
| 6000 × 4500 | off | 6000 × 4500 | 6→6 | 1→1 | 10.588 [9.705–11.455] | 9.690 [9.579–10.014] | 1.09× | 974→992 |
| 8192 × 6144 | on | 8912 × 6585 | 8→8 | 1→0 | 56.955 [54.745–60.090] | 16.898 [16.860–19.583] | 3.37× | 2764→2441 |
| 8192 × 6144 | off | 8192 × 6144 | 8→8 | 1→1 | 21.916 [21.337–23.586] | 20.760 [20.309–22.028] | 1.06× | 1744→1732 |

Separate **single** edge-on control with a non-null cancellation callback (always continue): 4096: 4.027→3.175 s, 6000: 24.703→7.956 s, 8192: 54.215→16.683 s. These are not mixed into the medians. A zero band count means the whole render ran. A zero maximum-prepass count on the shared route means the maximum is taken inside the exposure pass, not skipped.

Guest-wide /proc/stat snapshots around the 36 individual launches reported 54.6% median idle and 4.1% median steal time (max 7.9%). The snapshots also include launch/teardown, unlike the render-only medians.

### Where the time went

| Stage / ms | 4096 old → new | 6000 old → new | 8192 old → new |
|---|---|---|---|
| `filming_expose` | 271.4 → 262.2 | 2244.2 → 606.7 | 4689.2 → 1332.9 |
| `highlight_boost` | 241.9 → 231.4 | 987.2 → 371.8 | 1894.7 → 787.4 |
| `halation` | 754.5 → 654.1 | 4554.5 → 1765.8 | 9923.5 → 3606.4 |
| `dir_couplers` | 240.3 → 265.9 | 1485.3 → 909.8 | 3902.0 → 2243.4 |
| `grain` | 231.2 → 213.6 | 1496.2 → 568.7 | 3659.1 → 1298.4 |
| `print_expose` | 228.9 → 216.0 | 1311.4 → 451.2 | 2450.1 → 854.9 |
| `scan` | 2289.9 → 299.0 | 8268.8 → 517.4 | 19411.1 → 1076.4 |
| `scan_spatial` | 2003.6 → — | 7112.3 → — | 16874.8 → — |
| `glare_field` | 140.7 → 106.3 | 670.5 → 193.9 | 1292.8 → 436.8 |
| `edge.canvas` | — → 373.5 | — → 643.6 | — → 1550.3 |
| `edge.masks` | — → 12.9 | — → 3.8 | — → 16.6 |
| `edge.neg` | — → 21.6 | — → 47.8 | — → 87.4 |
| `edge.light` | — → 151.7 | — → 339.8 | — → 669.3 |
| `edge.edr_fir` | — → 143.9 | — → 304.7 | — → 584.4 |

A dash means no separately reported counter; it does not mean zero time. Timings are medians per stage, not values taken from a single fastest run.

Stage times are inclusive. `scan_spatial`, `glare_field` and the new `edr_fir` are **nested in scan**; the old and new spatial counters cover different operations. On the deferred path, `edr_fir` replaces `scan_spatial` and includes the matrix, unsharp, EDR and clip; the old spatial substage is not directly comparable. Do not add the nested counters to scan. Edge counters are work actually done, not image height multiplied by a presumed band count.

For the 8192 strip, the original planner makes 8 cores of at most 840 rows, with 840-row margins on both sides, clipped at frame ends. An instrument-only replay of the old schedule measured the following accumulated rows; timings above instead use the pristine binary.

| Work / rows | Old (counters only) | New | Fewer |
|---|---|---|---|
| src | 23614 | 6144 | 74.0% |
| canvas | 18210 | 6585 | 63.8% |
| halo | 18210 | 6585 | 63.8% |
| neg | 18210 | 6641 | 63.5% |
| fastgrain | 18210 | 6683 | 63.3% |
| print | 18210 | 6641 | 63.5% |
| scan | 18210 | 6641 | 63.5% |
| glare | 18210 | 6711 | 63.1% |
| light | 18210 | 6585 | 63.8% |

`edge_pair_bytes` is specifically the largest simultaneous raw source + gate target, **not RSS**. At 8192 this pair grows from 1,043,887,104 to 1,912,185,792 bytes. The new target is the existing unpublished output. The source is freed before the signed PSF scratch is live. The observed process peak is reported separately above. This is not a universal Android allocation guarantee.

## Contract and fallback limits

1. **Only share a bounded pre-grain exposure.** A large eligible Fast negative-to-print physical gate with signed back-reflection meters and exposes the uncropped source once. Preserve the actual highlight maximum, headroom feather phase and absolute gate coordinates. The gate sampler produces float RGB; pack it directly into the private destination, release the source, then run the existing signed Fast CPU halation (including its long tails). Save still-needed top rows before overwriting them. No cross-frame cache is created. The early camera pass does not use the full-frame Vulkan halation route with extra RGB scratch and readback; downstream device stages can still engage.
2. **Bound retained memory.** 64-bit, at least four bands, margins at least half a core, both source and canvas no larger than the least of 64 Mi pixels, twice the configured positive whole-frame ceiling and three nominal band buffers in pixels. No camera/enlarger diffusion, contrast mask, crop/rescale, legacy date stamp, lens blur, digital intermediate or positive boost here. Grain must be off or the supported full-strength compact model. Allocation refusal during the shared prefix leaves the output private and retries the narrow pass. A very low cap is a regression fixture. A successful malloc is not a guarantee against an OS low-memory kill. The old narrow algorithm is a safety fallback, not claimed to solve every pre-existing seam.
3. **Respect spatial support.** Use the canvas origin for supported DIR pyramid windows rather than restarting the downsample phase inside a band. Clip the negative-presence mask, print LUT, glare and scan to the core plus their actual filter reach. Generate Fast glare from the same band-relative hash index, including its halo. Apply transmitted light on core rows at absolute canvas coordinates, then apply the requested CCTF once. Leave genuine linear output, non-Fast, non-local and unsupported cases on their established paths.
4. **Keep the sign of luminance through EDR.** The bounded sRGB edge route uses five reflected linear double input rows plus a double vertical line per worker (about 1.22 MiB at width 8912). Reuse the existing Gaussian coefficients and the glare (in XYZ) → matrix → unsharp → measured-paper EDR → clipping → transmitted-light/encoding order. The queue lets the owner poll cancellation; workers read only its atomic stop flag. A single-row callback loop would otherwise reconstruct the four context rows on every output row.
5. **Refusals never mix two grain samplers in one frame.** Only Fast + Fast Noise with supported parameters may use the compact CPU fallback after a device refusal. Latch a first refusal. If earlier bands have already used device noise, discard the private result and restart once from row zero, CPU grain pinned. Cancellation wins. Exact, unsupported models and a live resident GPU frame keep their existing choices. The Fast cache namespace advances to `fast-bands-v3`; the Exact pixel contract stays unchanged. GPU and CPU noise positions need not agree.
6. **Capture diagnostics at the source.** A successful editor export render reads the bounded thread-local native summary immediately on the render thread. The render id and export kind must match. Check `edge_rows`, `edge_ms`, `edge_shared`, `deferred_edr`, `grain_fb`, `grain_retry` and the actual route counters, not the request flags alone. No image or metadata is attached to the stage summary.

## Regression evidence

The 768 × 576 strip fixture contains a flat patch, clipped lamps on black and alternating detail; the portrait reshapes the same bytes to 576 × 768, uses a 135 open carrier with white perforations, fog, leaks and an imprint. These deliberately harsh probes disable grain/glare for the deterministic band test. The old 7-band outputs already disagree with the old whole render. Both an uncropped headroom source and a shared spatial origin matter: in a diagnostic-only old-code ablation, retaining the whole source alone left 4 EV RGB peaks of 0.00523 / 0.19389; retaining the whole canvas context alone left 0.11636 / 0.18576. Retaining both in each band reduced both to zero, but wastes work.

Peak |ΔRGB| of each **old forced render vs its old whole** (same compiler and settings):

| CPU leg | strip/4EV | portrait/4EV | strip/0EV | portrait/0EV | lamp | gradient |
|---|---|---|---|---|---|---|
| GCC -O2 | 0.11829 | 0.18887 | 0.086812 | 0.27961 | 4.3184e-05 | 0.0066653 |
| GCC host O3 stress flags | 0.11636 | 0.19007 | 1 | 1 | 3.5424e-05 | 0.0066651 |
| NDK Clang 19 / Linux | 0.11488 | 0.1858 | 0.083921 | 1 | 3.9965e-05 | 0.0066652 |

On these six noise-off fixtures, for each of the three compiler configurations **new bands vs pristine whole, new whole vs pristine whole, and new bands vs new whole all had peak |ΔRGB| = 0**, seam windows included. The old-to-new band change therefore equals the old errors in that table. The 4-EV Exact strip and portrait were bit-identical to the corresponding old mode (whole or forced). All 16 edge-off controls per compiler also matched bitwise. With grain/glare enabled on the flat sky, the 8 × 8 residual standard-deviation ratio (new/old) ranged 1.000000000–1.000000000. On the clipped white lamp, the 55–105 px ring mean of R−(G+B)/2 changed by at most 1.14e-07. The non-null callback repeated the same statistics on all three compilers for the 44-case reports. No assertion of bit identity on arbitrary images or across compilers.

**Automatic-size gradient with noise and glare**, new vs original at the same size. All RGB channels compared, including ±2 rows at each band boundary. ΔE00 only on a 16 × 16 stride. The 6K/8K comparison is against the old banded output, *not* an unbounded old whole-frame oracle.

| Output | Peak RGB | RGB RMS | Channels >1e−4 | Seam peak | ΔE n | Mean | p99 | Max |
|---|---|---|---|---|---|---|---|---|
| 4456 × 3293 | 0 | 0 | 0 | whole | 57474 | 0 | 0 | 0 |
| 6527 × 4824 | 0.03472 | 9.3696e-05 | 264689 | 6.1607e-06 | 123216 | 0.00055796 | 0.0018013 | 0.49545 |
| 8912 × 6585 | 0.039987 | 9.7204e-05 | 498837 | 1.353e-05 | 229484 | 0.00069838 | 0.0017618 | 0.52528 |

### Full-resolution outlier check

A second 6K/8K replay covers **every pixel**, including those skipped by the stride above. It gives identical RGB maxima and above-threshold channel counts to the first replay. Coordinates are zero-based on the output canvas. “Seam” covers ±2 rows. Agreement in one location says nothing about other photographs.

| Input width | Pixels | Mean ΔE00 | p99 | p99.9 | Max | Max ΔE at | Seam max ΔE | Max RGB at | Rows to nearest seam |
|---|---|---|---|---|---|---|---|---|---|
| 6000 | 31486248 | 0.000646377 | 0.00181882 | 0.214064 | 0.529993 | (4685, 162) | 0.000410612 | (5218, 199) | 418 |
| 8192 | 58685520 | 0.000657969 | 0.0017784 | 0.216953 | 1.08801 | (8116, 6314) | 0.00106706 | (6937, 271) | 569 |

Strict exceedances, **pixels** (fraction of output). RGB uses the largest absolute channel difference. A pixel with three changed channels is still counted once.

| Measure | 6000 input | 8192 input |
|---|---|---|
| max ΔRGB > 0.0001 | 193,503 (0.614564%) | 361,236 (0.615545%) |
| max ΔRGB > 0.001 | 84,290 (0.267704%) | 158,241 (0.269642%) |
| max ΔRGB > 0.01 | 65 (0.000206439%) | 240 (0.000408959%) |
| max ΔRGB > 0.02 | 20 (6.35198e-05%) | 74 (0.000126096%) |
| max ΔRGB > 0.03 | 4 (1.2704e-05%) | 23 (3.9192e-05%) |
| max ΔRGB > 0.04 | 0 (0%) | 0 (0%) |
| max ΔRGB > 0.1 | 0 (0%) | 0 (0%) |
| ΔE00 > 0.01 | 160,711 (0.510416%) | 300,243 (0.511613%) |
| ΔE00 > 0.1 | 69,847 (0.221833%) | 131,299 (0.223733%) |
| ΔE00 > 0.5 | 194 (0.000616142%) | 967 (0.00164777%) |
| ΔE00 > 1.0 | 0 (0%) | 1 (1.704e-06%) |
| ΔE00 > 2.0 | 0 (0%) | 0 (0%) |
| ΔE00 > 3.0 | 0 (0%) | 0 (0%) |
| ΔE00 > 5.0 | 0 (0%) | 0 (0%) |

The original unoptimized gate function was evaluated at those coordinates. Signed distance is in pixels, negative inside the film gate. A zero direct coverage does not exclude exposure from halation or flare. This localises these outliers rather than inferring their position from image dimensions.

| Input | Peak | Output (x, y) | Gate distance | Direct coverage | Rows to closest seam |
|---|---|---|---|---|---|
| 6000 | RGB | (5218, 199) | -1.41 | 0.91488 | 418 |
| 6000 | ΔE00 | (4685, 162) | 35.23 | 0.00000 | 455 |
| 8192 | RGB | (6937, 271) | -1.72 | 0.87990 | 569 |
| 8192 | ΔE00 | (8116, 6314) | -27.75 | 1.00000 | 434 |


### Isolating the old whole-frame reference

This **additional**, untimed CPU diagnostic keeps the 4 EV gradient and full dimensions but turns **only grain and print glare off** to avoid comparing different noise origins. A separate, test-only driver using the untouched reference engine objects requests a 64 Mi pixel cap and whole scheduling, with an independent address-space limit. Both old and new banded renders keep their normal cap and plan. This is not a change to Android memory policy. It cannot prove the exact expected noisy pixel values.

- **8192:** pristine whole returned `SPK_ERR_OOM` under the diagnostic child’s 5122 MiB address-space cap. The normal 8K banded runs were successful. The largest deterministic old/new band difference was 0.0125371. At the noisy RGB extremum, turning off grain and glare reduced the local old/new RGB difference from 0.0399871 to 0.0043660; at the noisy ΔE extremum, only 0.00000340 of RGB difference remained. This supports sensitivity to the stochastic steps but does **not** settle the 8K old-vs-whole question. Do not relax the device’s memory policy to collect this diagnostic.

| Input | Old peak | New peak | Old RMS | New RMS | At noisy max RGB, old → new | At noisy max ΔE, old → new |
|---|---|---|---|---|---|---|
| 6000 | 0.0198407 | 0 | 9.39672e-05 | 0 | 0.00368488 → 0 | 0.00349003 → 0 |

All entries after the input size are absolute RGB errors against the same old noise-off whole image. Last two columns revisit the coordinates of the largest **noisy** differences, but now in the deterministic renders. A lower error here supports a correction to previous banding at those points; any remaining stochastic differences are not thereby certified.

### Interrupt and retry at 8K

On the same synthetic input with grain, glare, physical strip and EDR, a separate host probe cancelled after **five completed cores**. Only the calling thread invoked the callback; the native result was `SPK_ERR_CANCELLED` with no data and zero output dimensions. Retrying on that same engine completed eight cores. Its entire 704,226,240-byte float RGB output and a fresh, uninterrupted process shared SHA-256 `33ecbbe50f88e4798e6786c875c1677ede70c7563867972814b82728ba214d11`. Peak process RSS was 2501 MiB for cancel + retry vs 2441 MiB for an uninterrupted control. This is an engine check, not evidence about Android gallery transactions.

## Remaining limits and checks

- **Compiler sensitivity.** A first dual-storage implementation changed the floating-point association of the gate. On GCC Release flags it moved the Exact strip peak by 0.0111; on Clang merely forcing inlining did not fix the transform. Keep the SDF inlined **and** test the conservative opaque bound on already-centred distances. The new test compares the complete Exact output *against the old binary* for each layout, whole and forced; comparing two modes in the same new binary can hide shared regressions.
- **Near-black counterexample.** A provisional f32 EDR scan passed release-flag checks but on GNU -O2, 0 EV portrait at (299,722), 0.7/0.7 unsharp, moved a nonpositive luminance to approximately +2.98 × 10⁻¹². EDR changed red from 0 to 1. The exact 5 × 5 XYZ neighbourhood is retained in `test_fast_route.cpp`. The new double-row path also checks reflected 2- and 3-pixel boundaries, that sample on a two-window seam, and a real interrupted 135 render with a nearby 720-row seam. At that point, pristine whole red was 0 on both GNU builds and 0.96157014 on NDK Clang / Linux. The new whole and banded values matched their respective pristine whole values. A cross-compiler match is **not** asserted.
- **Not a Fast = Exact claim.** The new forced Fast and original whole Fast agree on the measured comparisons to candidate whole Exact. Important outliers remain at some colour/dark edges (worst values over those compiler runs; lamp: peak RGB 0.7207, ΔE00 mean 0.00129, p99 0.02834, max 38.918; gradient: peak RGB 0.4910, ΔE00 mean 0.00728, p99 0.03058, max 30.453). The new route corrects the old strip/whole disagreement, not that separate Fast-vs-Exact difference.
- **Checks.** 58/58 native parity executables passed in each GNU host build (-O2 and -O3 with fast math and finite-only disabled). The historical v1.1.0 reference digest is explicitly skipped outside its reference toolchain. Separate paired Portra tests matched the launch-source FNV-1a within each toolchain: `1654731d96bb4229` (GCC -O2 and NDK Clang / Linux), `a72721bd315118fe` (GCC release flags). This does not replace the external golden. Targeted edge, Fast and refusal tests also passed on NDK Clang targeting Linux. Real Android arm64-v8a and x86_64 Vulkan-enabled libraries were cross-linked for API 24, 16 KiB LOAD alignment, NDK r28c. This checks native link/export symbols only, not an installed APK or hardware execution.
- **Sanitizer scope.** The new edge and refusal executables passed ASan + UBSan with scratch poisoning. On both pristine and candidate, the pre-existing synthetic **+∞** density in `test_fast_route` (positive Ektachrome scan) trips a signed-overflow diagnostic in `kernels/exp10.h:67`. Full candidate sanitizer build flags: `-O1 -fno-omit-frame-pointer -fno-pie -no-pie -fsanitize=address,undefined -fno-sanitize-recover=all -DSPK_POISON_UNINIT`, leak detection off. Isolated GNU -O1 UBSan builds of the scanning unit against each checkout localised the same failing input and line on the baseline and the candidate. A separate finite-only test copy, omitting just NAN and ±INFINITY from that density list, passed on the candidate. The shared SIMD kernel and the tracked non-finite checks are unchanged. **Not a full sanitizer pass.**

## Replay

Use a Linux host with ample RAM. Keep OMP/BLAS limits off the engine benchmark; set them for NumPy only. The large image replay streams floats to Python and needs additional memory. Omit it on small hosts.

```bash
git worktree add --detach ../edge-before 507c6b61bc823c1e5658c31b709235e792b5c120
SPK_NUM_THREADS=4 REPEAT=3 bash tools/perf_lab/edge_host.sh ../edge-before . ../edge-pair
ASSETS=engine/spektra-core/src/main/assets/spektra
SPK_NUM_THREADS=4 OPENBLAS_NUM_THREADS=1 OMP_NUM_THREADS=1 \
  python3 tools/perf_lab/edge_quality.py ../edge-pair/before ../edge-pair/after "$ASSETS"
SPK_NUM_THREADS=4 OPENBLAS_NUM_THREADS=1 OMP_NUM_THREADS=1 \
  python3 tools/perf_lab/edge_quality.py ../edge-pair/before ../edge-pair/after "$ASSETS" --large 4096 6000 8192
SPK_NUM_THREADS=4 SPK_BENCH_CANCELLABLE=1 ../edge-pair/after "$ASSETS" 8192 1
SPK_NUM_THREADS=4 JOBS=3 bash tools/parity/run_engine_parity.sh ../edge-o2
SPK_NUM_THREADS=4 JOBS=3 SPK_PARITY_EXTRA_FLAGS="-O3 -ffast-math -fno-finite-math-only" \
  bash tools/parity/run_engine_parity.sh ../edge-release
```

The companion validation attachment includes raw logs and supplementary Python probes for the full ΔE00 sweep, gate-coordinate lookup, 8K cancellation and memory-guarded deterministic reference. They are Linux host diagnostics, not Android build steps.

For compile-only branches use `REPEAT=0`; `ENGINE_FLAGS=-O2` tests the normal numeric leg. For NDK Clang on x86-64 Linux set `CXX` to the NDK clang++ binary, `HOST_FLAGS="--target=x86_64-linux-gnu -stdlib=libstdc++"` and `ENGINE_FLAGS="-O3 -ffast-math -fno-finite-math-only"`. This is still a **Linux host** executable. `SPK_BENCH_CANCELLABLE=1` sets a non-null callback that never cancels, not an Android/JNI benchmark.

## Device acceptance still required

Use the same source and saved recipe on two matching release builds. Capture at least three real renders per leg at 4K, 6K and full size with comparable device temperature, export settings and storage conditions. Confirm `route=RENDER`, `joined=false`, the edge state, profile, seed, output size, actual stage route, absence of payload cache hits and absence of hidden downsizing/retries. Compare simulate vs total gallery time, working memory and peak RSS/HWM, bright-light edges, dark rebates, flat grain and band seams. Cancel once during the late pass, ensure no partial media row is published, retry, and compare the resulting frame. Verify both a working Vulkan path and an actual refusal before attributing a speedup to the phone.
