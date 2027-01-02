# Exact grain scratch lifetime / 颗粒阶段内存复用

The simple grain route still accumulated **three full float64 channel
planes**, even though it processes one channel at a time. The existing
three-sublayer CPU route had already been reduced to one float64 plane,
but separately allocated a shifted-density float32 plane and a sampled
float32 plane.

The particle sampler's documented contract explicitly permits input and
output to alias. A simple single draw and each independently generated
sublayer can consume the shifted density in-place. A simple multiple-draw
route retains its shared input and uses only one double sum plane.
First-layer assignment remains `0.0 + double(sample)`; intermediate
layers still add in order; only the final layer narrows to float. This
eliminates the redundant zero fill and final re-read/write passes. Scratch
dies before the blur allocation. No random sequence, seed, density
equation, interpolation, microstructure, blur, GPU selection, admission
threshold, or film profile is changed.

At 4080×3072: removing three double planes and one redundant float plane
from a single simple draw saves 350,945,280 allocated scratch bytes
(~334.7 MiB), with additional peak benefits from earlier release before
blur. Removing one float plane in the usual staged sublayer route saves
50,135,040 bytes (~47.8 MiB).

## Observed host measurements and preservation

Synthetic same-input native grain stage, four workers, alternated old
and new. The changed translation unit was compiled both with the
repository O2 and shipping flags; shared dependencies remained identical.
40 cases in each combination (1 and 4 threads, two flags, old/new);
every concatenated binary result was byte-identical, with SHA-256:
`6c31983029006907e51aca1c91a459fc0465688d5a27a77190e58d04d8b3ea65`.
The proof includes alias/distinct simple outputs, 1/2/4 draws, exact and
fast sampler, different seeds, blur, active microstructure, band windows,
and invalid particle geometry fallback including NaN and negative zero.

| Actual stage observation | Before | After |
|---|---:|---:|
| 3.13 MP simple, 5 paired runs median wall | 629 ms | 379 ms |
| 3.13 MP simple, 5 paired runs median process CPU | 1771 ms | 1309 ms |
| 3.13 MP layered, 5 paired runs median wall | 1033 ms | 803 ms |
| 3.13 MP layered, 5 paired runs median process CPU | 3122 ms | 2918 ms |
| 12.53 MP simple, process peak RSS | 638812 KiB | 246672 KiB |
| 12.53 MP layered, 3 paired runs median peak RSS | 834644 KiB | 785420 KiB |

The earlier three-trial layered timing leg was variable and the two
12.53 MP layered CPU-time pairs were near equal in their median. Do not
claim a universal layered speedup: the repeatable large-image result is
roughly **48 MiB less staged sublayer RSS** and **383 MiB less simple
single-draw RSS** in these Linux processes, while keeping the real image
bytes equal. Host timings are not phone measurements or direct energy
measurements. The product's memory guards are not loosened.

QA retains the small reproducibility source, not generated density arrays.
The existing grain/statistical, sublayer, GPU refusal and band-render
checks exercise the photographic and cancellation boundaries.
