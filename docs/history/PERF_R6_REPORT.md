# Argentroom R6 — Fast render route report / 性能第六轮报告

Branch `perf/r6-speed`, fast-forward from `e082b8a` (v1.1.0, merge of `perf/r5-export-pipeline`).
Release target **v1.2.0 (versionCode 23)**.

> **Measurement labels / 数据口径.** Every number here is from a **host aarch64 Linux sandbox**
> (2 vCPU Neoverse-V2, ~8 GB, shared with Gradle/NDK builds), clang 19 + libc++ standing in for
> the NDK at the engine's ship flags (`-O3 -ffast-math -fno-finite-math-only`), CPU route only.
> **No number below is an Android device time, and no GPU (Vulkan) timing was taken.**
> The measured host speed-up is **≈ 8.7–9× on a 2-core CPU, not 100×**. Phone speed-ups
> (8 cores, big.LITTLE, thermal limits, the Vulkan route) are **unmeasured**.
> 以下全部为主机沙箱 CPU 数据：12 MP 实测约 8.7–9 倍，并非 100 倍；真机与 GPU 加速均未实测。

## 1. What changed / 变更

| Commit | What |
|---|---|
| d7b31c1 | engine(fast): Fast route core — `spk_params.fast_render`, fused print→scan LUT, f32 pyramid halation/DIR, moment-matched grain |
| 809fa7a | engine: fast scan tail (f32 plane, hash glare field); lossless parallel AE metering preview (Exact hash unchanged) |
| 4077cf4 | engine(fast): planar f32 expose with fused scatter+halation, strip-fused FIR, vectorised encode, table-driven grain sampler |
| 6803db6 | engine(fast): tabulated f32 develop + DIR (`develop_density_fast`) |
| R6 phase 1 | app wiring + Settings "Exact export", A/B knobs compiled out of app builds, `test_fast_route`, JVM tests, 1.2.0/23, this report |

### 1.1 The Fast route (engine)
`spk_params.fast_render` (additive ABI tail, 0 = Exact). Same model, measured approximations:
- **print side:** print expose + print develop + the scanner's density→XYZ integral fused into one
  65³ tetrahedral LUT of log2 XYZ (`runtime/fast_print_lut.*`); only where the enlarger side is purely
  per pixel (no contrast mask, enlarger diffusion, banded print pre-passes, taps).
- **film spatial:** halation, in-emulsion scatter and DIR-coupler diffusion Gaussians in f32 on a
  downsampled pyramid for large σ (`kernels/fast_blur.*`); planar f32 expose with fused
  scatter+halation; tabulated f32 develop + DIR.
- **grain:** moment-matched Gaussian per channel from a counter-based hash, exact Poisson below a
  mean of 1 (`model/fast_grain.*`) — a different realisation with the same mean and variance.
- **scan tail:** lens blur / unsharp / glare field on an f32 plane.
- Every piece falls back to the exact code when an option it does not model is on.
- The engine's film memo key folds `fast_render` only when set, so Exact-route keys are unchanged.

### 1.2 App wiring / 应用接入
- `SettingsParams.fastRender` (engine Kotlin, **default false = Exact**, so engine parity goldens and
  every engine-level default stay as they were) → JNI `getFastRender` → `spk_params.fast_render`.
- **App defaults:** the editor preview (`ParamsState.fastRender`, display group, default **true**,
  not saved in recipes/presets) always renders Fast. Exports — editor, batch, half-frame pairs and the
  idle export pre-render — go through `forAppExport(fastNoise, fastRender)` with
  `fastRender = !AppSettings.exactExport`.
- **Settings → Export → "Exact export / 精确导出（逐字节一致，较慢）"**, DataStore key
  `export_exact_route`, **default off**. The key is new in 1.2.0, so **existing users are on the Fast
  route too** unless they turn Exact on (`exactExportOrDefault(null) == false`).
- **Cache separation:** the route lives in `SpektraParams.settings`, and both the export cache key
  (`ExportCacheKey.compute`, `params.toString()`) and the render-payload key (`RenderPayloads.key`)
  render the whole params tree, so a Fast and an Exact output can never be served for each other
  (`PerfR6Test`). The contract version also changes with versionCode 23, so every 1.1.0 cache entry
  misses once after the upgrade.
- **A/B knobs:** `SPK_FAST_LUT_N` and `SPK_FAST_GRAIN_THR` are read only when the engine is compiled
  with `-DSPK_FAST_AB_KNOBS=1` (host benches). No Android build defines it: the LUT grid (65) and
  the Gaussian-count threshold (1.0) are fixed. (`SPK_BAND_WINDOW`, `SPK_GPU_RESIDENT` from R5
  are unchanged and remain env overrides.)

## 2. Measured speed (host) / 实测速度

12 MP (4000×3000) synthetic bench frame (`work/r6/bench_export.cpp`: ramp + highlight blobs +
checker), portra_400 on kodak_portra_endura, default params (grain, halation, DIR, glare, scanner
blur/unsharp on), one-shot export, `disable_buffer_memos=1`, strict CPU (`gpu_export=0`).

| Route | wall | vs v1.1.0 | output |
|---|---|---|---|
| v1.1.0 (e082b8a), Exact | 19.0 s | 1× | hash `e1a02808…` |
| R6, Exact (`fast_render=0`) | 18.0 s | 1.06× | **byte-identical** (`e1a02808…`) |
| R6, Fast, warm (2nd render in process) | **2.06 s** | **≈ 9.2× vs v1.1.0, 8.7× vs R6 Exact** | different (see §3) |

Fast warm per-stage (ms): expose 399, halation 348, DIR 314, grain 224, print (LUT) 356, scan 253,
preprocess 72. "Warm" = the fused print LUT and tc LUT are already built (first export of a
film/print pair pays the LUT build once; cold time was not separated in this round).

## 3. Accuracy / 精度

CIEDE2000 on the sRGB output, Fast vs Exact, grain **off** (deterministic), other effects on:

| Case | mean | p99 | where it differs |
|---|---|---|---|
| portra_400, 3 MP (host bench, compare tool) | 0.007 | 0.055 | everywhere, sub-JND |
| cinestill_800t, 3 MP | 0.050 | 0.76 | halation halos (Exact route uses an IIR Gaussian with its own error; the f32 pyramid differs there) |
| portra_400, 768×512 (`test_fast_route`) | 0.0071 | 0.034 | gate mean ≤ 0.03, p99 ≤ 0.20 |
| cinestill_800t, 768×512 (`test_fast_route`) | 0.090 | 1.13 | gate mean ≤ 0.15, p99 ≤ 1.50 |

Grain **on**: residual noise std (pixel − 8×8 block mean), Fast/Exact per channel:
3 MP bench 1.000 / 1.001 / 1.000. `test_fast_route` 768×512: portra 1.0006 / 1.0002 / 1.0003, cinestill 1.0082 / 1.0012 / 1.0006; block-mean ΔE 0.21 / 0.28 (gate ±3 %).
The grain pattern itself is a different realisation (like the existing "faster grain and glare"
setting), so per-pixel ΔE with grain on is not meaningful.

## 4. Tests / 测试
- **`test_fast_route`** (new; `engine/spektra-core/src/main/cpp/tests/test_fast_route.cpp`, registered
  in `tests/CMakeLists.txt` as `spektra.fast-route.tolerance-and-exact-identity` and in
  `tools/parity/run_engine_parity.sh`): Exact repeat byte-identical; Exact FNV-1a-64 digest
  == v1.1.0 golden `54b2cfb9bf978874` (768×512 portra_400, integer-built input frame so the input
  bytes are compiler-independent; golden produced by building the same file with
  `-DSPK_TEST_V110_BASELINE` against the e082b8a engine) on the reference toolchain (clang 19 +
  libc++, ship flags, aarch64), SKIP elsewhere (argv[2] can supply a golden); ΔE gates; grain-on noise
  ratio within ±3 % and block-mean ΔE ≤ 0.5; Fast repeat byte-identical. Result (clang 19 libc++ ship flags, 2026-12-04):
  **ALL OK** (23 checks, golden enforced, 3.5 s). Note the 768×512 CineStill p99 (1.13) is above the
  3 MP figure (0.76) because the halation halos cover a larger share of a small frame; the gate
  (1.5) has ~1.3× headroom over the measured value, the mean gate ~1.7×.
- **JVM (non-Robolectric), `:app:testDebugUnitTest` filtered, 2026-12-04:** the R5 set (SourceDigestMemo 7,
  PerfR5 6, RenderPayloadCache 12, ExportCache 17, ExportCacheKey 13, ExportTransaction 22, ColorGrade 7,
  PrerenderMemoryGate 6, PrerenderFlight 6, MemoryReclaimRetry 5, AppMemoryBudget 5, GamutCompress 8 =
  114) + **PerfR6 7** (new) + SettingsViewModel 6 + AppViewModelFactory 5 (both touched) =
  **132 tests, 0 failures, 0 errors**.
- Robolectric / Compose UI suites compile but cannot run on aarch64 here (not run).
- `tools/docs/check_docs_consistency.py` needs `.github/workflows/ci.yml`, which is not in this
  checkout (only `build.yml`); not run. The parity-table drift guard is skipped for the same reason.

## 5. Estimated vs measured / 估算与实测
- **Measured:** host wall times and per-stage times above; host ΔE and noise ratios; exact-route
  byte identity at 12 MP and 768×512.
- **Not measured:** any Android device time (cold or warm); the Vulkan route with `fast_render`
  (the GPU stages and the Fast CPU stages have not been timed together; GPU gates were last run in
  R5 under lavapipe for correctness only); thermals; memory peak on device; 8-core thread scaling.
- **Estimate only:** phones have 4× the cores of this host, so a similar or larger ratio is
  plausible for the CPU part, but it is not evidence.

## 6. Open items / 待办
- On-device validation (12 MP and 50 MP, Fast vs Exact, cold and warm; GPU on/off).
- Interaction of `fast_render` with the Vulkan export route: which stages the GPU takes when both
  are on, and an on-device ΔE check of that combination.
- Cold-start cost of the fused print LUT per film/print pair (not separated).
- Fast route at 50 MP is under-threaded and pays band-margin overhead (§7); a band-margin reuse or
  whole-frame f32 pyramid for the Fast route is the next lossless-within-Fast speed-up.
- NEON hand-vectorisation and a Vulkan port of the Fast kernels (with CPU fallback, lavapipe
  correctness gate) were **not started** this round.
- R5 items still open: P0-C GPU scratch pooling, native free-buffers-keep-pipelines, RAW copy
  reduction, native TIFF/PNG16 hash-while-write, possible wide-gamut `setPixels` bug, GPU band seam sweep.

## 7. Phase 2 measurements (host, measured 2026-12-04, nothing else running)

### 7.1 50 MP (8192×6144) cinestill_800t on kodak_portra_endura, one-shot export (5 bands)
| Case | Exact | Fast (cold, first render) | ratio |
|---|---|---|---|
| default params (grain + glare on) | 133.4 s, cpu_user 205.9 s, VmHWM 3.19 GB | **18.3 s**, cpu_user 28.2 s, VmHWM 2.08 GB | **7.3×** |
| grain off | 89.2 s, cpu_user 159.7 s | 15.8 s, cpu_user 24.5 s | 5.6× |

- **Exact-route identity at 50 MP:** sha256 of the Exact output =
  `f3fec07692a6176362389e3460cbd7f62f27ed4310b7ecbe4f2959da76e72a12`, **equal to the R5 record**
  (v1.1.0 engine, same bench, same toolchain/flags). Fast-route output sha256 (grain on)
  `d38b656c…88018` (a different realisation, for reference only).
- ΔE2000 Fast vs Exact at 50 MP, grain off (every 4th pixel): mean 0.069, p50 0.018, p95 0.24,
  p99 0.99, p99.9 3.35, max 7.0; 0.99 % of pixels above 1 — concentrated in CineStill's red halation
  halos, as at 3 MP. Channel means agree to 1e-4.
- Grain on: per-pixel ΔE is not meaningful (different realisation). Noise std ratio Fast/Exact
  0.999 / 0.999 / 0.985 (blue 1.5 % low, inside the ±3 % gate used at small size); channel means
  0.3220/0.3420/0.2943 vs 0.3221/0.3419/0.2942.
- Fast stage split at 50 MP (ms): filming_expose 4320, halation 4303, DIR 2990, grain 1890,
  print 1550, scan 1438, glare 693. Expose and halation scale ~2.5× worse than pixel count versus
  12 MP (0.40 / 0.35 s), and cpu_user/wall is only 1.54 on 2 cores: the banded path recomputes the
  film-side margins per band and leaves a core idle in parts. This is the main remaining host
  opportunity on the Fast route (open item).

### 7.2 Thread scaling, 12 MP portra_400 (SPK_NUM_THREADS)
| Route | 1 thread | 2 threads | speed-up (efficiency) |
|---|---|---|---|
| Fast, warm | 3.69 s | 2.07 s | 1.78× (89 %) |
| Exact | 28.7 s | 18.3 s | 1.57× (79 %; exact grain sampling stays mostly serial) |

Only 1→2 threads can be measured here (2 vCPUs). Phones have 8 cores in big.LITTLE clusters; the
Fast route's better 2-thread efficiency suggests it scales further than Exact, but 8-core scaling,
clocks and thermals are **unmeasured**.

### 7.3 Not done in phase 2
- No code changes were made in phase 2 (so the APKs from phase 1 are current).
- NEON intrinsics, a Vulkan port of the Fast kernels and a lavapipe correctness run were not
  attempted within this round's budget; the Vulkan export route's interaction with `fast_render`
  remains unmeasured.
