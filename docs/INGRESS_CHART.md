# 同色不同码，同码不同色 · Testing a phone’s colour ingress

**不要直接把同一组 RGB 数值分别标记为 sRGB 和 P3，再要求两张照片输出相同。** 它们是不同颜色。看 A 与 B 的前三排，确认相同颜色能否进入同一条路径；再看 A 与 C 的前三排，确认不同的原色定义没有被忽略。最后看 B 最下排，找出绿色是在解码、胶片，还是显示阶段合并成一块的。测试图不含照片或 EXIF；请原文件传输，不要经聊天软件转码。

## Make the three files locally

From the repository root, with NumPy and Pillow built with LittleCMS:

```sh
python tools/quality/ingress_chart.py out/phone-colour
python tools/qa/portable_suite.py --init --pattern test_ingress_chart.py quality
```

Use a **new** directory. Default: 1536 × 1024, 6 × 4 tiles of 256 px, opaque
SDR RGB8. Hashes are saved beside the three PNGs. No images, manufacturer
profiles, platform fonts or device data are needed. `--tile 8` regenerates
the small B fixture used in [the host test](https://github.com/zy839971925-zyy/Argentroom/blob/c46a07b32623fa7517e3bfe65918f20255049c1d/java/com/argentroom/app/BitmapInputProfileTest.kt).
PNG compression can vary; compare decoded samples, not cross-version file bytes.

| File | Rows 1–3 | Row 4 |
|---|---|---|
| A-sRGB | Constructed grays, leaves, skin-like colours and saturates | Six identical sRGB greens |
| B-P3-matched | Same colours as A converted to Display P3, then rounded to 8 bits | Six **different** P3 greens, none at code 0 or 255 |
| C-P3-same-codes | A’s channel numbers, but with Display P3 primaries | Six identical P3 greens |

The converter derives each RGB→XYZ matrix from the published primaries and D65,
linearises before the change of primaries, then encodes. Each PNG embeds an
original ICC v4 matrix/TRC profile with an adapted D50 PCS and a Bradford
`chad` tag. Sources: [ICC.1:2022 §§7–10 and Annex G](https://www.color.org/specification/ICC.1-2022-05.pdf),
[CSS Color 4 §10.4](https://www.w3.org/TR/css-color-4/#predefined-display-p3),
[Android’s Display P3 definition](https://developer.android.com/reference/android/graphics/ColorSpace.Named#DISPLAY_P3).

The independent readback with Pillow + LittleCMS uses relative colorimetric
conversion to sRGB. It checks every triplet and allows at most one 8-bit
code from the analytical transform. On this run, **A ↔ B peaked at 2 codes**
over the first 18 tiles (including initial P3 rounding); **A ↔ C peaked at 57**.
All six of B’s bottom tiles became the *same* sRGB green in this conversion.
These describe the **fixture**. They are not tolerances for rendered film,
and the six colours need not survive an sRGB *display* transform.

## Use it on Android

1. Copy the files unchanged and check their hashes. Start without a preset,
   automatic metering, an extra white-balance move, optical diffusion, grain,
   glare or a tone curve. Keep film, paper, intent, EV and output profile
   identical. Record operating system, decoder path and render backend.
2. On Android 11+, wait for the settled preview, then export full size and
   reopen all three in the same colour-managed viewer. Record
   `bitmapProfile` and `ingress` **for each decode**, not just the requested
   profile. Some codecs convert before Argentroom can intervene. See the
   [ingress paths](FILM_LAB_VALIDATION.md#before-the-stock-wide-gamut-phone-photos).
3. Sample well inside each tile. A and B should be close over the first
   three rows; A and C should diverge on chromatic patches, not neutral
   grays. A film curve can amplify quantisation. If they disagree, isolate
   the decoded values before concluding that the stock is wrong.
4. B’s bottom row is a **pre-film** stress case. The RGB8 source codes and
   linear working-space values should be distinct on the profiled path.
   The generic sRGB fallback may already have lost them. Never infer this
   solely from an sRGB preview or screenshot. If the working values survive
   but the final colours converge, inspect the film and output gamut next.

This is not an HDR, HEIF, transparency, arbitrary ICC LUT or monitor calibration
test. Passing it cannot authenticate a physical film, a phone or a screen.
