# Argentroom · Image notes / 图像说明

[Product page](https://zy839971925-zyy.github.io/Argentroom/) · [中文说明](../README.zh-CN.md) · [English](../README.md)

## Photographs / 实拍样片

The project author supplied the wet street (rain, tungsten, velvia), pavilion (pond, c200) and window print. The two dawn treatments are full edits of one frame. The C200 and 800T borders change the framing. The comparison demonstrates creative choices, with no claim of matched exposures or physical calibration.

清晨湿路保留原图、CineStill 800T 和 Velvia 100 两种成片。水榭保留原图和 C200 成片。两组由项目作者提供，按原构图制作网页副本并移除文件元数据。片边和其他参数也会影响对照。

- Lake and slide / 湖泊对照图 — [First Light, v1.4.1](../docs/releases/v1.4.1.md). The legacy resource filename still refers to 800T. The current guide uses Velvia 50.
- Editor panels / 编辑器 — [Compose examples, test conditions and photo attribution](../docs/images/darkroom/README.md). WebP copies for this page.
- The light table, emulsion layers, developing tray and amber triptych are AI-assisted illustrations. 透光台、感光层、显影盘和琥珀色三联图均为 AI 辅助概念插画，不作模拟结果或显微照片使用。

## Film catalogue / 胶片图鉴

[Full sheet](125.webp) · [Preview](overview.webp) · [Source catalogue](../app/src/main/assets/silverphase/stock_catalog.json) · [Artwork record](../app/src/main/assets/legal/silverphase/ARTWORK.md)

The illustrated sheet scales and arranges packaging from [Silverphase v1.2.5](https://github.com/akinal5765-byte/Silverphase) by akinal5765-byte and contributors. Adaptations of that artwork retain [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/). Argentroom [package studies](../docs/FILM_PACKAGE_ART.md) retain GPL-3.0-only. Marks belong to their owners.

图鉴由项目原有的 125 款包装图排版生成，网页提供 3600 × 4800 与 1350 × 1800 两个 WebP 版本。原包装经缩放和排列，Silverphase 相关改编沿用 CC BY-SA 4.0，项目自绘部分沿用 GPL-3.0-only。增感、衍生和实验配置分别计数。

## Interactive darkroom / 互动暗房

- `stills/coast.webp`, `stills/train.webp` and `stills/summer.webp` are AI-generated editorial illustrations. The signal lights use a visual overlay to illustrate halation. The stills do not document the output of a specific film profile. 封面和信号灯为 AI 辅助示意。实拍与引导对照沿用原文件，放大镜只放大现有像素。
- `stock/` mirrors the unchanged WebP files selected from [covers](../app/src/main/assets/silverphase/covers) and [package studies](../app/src/main/assets/silverphase/package-studies). Both Portra 800 push variants use the parent image. See the artwork credits above. [Silverphase artwork notice](../app/src/main/assets/legal/silverphase/ARTWORK.md).
- `catalog.js` joins the [material catalogue](../app/src/main/assets/silverphase/stock_catalog.json) and [Chinese field notes](../app/src/main/assets/silverphase/stock_field_notes.json) with five synthetic sRGB samples from [stock-chips.csv](../docs/data/stock-chips.csv) where available. For each of 103 color profiles, the columns are neutral gray, pine, leaf, emerald and yellow-green. [Generation method](../tools/quality/stock_chips.py).
- The relative sensitivity curves in `room.js` are adapted from Andrea Volpato’s [spektrafilm](https://github.com/andreavolpato/spektrafilm), © 2026 Andrea Volpato, via [the bundled 800T profile](../engine/spektra-core/src/main/assets/spektra/profiles/cinestill_800t.json). Adaptation and original data are licensed under [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/). [License and attribution](../app/src/main/assets/legal/spektrafilm/SPEKTRAFILM_LICENSE.txt). Each of the three log sensitivity channels was converted to linear values at 81 wavelengths, normalized to its own maximum and rounded to 0.01%. It illustrates a profile, without the engine’s adaptive weighting.
- The header mark was redrawn for the website. The favicon uses [the project icon](../docs/brand/argentroom-icon.png). Cormorant Garamond, DM Mono, DM Sans and Noto Serif CJK SC are locally hosted subsets. Their SIL Open Font License notices are in [type](type/).

## Darkroom guide / 暗房手册

[Interactive guide](https://zy839971925-zyy.github.io/Argentroom/guide.html) · [PDF](Argentroom-Guide-zh.pdf) · [Source](guide.html)

The plots on pp. 13–14 in the PDF and the corresponding interactive figures in `guide.js` adapt the [800T profile](../engine/spektra-core/src/main/assets/spektra/profiles/cinestill_800t.json) from [spektrafilm](https://github.com/andreavolpato/spektrafilm), © 2026 Andrea Volpato, under [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/). The derived data and figures retain that license. Log sensitivity is linearized and peak-normalized per layer to 0.01%, and the 256 density triples are rounded to four decimal places, with linear interpolation for the pointer. Page 10 summarizes [foliage.csv](../docs/data/foliage.csv). Photographs, conceptual images, artwork, app UI, and type follow the credits above. PDF images are resized and JPEG encoded for distribution.
