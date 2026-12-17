# Editing a frame

Start with the scene, choose a film and then adjust the print. Change one thing at a time so that
you can tell which control produced the difference. The darkroom shows shorter stage names on
compact screens.

## A first pass through the controls

| Stage | What to do first |
| :--- | :--- |
| **Camera** | Set exposure and white balance for the subject. Decide whether a highlight should keep texture or go white. |
| **Film** | Pick a stock and format. Compare a daylight-balanced negative, a tungsten stock and a silver film. |
| **Development** | Inspect the response of bright and dark areas. Start at the stock defaults before changing the curve or grain. |
| **Color Print** | Choose a print medium and adjust its exposure and filtration. For silver film choose a Multigrade contrast grade. |
| **Scan** | Set output colour and judge contrast in the target viewing space. Direct film scans skip the print. |
| **Composition** | Straighten and crop the photograph. Check the actual edges after rotation. |
| **Film Edge** | Add a rebate or border if it serves the photograph. Check the frame in the export format you intend to use. |

Some tools depend on the input, route or selected film. A paper setting cannot alter a direct
film scan. A RAW-only control cannot restore sensor data to a JPEG.

## Work on a small screen

Scroll inside **More Tools** to reach the last controls. With large text or an open keyboard,
the phone editor gives the photo what space it can after reserving a full row of controls.
The histogram can move beside a narrow preview or step aside to keep the photo, status and
folder counter readable. Turning it off does not change the fit. Close the filmstrip by
tapping the frame number again. [See the layout example](images/darkroom/README.md#small-screen).

In **Film** or **Print**, search by name, speed, light balance or type. You do not have to
insert spaces on a Chinese keyboard: `富士反转100`, `灯光800T`, `实验室石英25`, and `徕卡仿色预设`
are valid queries. On the print shelf, `电影正片` (print film) and `相纸` (paper) describe different
materials. Search stays within your current filter and never loads a result by itself.

## Compare before you commit

Tap **Compare Original**. The original is on the left, the edit on the right. Drag the divider
through a high-contrast edge. On the phone, hold the same toolbar button to see the whole
original and release to return to your split.

If there’s enough space below the picture, **Preview detail** shows two close-ups of the same
point. Tap or drag on the picture to choose that point. Try **2×** for a cheek beside a window
or **4×** for the edge of a letter on a neon sign. Tap the detail heading to collapse it. With
a keyboard, use the arrow keys on the divider. Screen readers can adjust the split and move
the detail up or down from its heading.

These are magnifications of the two loaded previews, not new full-resolution renders. For
a final check of fine grain, leave comparison and inspect the export at its actual pixel size.
If a short window or open panel leaves no room, the ordinary divider still works.

Use Undo and Redo to test one decision at a time. A saved version lets you keep another treatment
without duplicating the source photograph.

## What to try with 800T

1. Choose **CineStill 800T** and a **Vision 2383** print. A preset sets more than the stock:
   if the two look different, compare their exposure and highlight settings.
2. Find a bright edge against a dark surround. By day, try a reflection in a window or the lit
   side of a white car against shade. At night, try lettering on a dark sign.
3. Open **Film → Halation → Follow film**. Set **Highlight headroom** to **0 EV** and compare
   halation off and on. Reflected light can still spread around a bright edge at 0 EV.
4. With strength above zero, tap **1 EV** for broad, bright areas, then try the **4 EV** default
   on small lamps. The ruler also accepts intermediate values. The shortcuts change only
   headroom. They do not choose a stock, apply a preset or switch the export quality.
5. For a cool cast in daylight, try **Balance to film’s light**. It changes the lighting
   adaptation of this tungsten-balanced stock, not the presence of halation.

**Why can the first step change a whole wall?** Any positive strength applies the full
headroom you selected. Strength sets the reflection, while headroom estimates extra light near
clipped highlights before exposing the film. It can brighten large areas, but it cannot
recover detail the camera never recorded. At zero strength, the back reflection and this
extra light are off. Scatter can still soften the picture.

**白天拍 800T**：先找玻璃反光与阴影的交界。进入 **胶片 → 光晕 → 跟随胶片**，把高光
余量设为 **0 EV**，开关光晕看反光边缘。白墙或天空太亮时试 **1 EV**，夜间小灯可试
默认的 **4 EV**。光晕强度只要大于零，设定的余量就会完整生效；把强度调到零，背层
反射和额外的高光提升才会一起关闭。独立的散射仍可能让画面变柔。

A daylight-balanced film may look unchanged when a daylight scene is already neutral. Compare
two different stocks or print media to test film selection separately from white balance.

## Compare highlights on this photo

On the phone, open **Film → Halation → Follow film** with 800T and a strength above zero.
Wait for the preview to settle, then tap **Compare highlights on this photo**.
The **three buttons inside the comparison** switch between drafts. Only **Use** changes
the edit. The shortcuts outside the comparison apply immediately.

**Daylight · 日光**　4 EV → 1 EV

<p align="center">
  <img src="images/darkroom/800t-oia-4.png" width="43%" alt="Daylight at 4 EV: neighbouring white walls merge into a bright area">
  <img src="images/darkroom/800t-oia-1.png" width="43%" alt="The same frame at 1 EV: shaded faces and roof lines separate">
</p>

Watch the shaded side of the wall, not the sky. At 1 EV the white buildings are easier
to tell apart. The heading still says **4 EV**: that’s the value the editor will keep if
you cancel.

**Night signs · 夜间灯牌**　1 EV → 4 EV

<p align="center">
  <img src="images/darkroom/800t-hong-kong-1.png" width="39%" alt="夜间 1 EV：留意画面中间灯牌的蓝底和红字">
  <img src="images/darkroom/800t-hong-kong-4.png" width="39%" alt="同一张照片的 4 EV 试片：发光字更亮，周围仍有暗部">
</p>

在手机上选择 800T，进入 **胶片 → 光晕 → 跟随胶片**。把光晕强度调到零以上，等主预览稳定后点
**用这张照片对比高光**。先看上面白墙的阴影，再看夜景中央的灯牌。对比框里的三张小样只供预览，
点「应用」才会写入；点「取消」会保留原来的值，包括自定义余量。对比框外的快捷按钮则会直接生效。

These [host-rendered examples](images/darkroom/README.md) use the same 800T and Vision 2383
settings for each pair. The small, grain-free drafts compare brightness. Check the main
preview for the shape of the halo. 这些无颗粒小样用来比亮度，光晕边缘请看主预览。

## History and framing

Hold **Undo** or open the history list from the phone menu. The outlined dot
with a solid centre marks the current frame. Newer steps above it are still
available through Redo. Select any reachable row to restore that state. The
list opens at your current step, not at the most recent one.

- Opening the list previews the position of an unfinished crop. Dismiss it and
  you are still editing that crop. A new edit replaces the old redo branch
  when recorded. A move to another step can also commit the draft to that branch.
- With the crop tool open, a **single tap** on Undo discards the draft first.
  For a return trip, choose an earlier entry in the **history list** instead.
  Redo can then restore the crop, within the history depth and memory limits.
- A quarter turn rotates the framing and local mask geometry together. A drag
  changes the draft on release, not when interrupted by a cancelled gesture.

**试一次。** 拖动裁剪框，松手，先不要退出裁剪。长按「撤销」，空心圆中有
实心点的那一行是当前状态。只想看步骤就收起列表。想回看上一个构图，点选
它，再用「重做」回来。不要在裁剪工具里短按「撤销」来做这次对比：短按会
直接丢弃还没提交的裁剪。过旧或过大的历史记录可能会被清理。

## Local adjustments and reuse

Masks let you adjust selected parts of an image. Gradient and radial masks work well for broad
lighting changes; colour and tone limits can refine the selection. A skin mask runs locally
with the bundled segmentation model. Inspect the mask edge and use moderate opacity around hair
and fine detail.

**Try a pool of light.** Add a radial mask and adjust its exposure slightly.
Choose **Position on photo** and pull an edge handle to make it elliptical.
Adjust the two radii one at a time, then rotate the axes. The angle acts in
normalised image coordinates, not in display pixels. Select **Use X radius for
both axes** only when you want to copy one radius to the other. Matching
normalised radii do not make a circle on a non-square photograph.

**不用拖动也能定位。** 在「蒙版 → 在照片上定位」中，读屏操作可把蒙版向
上下左右移动，每次移动画面对应边长的 2%，靠边时自动缩短。渐变的两个端点
一起移动。改变位置后可选「恢复已保存的位置」。回到蒙版面板，还能分别调整
椭圆两轴和角度，或者按坐标精调渐变端点。

A recipe preserves editing choices. A LUT is a colour transform: it does not carry the exact
grain pattern, halation, crop or local masks. Export a rendered image when another person needs
to see the finished treatment.

[Film and paper guide](films-and-papers.md) · [Export options](exporting.md) · [Common questions](faq.md)
