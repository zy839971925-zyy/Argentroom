# Film Lab · 徕卡仿色 / community display look

**先看白墙，再看树叶。** 在简洁模式的「色彩」或专业模式的「输出」打开
「Film Lab · 徕卡仿色」。不要同时换胶片、改白平衡或换相纸。关掉、打开，
看看白墙的冷暖和高光层次发生了什么，再决定是否保留。

这是 Ying Wang 的 **filmic** 社区预设，不是徕卡官方配置，也不是对
M9、镜头或传感器的测量。它会给中性灰和黑白片染色，不能用来校正偏黄
的绿色。它与光谱模拟分开，默认关闭，不影响旧配方。关闭后不需要手动
还原曝光、曲线或其他调整。追求精度、导出高位深或比较胶片时请关闭。

## 在相机里试一卷

打开胶片抽屉，滑到 **Film Lab**，再点「徕卡仿色」。这是冲洗选项，
不是一款新胶片。亮起的 **LC** 标记跟随这次拍摄会话；换到其他分组后仍可
直接关闭。退出相机后再进入，默认关闭。输出不是 sRGB 时不会擅自切换色域。

取景和收片动画显示相机画面，不预演调色。要判断效果，请等到冲洗完成。
每张照片的开关在按下快门拍摄时独立记录，等待冲洗时改下一张不会追改前一张。
原始 JPEG 或 DNG 不套色。再打开原片，在编辑器里可以关闭仿色后重新导出。
只打开已冲洗的 JPEG 无法逆转 8 位量化。

## What runs

The source is [yingwang/filmic](https://github.com/yingwang/filmic/tree/219e30356cc80ae90e98d78be2af5da149d49116), pinned to
`219e30356cc80ae90e98d78be2af5da149d49116` ([MIT](https://github.com/yingwang/filmic/blob/219e30356cc80ae90e98d78be2af5da149d49116/LICENSE)).
The full copyright and permission notice is in [NOTICE.md](../NOTICE.md) and
the corresponding in-app notice. The production adaptation is
[FilmicLcStandard.kt](../app/src/main/java/com/argentroom/app/look/FilmicLcStandard.kt).

1. Use the existing hand-tuned
   [Leica_Standard / lc_standard](https://github.com/yingwang/filmic/blob/219e30356cc80ae90e98d78be2af5da149d49116/app/src/main/java/com/yingwang/filmic/lut/Styles.kt#L86-L102)
   **without refitting**. The channel gains are 1.02, 1, .96 and code offsets
   are +4, +1, −3. Apply saturation 1.02 and contrast 1.08 about 128.
2. Match the two opaque 8-bit boundaries of
   [LutProcessor.applyMatrix](https://github.com/yingwang/filmic/blob/219e30356cc80ae90e98d78be2af5da149d49116/app/src/main/java/com/yingwang/filmic/lut/LutProcessor.kt#L45-L100).
   Keep the 256-value power/roll table, including its truncation. No extra
   grain or cube is bound to this [style](https://github.com/yingwang/filmic/blob/219e30356cc80ae90e98d78be2af5da149d49116/app/src/main/java/com/yingwang/filmic/lut/Style.kt);
   the optional [adjustments](https://github.com/yingwang/filmic/blob/219e30356cc80ae90e98d78be2af5da149d49116/app/src/main/java/com/yingwang/filmic/lut/Adjustments.kt) default to identity.
   This is intentionally **not** a 16-bit approximation of that look.
3. The adaptation operates on the existing per-worker float bands, not a
   second full image or a third-party binary. Android's
   [ColorMatrix](https://developer.android.com/reference/android/graphics/ColorMatrix)
   channel mixing is fused into the band. The engine, spectral profile data,
   device white balance and pristine preview-cache buffer remain untouched.

It is an **8-bit, encoded-sRGB** display effect only. Other primaries and
linear exports bypass it rather than treating their floating-point values as
sRGB codes. A 16-bit sRGB file cannot restore precision lost to an enabled
8-bit look. The original shoulder can reduce highlights; a clipped white
is not preserved as 255. Do not use it to judge physical dye density, HDR
headroom or neutrality. The community look follows the existing global
grade and precedes local masks. The editor, magnifier, stock previews,
batch writer, native float writers and bitmap writers use the same grade.
The optional view-only GLES cube cannot carry the grade, so the normal
graded bitmap is used while selected. This does not switch off Vulkan
development or choose a cheaper noise or film algorithm. A naked engine
LUT export, like other application-side grades, does **not** include this
effect. The export artifact key includes a versioned ID only when selected.

## Source selection

The decision concerned one reusable, attributable community **algorithm**,
not a claim about every file in another project's repository. Examples of
other candidates checked at the indicated revisions:

| Source | Decision for this integration |
| --- | --- |
| [WatsonHS/chromalab](https://github.com/WatsonHS/chromalab/tree/d74a13033e4b4b05d46d06a6aae65911ee0bb5f4) | MIT alternative with its own style; not mixed into this preset. |
| [SystemTemp/fanhua-camera](https://github.com/SystemTemp/fanhua-camera/tree/50f1fe1341cf10070f765a39f4fc91a86179f5b7) | The code license alone did not establish redistribution rights for LUTs linked to an external app. No assets used. |
| [ghidgdsr/legendary-moment-linux](https://github.com/ghidgdsr/legendary-moment-linux/tree/bbb53bccb0a4c3a0a39f9dfa8c03f59dbac02a42) | Excluded reverse-engineered implementation and model data. |
| [LaowuENT/leica-m9-style-lut](https://github.com/LaowuENT/leica-m9-style-lut/tree/49b347fd5ca74a8746492adbed74621be8798e6b) | No clear grant for redistributing the proposed profile assets at this revision. |
| [Starship111-dyx/m9-simulation](https://github.com/Starship111-dyx/m9-simulation/tree/8ad3e5ae6b2f655899bf4551a4e2db4acc14780d) | No verified redistribution permission for the cube or font assets. |

No camera firmware, downloaded cube, vendor font, model, sample DNG,
user image or training data enters this recipe.

## Reproduce

```sh
./gradlew :app:testDebugUnitTest \
  --tests '*.FilmicLc*Test' --tests '*.ExportGrade*Test' \
  --tests '*.ExportCacheKeyTest' --tests '*.SpMaterialBrowserUiTest'
```

The Android oracle deliberately uses Canvas, ColorMatrixColorFilter and
the integer source curve rather than calling the production transform
to generate its expected values. The 256 greys and 65,536 chromatic inputs
exercise rounding, cross-channel mixing, shoulder behaviour and clipping.
On the host native-Skia run, 197,373 of 197,376 channel values matched
exactly, and three differed by a single 8-bit code. This does not measure
the speed or colour management of a physical phone.

These are compatibility tests against the source implementation, not a
measurement of a Leica camera.

## Cost of the display pass

This isolates one JVM worker running `ColorGrade.applyInPlace`. It does **not**
time the native engine, the rest of export, encoding, storage, a GPU or a phone.
The [45 observations](data/display_grade.csv) identify the implementation by
Git blob, not by device or Android ABI. The `abi` column counts method arguments:
8 before LC, 9 after LC. The execution host was shared Linux x86_64, JDK 21.
Each cell gives median **thread CPU / elapsed milliseconds** over five calls.

| Encoded sRGB, float RGB | Before | After, LC off | After, LC on |
| --- | ---: | ---: | ---: |
| 3840 × 2160, no other adjustments | 0.159 / 0.231 | 0.298 / 28.470 | 167.576 / 885.630 |
| 5856 × 3909, no other adjustments | 0.110 / 0.247 | 0.143 / 0.205 | 449.360 / 2405.655 |
| 3840 × 2160, saturation +12, vibrance −7, gamut +9 | 3525.886 / 4202.121 | 3368.789 / 17770.120 | 3483.344 / 18522.511 |

The LC-off buffers matched the earlier implementation byte for byte in all
three cases, including when the existing sliders were active. Turning LC on
produced deterministic, distinct output. With no adjustments, LC off is a
bypass: sub-millisecond timings include dispatch overhead, not a per-pixel
pass. The two builds ran at different times under sharply different CPU
contention. Wall time got worse in the graded run; these observations do
not establish a speedup or rule out a regression on Android.

### Reproduce the isolated comparison

Use two clean trees, the original `a3d8a0e` and this branch. In each run
`./gradlew -Pspk.abis=arm64-v8a :app:compileDebugKotlin`. Set `OLD` and
`NEW` to the absolute roots and `GRADLE_LIB` to the Gradle 9.6.1 `lib`
directory. The Java probe seeds identical float buffers (LCG 47), warms up
on 98,304 pixels, then alternates the order of LC on/off on the new method.
Buffer filling and SHA-256 are outside the measured call. Use Bash and a
fresh output directory; first check that the implementation blobs match.

```bash
set -eu
out=$(mktemp -d)
k=build/intermediates/built_in_kotlinc/debug/compileDebugKotlin/classes
for src in "$OLD" "$NEW"; do
  grade=$(git -C "$src" rev-parse HEAD:app/src/main/java/com/argentroom/app/look/ColorGrade.kt)
  cp="$out:$src/app/$k:$src/engine/spektra-core/$k"
  cp="$cp:$GRADLE_LIB/kotlin-stdlib-2.3.21.jar:$GRADLE_LIB/kotlinx-coroutines-core-jvm-1.10.2.jar"
  javac -encoding UTF-8 -cp "$cp" -d "$out" "$NEW/tools/quality/FilmicBandProbe.java"
  for params in '3840 2160 false' '3840 2160 true' '5856 3909 false'; do
    read -r w h sliders <<< "$params"
    java -Xms32m -Xmx128m -XX:MaxDirectMemorySize=400m -XX:ActiveProcessorCount=2 \
      -cp "$cp" FilmicBandProbe "$w" "$h" 5 "$sliders" > "$out/$grade-$w-$sliders.csv"
  done
done
echo "$out"
```
