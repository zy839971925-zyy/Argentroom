# 同点取样 · Reading the same spot twice

**先看照片，再看数字。** 同一片叶子变黄，可能是整幅画面的白平衡变了，也可能是某个通道顶到边界，或是显影、印片和扫描改变了不同波长的相对贡献。这个放大镜只回答一个问题：保持画面和大部分参数不动，右边的处理究竟把这个局部带到了哪里？

1. 从手机简洁模式的色彩，或专业模式的输出，打开 **用这张照片对比色彩**。左边保留当前设置，包括自定义组合。在 **右侧试用** 换一个路径，不会直接改动作品。注意，外面的「色彩路径」选择器会立即应用。
2. 左右拖动分界线看变化；打开 **同点取样**，轻点一块有纹理但相对均匀的叶面，避开反光和叶缘。用方向键或无障碍操作微移。**Δ 表示右减左**，不是与照片原色或实物的偏差。
3. 对典型叶绿，Δh 为负通常向黄色转，为正通常向青色转。ΔL* 不表示曝光挡数。回到一块接近中性的灰墙：Δb* 上升意味着往黄的方向移动，Δa* 上升意味着往红的方向移动。再看肤色。若某个通道已到 0 或 255，换一块没有触边的位置复核。
4. 不满意就收起，作品不变；满意再点 **应用**。也可以在支持的「绿叶试印」组合里用同样的方法比较相纸或印片。某些组合对草木有帮助，却会让脸色或灰阶偏离，不会自动替你换纸。

> 小样不显示颗粒。接近灰色时，极小的数值变化也会让色相角大幅跳动，因此主动留空。对比结果不能当作相机、扫描仪或显示器校准数据。

## A paired comparison, not a second editor

The phone desk exposes **Compare colour on this photo** under Colour in
Simple and Output in Pro. It is optional, uses the cached source and closes
on pause, source change or a revised edit. No pair is offered for a
monochrome film or a bypassed scanner. Eligibility of **Spectral fit**
depends on the active spectral settings. A missing, stale or mismatched
proof cannot be applied from the comparison.

- The left half retains the exact input/output intent combination, even a
  custom one. The right half substitutes only the two intent fields in the
  proof request: Classic, Balanced, Studio or Spectral fit. The main picker
  above the comparison, unlike the temporary right-hand picker, edits the
  picture immediately.
- A paper proof changes the medium according to the film/print pairing
  rules. Both use the current crop, finishing controls and local adjustments
  for that session. The process is deliberately small: up to 240 px on the
  long edge, no grain, 800T halation only if enabled. Check fine detail
  and the actual edge glow in the settled preview or export.
- Swipe to reveal either side. Enable **Sample the same spot**, tap a detail
  and nudge by 5% of the image width or height with the arrow keys or
  accessibility actions. Both plates are sampled at the same coordinates,
  even when one is hidden behind the other. Near an edge the entire 5×5
  sample is shifted onto the image. The ring is a location aid, not a
  measurement of the sample's diameter.

## How to read the four numbers

The readback uses the two preview bitmaps, not the composited screen.
The handle, ring and optional channel-limit marks never enter the calculation.
Only matched, opaque samples are accepted. Each patch is read as 25
eight-bit sRGB colours, linearised **before** averaging, converted to
CIE XYZ and then CIELAB with D65 white. The sign is always right minus
left. The result is not ΔE, a paper reflectance, a raw sensor value or
the D50 measurement used by the [print protocol](PRINT_MEASUREMENTS.md).

| Readout | Positive | Negative |
|---|---|---|
| ΔL* | lighter | darker |
| Δa* | towards red | towards green |
| Δb* | towards yellow | towards blue |
| Δh, for a small shift in green foliage | towards cyan | towards yellow |

Hue is the shortest signed difference of atan2(b*, a*) in degrees,
wrapped to [−180°, 180°). If either chroma is below 5 the angle is
omitted. A warning means at least one channel of one of the 50 sRGB
pixels reached 0 or 255. A wide-gamut image can hit such a limit in the
readback without clipping in its own colour space. A channel at a limit
is not proof of lost detail. Keep natural edges, highlights and strong
texture out of a colour comparison.

**Example, not a calibration.** Two flat test patches run in opposite
directions must reverse the sign of Δh; two neutral patches have no
reported hue. The [numeric tests](https://github.com/zy839971925-zyy/Argentroom/blob/c46a07b32623fa7517e3bfe65918f20255049c1d/java/com/argentroom/app/ProofPatchTest.kt)
also cover hue wrapping, partial transparency and mixed brightness.
The [paired desk tests](https://github.com/zy839971925-zyy/Argentroom/blob/c46a07b32623fa7517e3bfe65918f20255049c1d/java/com/argentroom/app/SpMaterialBrowserUiTest.kt)
exercise the actual controls with substituted plates. For render evidence
and remaining limitations, see [Film Lab validation](FILM_LAB_VALIDATION.md).
