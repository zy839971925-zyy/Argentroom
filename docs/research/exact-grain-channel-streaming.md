# Exact CPU grain, one channel at a time / 精确颗粒逐通道计算

The existing exact CPU sublayer route first interpolates a nine-float
row-major CMY × three emulsion layers buffer. At 4080 × 3072 this is
451,215,360 bytes (~430 MiB), before the particle sampler even starts.
For one channel, the three layers use the same density axis and query:
only the response values differ. This is independent of the two other
channels until all density accumulation finishes.

The revised CPU-only route retains three contiguous float planes,
interpolates their three response curves from the same right-biased
bracket and fraction, offsets with the original layer density minima,
samples each plane in-place, then sums the three cells in the original
double-precision order. The resulting channel is committed before
proceeding to another channel. The three planes replace the staged
grain's existing 12 bytes/pixel scratch budget; the separate nine-plane
full-frame allocation disappears. Microstructure, density subtraction,
final blur, mixing, seeds, independent particle blocks, negative/positive
axis handling, and GPU/fast paths remain unchanged. Outside a band
sampling window, the original zero layer value is used *before* adding
density_min; no new window approximation is made. The route is used
only for existing exact CPU-only processing. No memory admission or
image quality threshold is relaxed.

## Reproduction and observed results

Bundled Portra 400, Velvia 100, CineStill 800T, and Ektar 100 response
curves, custom deterministic input, actual native code. 64 stock cases
(distinct and aliased output) in each of O2/Shipping and 1/4 worker legs,
including 16 band windows; every output matched the staged route
byte-for-byte. Each leg also compared 2052 scalar/triplet interpolation
results (endpoint clamp, plateaus, adjacent representable values and
nonfinite behavior; no promise about arbitrary NaN payload bits).
The shipping complete engine path matched the staged path byte-for-byte
in six whole photograph renders (negative/positive, scan and print,
0.45/1/1.2 grain mixing, cropped/noncropped); three use actual 4, 11,
and 5 bands. SHA-256 of the concatenated old/new final float images:

`0fac0229a3cf36d79a272ac965c40baab2a222455af7deab8e7dda419be80d72`

The changed translation units were built with the repository's shipping
flags (`-O3 -ffast-math -fno-finite-math-only`); dependencies were held
identical for paired comparison. Four-worker Linux native stage
measurements using Portra 400:

| Scope | Staged | Channel-streamed |
|---|---:|---:|
| 2040 × 1536, 5-pair median wall | 1795.5 ms | 1281.8 ms |
| 2040 × 1536, 5-pair median process CPU | 6591.4 ms | 4897.2 ms |
| 2040 × 1536, median peak RSS | 199320 KiB | 89120 KiB |
| 4080 × 3072, 2-pair median peak RSS | 786908 KiB | 346230 KiB |
| 4080 × 3072 window, one peak RSS pair | 786828 KiB | 346400 KiB |

The full 12.53 MP output hash was identical in both pairs; the
windowed output hash was also identical. The robust large-image result
is about 430 MiB less process peak RSS. Two 12.53 MP wall/CPU timing
pairs varied, so no universal large-image speed increase is claimed.
These stage/process observations are not Android handset latency or
energy measurements. Public QA records the small proof sources, not
generated density arrays or images.
