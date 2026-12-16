# Films and papers

Argentroom offers **125 film profiles** and **13 print media** in this branch.
The [Film Lab group](FILM_LAB.md#the-twelve-materials) adds eight films, two papers
and two print films to the 117 + 9 original materials. Its eight alternate
development curves do not count as extra stocks. The catalogue includes
push-processed variants, derived profiles and silver stocks. The original contact sheet below covers 25 of them. See the [stock catalogue](../app/src/main/assets/silverphase/stock_catalog.json)
and [profile provenance](UPSTREAM_PARITY.md).

Changing film usually picks its intended paper. A preset can deliberately choose a different
one. A fresh editor with no saved default starts with Portra 400 and Supra Endura; selecting
Portra 400 from the catalogue pairs it with Portra Endura. Colour negatives can also print on
silver paper. Silver negatives use Multigrade rather than colour paper to avoid an orange cast.

**Two papers with the same dyes.** Select a colour negative, then Ultra Endura
or Film Lab [Lumen 40](REFLECTION_SUPPORT.md). In Pro → Print open the split
view. Drag it across a white wall, a face, or near-white clouds. Compare the
same photograph, not two box covers. The paper's neutral filter pack follows
the selection. This is a preview, not a measurement. Close to keep the
original or apply to change the paper. Direct scans, digital intermediate
and inverted slides do not offer this comparison.

## Try your own frame

<p align="center">
  <img src="images/darkroom/en-stocks.png" width="31%" alt="Film boxes with the picture icon to the left of Favourites">
  <img src="images/darkroom/en-proofs.png" width="31%" alt="The same street printed through 800T and C200">
  <img src="images/darkroom/zh-proofs.png" width="31%" alt="同一张夜景在 800T 和 C200 下的试片">
</p>

**Tap the picture icon beside the star.** The phone’s picker replaces visible packages with
small previews of your photo. Pause scrolling to let the next group appear. Tap the picture icon
again to return to the boxes. Only choosing a card changes the edit.

Compare colour and tone here, not grain or sharpness. These are quick proofs, not mini exports:
grain is skipped, and only 800T keeps halation if enabled. Check the full preview for the final
look. The picker uses the last settled source in memory. Cards without an available or compatible
proof keep their covers. No thumbnails are saved to Gallery.

**点星标旁的图片图标**，就能在手机上用自己的照片试胶片或相纸。滑动停下后，屏幕里的包装会陆续换成试片。
再点一次可切回包装，只有点选卡片才改变当前编辑。小图适合比较颜色和明暗，不用于判断颗粒或锐度。
试片省略颗粒；只有 800T 在光晕已开启时会保留光晕。没有可用试片时仍显示包装，不会把小图存入相册。

[Sample and render details · 示例来源与渲染设置](images/darkroom/README.md)

## One target, 25 profiles

[![Native CPU renders of the same synthetic scene through 25 film profiles](images/film-contact.png)](images/film-contact.png)

**Read left to right.** Compare the shadow on the white sphere, the boundary between the
orange wall and the sky, then the neutral ramp along the bottom. Frames 03–05 show Portra
800 and its push variants. Frames 12 and 24 pair 800T and Vision3 500T with the same print
stock. The bright arch makes the difference in highlight behaviour easy to spot.

**怎么看这张图？** 先看白球暗部，再看橙墙和天空交界的颜色，最后看底部灰阶。03 至 05 是
Portra 800 与两种增感版本。12 和 24 使用同一款印片，能直接比较 800T 和 Vision3 500T 在高光
边缘的差异。图中是固定曝光的合成测试场景，不是实拍样片，也不代表手机导出速度。

Each tile is a **native CPU Fast render**, not a mock filter or a physical calibration. The
target is sRGB, exposure is fixed, extended dynamic range is on with 4 EV of halation
headroom, and grain and glare are off. Negatives use the catalogue's target paper, including
neutral grade 2 for silver prints. The four slides use direct scans.

<details>
<summary>Reproduce the sheet and check all print combinations</summary>

Run from the repository root with Python 3.9+ and a C++17 toolchain. The chart and optional photo
checks also need Pillow. The chart uses DejaVu Sans and Mono.

~~~bash
python3 tools/quality/film_matrix.py --shipping --csv /tmp/film-routes.csv
python3 tools/quality/film_matrix.py --chart docs/images/film-contact.png
python3 tools/quality/film_matrix.py --headroom
~~~

The [diagnostic](../tools/quality/film_matrix.py) renders 193 film-to-paper combinations
and four direct slide scans in both Fast and Exact modes. It checks image ranges, neutral
patches and polarity, not full-image equivalence. The 36 deliberate slide-to-paper paths
produce negatives; direct scanning is the normal way to view a positive slide. This is
an optional developer check, separate from the release gates and phone benchmarks.

The optional `--headroom` run adds 24 flat-neutral 800T / Vision 2383 frames. It checks the
difference between zero strength and zero EV, and the response to 1, 2 and 4 EV. Flat targets
measure brightness, not the size of a halo at an edge. For a photographic comparison, see
[what to try with 800T](editing.md#what-to-try-with-800t).

</details>

<details>
<summary>Compare daylight and night scenes · 日景与夜景对照</summary>

To separate **overall brightness** from **light spreading across an edge**, add the
`--halo-edge` check. It compares red lift in rings around two synthetic lights with the
same 800T scene at zero strength, and includes Vision3 500T controls. The 32 renders
check a spatial response, not the physical radius of a real film halo.

~~~bash
python3 tools/quality/film_matrix.py --headroom --halo-edge
python3 tools/quality/film_matrix.py --shipping --photo /path/to/Oia.jpg --photo /path/to/HongKong.jpg
~~~

For the second command, install Pillow and supply either or both **unchanged original JPEGs**
from the [CC0 source table](images/darkroom/README.md#reference-photos).
The program does not download them. It checks the SHA-256 values before decoding.
Use `--jobs 1` to limit compilation. Photo results go to the terminal, not the stock-matrix CSV.

The CPU test averages complete squares of linear pixels: 9 × 9 for Oia and 5 × 5 for Hong Kong.
Centre-weighted metering and extended range were on. Grain and glare were off. Both Fast
and Exact produced 25 distinct RGB8 images **per scene** across the catalogue’s film + paper
or direct-scan routes.
Some look very similar. This tests the combinations, not film in isolation or visual equivalence
to a different renderer.

**800T → Vision 2383 · Fast · strength 1** · share of near-white pixels in this host run:

| Reference | 0 EV | 1 EV | 4 EV |
| :--- | ---: | ---: | ---: |
| Oia · 650 × 434 | 0% | 0% | 33.948% |
| Hong Kong · 542 × 509 | 0.019% | 0.248% | 2.181% |

Near-white means `255 × (0.2126 R′ + 0.7152 G′ + 0.0722 B′) ≥ 245` in encoded sRGB.
It is not a clipping count, a measure of halo size or a phone benchmark.
These inputs and settings differ from the smaller, glare-enabled in-app proof examples.

**白墙变亮不等于红晕变大。** 在这张日景里，高光余量从 4 EV 降到 1 EV 后，接近白色的像素
从约三分之一降到了 0%。夜景中的变化小得多。这两张图的结果不代表所有照片。
上面的合成光源测试另看亮暗交界的红色扩散，不拿白色面积代替光晕强度。

</details>

## Color negative

| Film | Light | Usual paper | Known for |
|---|---|---|---|
| Kodak Portra 160 | Daylight | Portra Endura | Low contrast, fine grain, natural skin |
| Kodak Portra 400 | Daylight | Portra Endura | The all-round portrait film, soft and forgiving |
| Kodak Portra 800 | Daylight | Portra Endura | Low light, more grain |
| Kodak Portra 800 (Push 1 / Push 2) | Daylight | Portra Endura | Portra 800 shot one or two stops under and pushed in development: more contrast and grain |
| Kodak Ektar 100 | Daylight | Portra Endura | Saturated colour and very fine grain, for landscapes |
| Kodak Gold 200 | Daylight | Portra Endura | Warm, nostalgic everyday film |
| Kodak UltraMax 400 | Daylight | Portra Endura | Punchy consumer film |
| Fujifilm Pro 400H | Daylight | Crystal Archive Type II | Cool, airy pastels |
| Fujifilm C200 | Daylight | Crystal Archive Type II | Fuji consumer colour, greens and blues |
| Fujifilm X-Tra 400 | Daylight | Crystal Archive Type II | Fuji consumer 400 |
| CineStill 800T | Tungsten | Vision 2383 | Derived from Vision3 500T, with adjusted backing and halation for bright edges |

## Cinema

Motion-picture negatives, printed on cinema print film by default.

| Film | Light | Usual print | Known for |
|---|---|---|---|
| Kodak Vision3 50D | Daylight | Vision 2383 | Finest grain, bright daylight |
| Kodak Vision3 250D | Daylight | Vision 2383 | Daylight all-rounder |
| Kodak Vision3 200T | Tungsten | Vision 2383 | Indoor and mixed light |
| Kodak Vision3 500T | Tungsten | Vision 2383 | Night and low light, the classic cinema look |
| Kodak Verita 200D | Daylight | Vision 2383 | Daylight cinema stock |

## Slide

These are positives: the film itself is the picture. A direct scan preserves its polarity.
A positive projected onto negative-print media instead inverts the scene. If an older recipe
looks like a negative, switch back to a **direct film scan** before changing exposure.

| Film | Known for |
|---|---|
| Fujifilm Velvia 100 | Very saturated colour and deep contrast |
| Fujifilm Provia 100F | Accurate, neutral colour |
| Kodak Ektachrome 100 | Clean colour with cool blues |
| Kodak Kodachrome 64 | Rich reds and the look of decades of magazines |

## Black and white

These print on Ilford Multigrade IV RC, where **Paper grade** sets contrast from
00 (softest) to 5 (hardest) while mid-grey stays put.

| Film | Known for |
|---|---|
| Kodak Tri-X 400 | Classic grain and contrast, street and documentary |
| Ilford HP5 Plus 400 | Wide latitude, pushes well |
| Kodak T-Max 100 | Very fine grain, smooth tones |
| Fujifilm Neopan 100 Acros II | Fine grain, deep blacks |

## Papers and print stocks

| Paper | Notes |
|---|---|
| Kodak Professional Portra Endura | The usual pairing for Kodak colour negatives, gentle contrast |
| Kodak Professional Endura Premier | Kodak's newer colour paper |
| Kodak Professional Supra Endura | Slightly more contrast and saturation |
| Kodak Professional Ultra Endura | The most saturated Kodak paper |
| Kodak Ektacolor Edge | Consumer lab paper |
| Fujifilm Crystal Archive Type II | The usual pairing for Fuji films |
| Ilford Multigrade IV RC | Black-and-white paper with grades 00 to 5 |
| Kodak Vision 2383 | Cinema print film, the theatrical look |
| Kodak Vision Premier 2393 | Cinema print film with deeper blacks and more saturation |

The "Known for" notes describe each stock's usual reputation, not a measurement. Try them on the same
photograph and compare the sky, skin and shadows before deciding.

## Six featured looks from the 125 presets

| Look | Film on paper | For |
|---|---|---|
| Portra 400 | Portra 400 on Portra Endura | Portraits |
| Gold 200 | Gold 200 on Ektacolor Edge | Everyday |
| Ektar 100 | Ektar 100 on Supra Endura | Landscapes |
| CineStill 800T | CineStill 800T on Vision 2383 | Night |
| Kodachrome 64 | Kodachrome 64 in Slide mode | Slide |
| Tri-X 400 | Tri-X 400 on Multigrade, grade 3 | Black and white |

Read the [exact preset values](PRESETS.md) to see what changes beyond the film itself.
