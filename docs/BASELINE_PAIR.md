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
`a3d8a0e`; the second snapshot (`ac6ec47`, **before** any further native
optimisations) has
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
| 5856 × 3909 | Fast Noise | cold | 23.951 → 24.356 | 37.840 → 35.712 | 924.0 → 1011.2 |
| 5856 × 3909 | Fast Noise | warm | 22.128 → 22.082 | 31.009 → 34.842 | 924.0 → 1011.2 |
| 5856 × 3909 | off | cold | 35.340 → 21.056 | 51.964 → 30.360 | 989.4 → 974.7 |
| 5856 × 3909 | off | warm | 35.311 → 19.745 | 53.836 → 27.811 | 989.4 → 974.7 |

Both UHD cold means fell here. The warm textured wall mean **rose** by
1.039 s, and the warm clean CPU mean rose by 0.479 s. The two repetitions
and a shared machine do not establish a universal improvement or exclude
a regression. In the new UHD textured run, halation used ~2.72 s and the
whole scan ~1.65 s averaged across both cold and warm legs. Those are
investigation leads, not a forecast of achievable savings.

At full size, the textured run is a **memory regression** (+87.2 MiB
cold). Cold process CPU rose by 0.41 s even though mean wall time fell;
the warm wall mean rose by 3.83 s. Following the additional DIR support,
its average elapsed stage time rose from 5.19 to 8.31 s across all four
textured renders. Halation fell from 11.13 to 8.94 s. The clean condition
was faster here but was paused between the second and third processes
when a free-space guard triggered; input, build, output and order were
verified on resume, not background contention. The two configurations
use different routes and band counts (5 textured vs 3 clean per frame).
Do not subtract one from the other to estimate grain cost. The CSV reports
the per-frame **change** in the cumulative process band counter.

Texture on, full: sampled ΔE00 p95 0.08330, maximum 1.400; 3,427 of
22,891,104 pixels changed clipping state. Texture off: 0.08423, 1.638
and 2,305 pixels.

Texture on, UHD: sampled ΔE00 p95 0.00882, sampled maximum 1.488;
365 of 8,294,400 pixels changed clipping state. Texture off: 0.00887,
1.902 and 270 pixels. The CIEDE2000 sample is 65,536 deterministic pixels
per pair. The maximum is **not** a full-frame upper bound. Clipping and
RGB error use the entire image. Determinism within a version is not a
claim of pixel equality across versions, or accuracy against real stock.

## Follow-up · full-size DIR working set

第二组只对比上面 B 的原生引擎和新的 DIR 工作区。开启颗粒时，冷启动
RSS 峰值均值下降约 133 MiB；不用颗粒时下降约 27 MiB。没有缩小滤波半径，
也没有预先缩图。注意关颗粒的冷墙钟反而增加了约 1.18 秒。这组不是手机
跑分，不能跟上一组拼成连续的提速曲线。

The previous full-size memory regression prompted a second, independent
ABBA run at **5856 × 3909**. B is the same engine as above, measured again.
C keeps the complete input halo and original grid phase, releases the final
DIR input plane after the swap, then writes back only rows the next stage
requested. C’s production fingerprint is
`9542df68f5ca8de5a52af9fe7b4ab537377001a95c0fb633dd10655ff0af3f8e`.
No new halation adjustment is part of this measurement.

[Both readings](data/dir_pair.csv) · [inclusive stage clocks](data/dir_stages.csv)

| Texture | State | CPU s, B → C | Wall s, B → C | Peak RSS MiB, B → C |
|---|---|---:|---:|---:|
| Fast Noise | cold | 25.425 → 23.810 | 39.445 → 38.613 | 1011.3 → 878.2 |
| Fast Noise | warm | 23.219 → 21.798 | 42.322 → 42.153 | 1011.3 → 878.5 |
| off | cold | 20.902 → 20.572 | 32.620 → 33.797 | 975.2 → 948.2 |
| off | warm | 19.534 → 18.826 | 34.965 → 31.411 | 975.2 → 948.2 |

The four cold output files in each condition were compared **byte for
byte** with the corresponding retained B render. All matched. Each warm
output matched its cold fingerprint. This is a same-host result, not
proof of bit identity across phone GPUs or all recipes. The textured
DIR stage averaged 8.90 → 7.12 wall seconds here. Halation, whose code
did **not** change, moved from 10.70 to 11.73. This is one reason not to
attribute the entire change in wall time to the DIR patch. Other workloads
shared the host; the two conditions ran in separate windows. Total available
memory at each leg start was at least 4,200,000 KiB; the host did not expose
pressure-stall statistics.

## Reproduce

Use a local checkout containing both commits. For these exact results,
run the probes from the second snapshot in a disposable checkout. Keep
the summarizer at this revision so it understands both unscaled sizes.
Use the same compiler and the photo dependencies from the texture exercise
(NumPy, Pillow with LittleCMS, colour-science). Build the probes serially
and allow disk space for retained RGB float images. Keep the raw directories
outside the source tree. The reports contain no pixels.

```bash
root=$(pwd)
old=$(mktemp -d)
new=$(mktemp -d)
out=$(mktemp -d)
git archive a3d8a0e | tar -xf - -C "$old"
git archive ac6ec47 | tar -xf - -C "$new"
cd "$new"
for size in uhd full; do
  for texture in grain clean; do
    python3 tools/quality/history_pair.py "$out/$size-$texture" \
      --before "$old" --photo /path/to/Oia.jpg \
      --size "$size" --texture "$texture" --threads 2
  done
done
cd "$root"
python3 tools/quality/history_card.py "$out"/{uhd,full}-{grain,clean} \
  --output "$out/history_pair.csv" --stages "$out/history_stages.csv" --pixels
```

The summarizer rejects partial pairs, cross-run clock records, GPU legs,
mismatched cold/warm output fingerprints and inconsistent stage hierarchies.
Use `--pixels` to rehash all retained output files, not only their recorded
hashes. This does not independently recalculate the saved ΔE00 report.


To reproduce **only the DIR follow-up**, use the same commands with
`73b8a988` as the old checkout, and the commit containing C's native tree
as the second checkout. The exact `engine/spektra-core/src/main/cpp` Git tree
(including tests) is `3169f721dc7d6ae15e00638487772834cd219253`; check with
`git rev-parse <commit>:engine/spektra-core/src/main/cpp`. Run only
`--size full` with each texture, then pass `"$out"/full-{grain,clean}` to
the summarizer. Compare each retained .f32 with the reference using `cmp`.
