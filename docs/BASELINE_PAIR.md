# 同一张照片、同一条通路 · old vs. new

**这不是手机测速。** 以下比较只计 Linux 原生引擎；不含 Android 解码、
预览、蒙版、LC、旋转、写盘或相机界面。两边都请求 GPU，宿主程序没有
可用 GPU，两边实际都用 CPU。墙钟是用户等了多久，CPU 秒是所有线程消耗的
处理时间，峰值 RSS 是进程占用。冷、热各两次不是一个分布，不能推出
“在所有手机上变快”或“永不回退”。

This is **revision vs revision**, not Fast vs Exact. For the quality cost of
Fast at a fixed revision, see [Texture transfer](TEXTURE_TRANSFER.md).
For physical device timing, report the requested long edge, **the raster the
engine processed**, the actual backend, each enabled effect and the interval
from pressing export to the completed file separately. A 58.7 MP unlimited
export is not a 4K measurement.

## What stays fixed

| Item | Both sides |
|---|---|
| Scene | [Oia, Santorini · Joe deSousa · CC0](https://commons.wikimedia.org/wiki/File:Oia,_Santorini_%2835375544490%29.jpg), embedded sRGB, 5856 × 3909 |
| Input | Original SHA-256 `00e369a023adfba29300d4ce9efb196f9365f6bf1bf0495bb0ecd46116109269` |
| Geometry | 3840 × 2160 is the unscaled centre crop starting at (1008, 874). Full size means the entire image. No pre-export downscale. |
| Look | CineStill 800T → Kodak 2383, Classic, centre-weighted AE, EDR, +4 EV headroom, +0.6 EV boost, range 0.35, protection 3.5 EV |
| Dispatch | Fast on, texture either on with Fast Noise or off for **both** revisions of a pair; two requested workers, x86-64 Linux |
| Build | Same C++17 Classic-only harness, `-O3 -ffast-math -fno-finite-math-only -pthread`, not the Android APK |

Each condition runs A, B, B, A in four fresh processes. Each process first
renders cold then repeats warm. Cold means a fresh process, **not** a flushed
OS file cache. The source and all 32-bit float RGB outputs have hashes. The
old production sources and assets (excluding tests) have harness fingerprint
`6484d77a4a6217b56bf105ac663298ae0f479b7abf71072df6f3a5a42efa53b1` at
`a3d8a0e`; the new ones have
`c6d4d5aeac0517abc75ed6cc6894b8a5e794ef9de69f64752d3522323a695bee`.
Do not compare the two sizes to infer scaling: changing the crop changes
both metering and the film pitch.

## Results and limits

[Paired clocks and quality](data/history_pair.csv) ·
[All timed stages](data/history_stages.csv). The summary shows the mean
of the two readings; follow the first link for each observation. Wall
timers labelled `includes` are children, not extra work to add to their
parent. Do not equate stage time with CPU time.

| Raster | Texture | State | CPU s, A → B | Wall s, A → B | Peak MiB, A → B |
|---|---|---|---:|---:|---:|
| 3840 × 2160 | Fast Noise | cold | 7.836 → 7.208 | 10.807 → 10.003 | 476.4 → 476.0 |
| 3840 × 2160 | Fast Noise | warm | 7.031 → 7.099 | 9.099 → 10.138 | 476.5 → 476.1 |
| 3840 × 2160 | off | cold | 6.834 → 6.528 | 8.697 → 8.095 | 462.5 → 462.0 |
| 3840 × 2160 | off | warm | 5.851 → 6.330 | 7.851 → 7.498 | 465.3 → 465.0 |

Both UHD cold means fell here. The warm textured wall mean **rose** by
1.039 s, and the warm clean CPU mean rose by 0.479 s. The two repetitions
and a shared machine do not establish a universal improvement or exclude
a regression. In the new UHD textured run, halation used ~2.72 s and the
whole scan ~1.65 s averaged across both cold and warm legs. Those are
investigation leads, not a forecast of achievable savings.

Texture on, UHD: sampled ΔE00 p95 0.00882, sampled maximum 1.488;
365 of 8,294,400 pixels changed clipping state. Texture off: 0.00887,
1.902 and 270 pixels. The CIEDE2000 sample is 65,536 deterministic pixels
per pair. The maximum is **not** a full-frame upper bound. Clipping and
RGB error use the entire image. Determinism within a version is not a
claim of pixel equality across versions, or accuracy against real stock.

## Reproduce

Use a local checkout containing the baseline and the candidate native code.
Use the same compiler and the photo dependencies from the texture exercise
(NumPy, Pillow with LittleCMS, colour-science). Build the probes serially
and allow disk space for retained RGB float images. Keep the raw directories
outside the source tree. The reports contain no pixels.

```bash
old=$(mktemp -d)
out=$(mktemp -d)
git archive a3d8a0e | tar -xf - -C "$old"
for size in uhd full; do
  for texture in grain clean; do
    python3 tools/quality/history_pair.py "$out/$size-$texture" \
      --before "$old" --photo /path/to/Oia.jpg \
      --size "$size" --texture "$texture" --threads 2
  done
done
python3 tools/quality/history_card.py "$out"/{uhd,full}-{grain,clean} \
  --output "$out/history_pair.csv" --stages "$out/history_stages.csv" --pixels
```

The summarizer rejects partial pairs, cross-run clock records, GPU legs,
mismatched cold/warm output fingerprints and inconsistent stage hierarchies.
Use `--pixels` to rehash all retained output files, not only their recorded
hashes. This does not independently recalculate the saved ΔE00 report.
