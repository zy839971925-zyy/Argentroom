# Native stage efficiency: independent pixel work

These changes retain the scientific exposure, spectral and print equations.
They do not choose a different film response, a lower quality setting, a
different grain realization, or a different source crop.

* **Virtual contrast mask:** each output row has thousands of independent
  log/exp-heavy pixels. Scheduling by row count alone meant common 3–4k-row
  photos fell below the worker threshold. Weight by the actual pixel work;
  keep the whole-frame grid's raster-ordered sums and each pixel's expression
  unchanged. No new image-sized allocation.
* **Exact enlarger integration:** widen the film's immutable float32 dye/base
  coefficients to pairs of float64 lanes once before the direct per-pixel
  loop. Keep the existing scalar lane expression, exp10 kernel, odd last band
  and wavelength-ordered reduction. LUT/GPU paths do not prepare this table.
  For 81 bands the table is about 2.5 KiB. The corresponding scanner
  experiment was discarded: its speedup was not consistent.

## Evidence and limits

Linux x86-64, GCC C++17 with the shipping arithmetic flags
`-O3 -ffast-math -fno-finite-math-only`, synthetic planes and the
repository's public film materials; no device or user photograph.

| Production stage | Before, median | After, median | Compared bytes |
|---|---:|---:|---|
| Contrast mask apply, 2048 × 1536, 4 workers | 215.21 ms | 137.04 ms | identical f64 |
| Contrast mask apply, 4080 × 3072, 4 workers | 916.55 ms | 507.89 ms | identical f64 |
| Direct Portra enlarger, 1024 × 768, one worker, interleaved CPU time | 1181.11 ms | 1092.56 ms | identical f32; 7/8 paired runs faster |

Contrast-mask whole-frame and 113-row band application were byte-identical
at 1023 × 769, 2048 × 1536, and 4080 × 3072. Direct spectral comparisons
also covered Portra, Ektar, Velvia, Tri-X and CineStill, all six output
spaces, paper preflash and NaN-containing inputs; 38/38 hashes agreed in the
experiment. The scanner's final source remains unchanged. The retained
implementation passed the existing `test_simulate_e2e`,
`test_contrast_mask_e2e` and `test_bw_print_e2e` native suites, including
band/thread consistency and warm/cold render equivalence.

These timings are stages, not end-to-end export guarantees. The native
ARM64 compiler, physical SoC scheduling and thermal behavior are separate
concerns. Do not claim a universal Snapdragon/MediaTek speedup from the
host measurements.

For the data-layout technique see ARM's [NEON loads and stores](https://developer.arm.com/community/arm-community-blogs/b/architectures-and-processors-blog/posts/coding-for-neon---part-1-load-and-stores)
and for the virtual darkroom context see the [SpektraLab architecture](https://github.com/JamesQiu2005/SpektraLab/blob/main/ARCHITECTURE.md).
The implementation uses this repository's existing equations and scheduler.
