# Exact repeated-code Ultra HDR ingress / 低熵增益图精确加速

A conforming Ultra HDR gainmap is filtered at base-image pixel centres,
then the normalized gain code is decoded with its own gamma and logarithmic
boost, offsets, and the existing base-gamut matrix. See the Android
[Gainmap API](https://developer.android.com/reference/android/graphics/Gainmap)
and [Ultra HDR format](https://developer.android.com/media/platform/hdr-image-format).
This is not display tone mapping, guessed scene exposure, an exponent LUT,
or a new film response.

The existing UltraHdrInput.kt converter is unchanged. For an accepted
gainmap, inspect at most 4096 spatially distributed adjacent code pairs.
Only maps with >= 25% exact repeats use the specialized converter.
Packed RGB comparisons ignore alpha; ALPHA_8 honors its copied stride.
The selected route stores full original Float x fractions and integer
neighbours once per image and reuses them across real conversion bands.
A bounded 2048-entry direct-mapped memo per distinct curve caches the
exact Float argument bits and original gamma/logarithm/exponent result.
No quantization is introduced. After each 4096 lookup window, a memo with
fewer than 512 hits disables itself for the rest of that band. Every
miss executes the original same-order arithmetic. A non-repeating map
takes the unmodified existing converter directly from ImagePipeline
(one branch per band; no extra wrapper, pixel-loop branch or memo). SDR and unsupported gain-map cases are unchanged.
An ingress diagnostic records the actual selected exact route.

## Actual host evidence

The previous coordinate-only and unguarded/adaptive memo prototypes were
rejected as universal routes after high-entropy cases regressed. The
final hybrid only admits repeated-code maps. Its standalone Kotlin/JVM
reference tests passed all 10 cases, including odd geometry/bands, distinct
gamma/epsilon, linear base, padded alpha, a forced high-entropy probe past
the adaptive window, and full Float-bit equality with the independent
reference. The synthetic gain maps below use the app's actual band sizes,
packed codes and transfer. Same JVM, same inputs, rotated variant order;
complete output hashes identical in EVERY trial. Host JIT and CPU timing
vary, so these are stage measurements, not Android-device end-to-end
latency or energy claims.

| Native-sized JVM input, gainmap | Legacy median thread CPU | Hybrid median thread CPU |
|---|---:|---:|
| 3.13 MP RGB, flat | 607.7 ms | 104.7 ms |
| 3.13 MP RGB, patchy | 624.4 ms | 104.0 ms |
| 3.13 MP RGB, smooth | 646.7 ms | 113.0 ms |
| 3.13 MP mono, flat | 248.8 ms | 85.0 ms |
| 3.13 MP mono, patchy | 192.3 ms | 67.5 ms |
| 3.13 MP mono, smooth | 230.3 ms | 70.5 ms |
| 12.53 MP RGB, smooth | 1317.5 ms | 446.9 ms |
| 12.53 MP mono, smooth | 603.4 ms | 280.4 ms |

Five repetitions at 3.13 MP and three at 12.53 MP, separately warmed.
The high-entropy maps in these probes never selected the fast path; their
legacy timing fluctuated across JVM compiled call sites. No high-entropy
speedup is claimed. This change does not affect normal JPEG color,
RAW development, existing HDR admission/unsupported metadata behavior,
or any image export/signature policy.
