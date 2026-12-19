![Argentroom · daylight, dusk, tungsten](docs/brand/darkroom.svg)

<h1 align="center">Argentroom</h1>

<p align="center">
  <strong>A photographic darkroom for Android</strong><br>
  Keep the negative. Make as many prints as you like.
</p>

<p align="center">
  <a href="https://github.com/zy839971925-zyy/Argentroom/releases/latest"><strong>Download APK</strong></a>　·　
  <a href="docs/getting-started.md">Quick start</a>　·　
  <a href="#image-pipeline">Image pipeline</a>　·　
  <a href="#build-from-source">Build</a>　·　
  <a href="README.zh-CN.md">简体中文</a>
</p>

<p align="center">
  <img src="docs/images/darkroom/en-gallery.png" width="24%" alt="Library">
  <img src="docs/images/darkroom/en-stocks.png" width="24%" alt="Film selection">
  <img src="docs/images/darkroom/en-film.png" width="24%" alt="800T halation">
  <img src="docs/images/darkroom/en-compare.png" width="24%" alt="Compare Original and paired preview detail at 4×">
</p>

<p align="center"><sub>Library　/　Film stocks　/　800T halation　/　Detail comparison　·　<a href="docs/images/darkroom/README.md">Earlier Compose renders and image credits</a></sub></p>

Start with a street at dusk. Develop the frame with 800T and follow the red fringe around a shop sign. Switch to Tri-X and use paper contrast to separate a silhouette from the street. Argentroom keeps the recipe separate from the source, so you can return to the same negative for another print.

[**125** film profiles · **13** print media](docs/films-and-papers.md)　/　[**125 built-in presets**](docs/PRESETS.md)　/　[Release history](https://github.com/zy839971925-zyy/Argentroom/releases)

## Your first print

Download the signed APK under **Assets** on the [official Release page](https://github.com/zy839971925-zyy/Argentroom/releases/latest). Use an **ARM64 system running Android 7.0 (API 24) or later**. You can skip setup permissions and open a single frame with the system photo picker.

1. **Choose a frame.** Open a familiar photograph or tap to meter and shoot in the app. LibRaw decodes supported RAW and DNG files. The finder shows the scene. Development starts after capture.
2. **Try a film.** Tap the picture icon beside the star to replace film boxes with small proofs of your photo. Check grain in the larger preview. Selecting a film can change the paper, so check both labels before comparing stocks.
3. **Inspect one detail.** Drag the **Compare Original** divider across hair, foliage or lettering. When space permits, use **Preview detail** at 2× or 4×. Start in Simple for light and framing, then switch to Pro for curves and masks. Your edits carry over.
4. **Save a print.** Export a new file. When the gallery recognises a camera print, choose **Edit original** to develop the retained source again without applying contrast and grain twice.

[Camera and negatives](docs/CAMERA_DRIVE.md) · [Editing and history](docs/editing.md) · [Proofs](docs/films-and-papers.md#try-your-own-frame) · [FAQ](docs/faq.md)

> **Local processing and updates**  
> Editing requires no account or connection. The default offline build strips update permissions. Official GitHub builds can check online for updates, with optional daily checks and advance downloads. Android asks before installation. Upgrades require a matching signature and higher version code. Test builds can use a different key. Back up originals and edits before uninstalling, which clears private app data. [Update details](docs/releases/v1.3.10.md)

## Choose a film for the light

| Scene | Film and print | Change one thing |
| :--- | :--- | :--- |
| Window portrait | Portra 400 · Portra Endura | Keep the negative and switch to Supra Endura. Follow the light across the cheek, then check the white wall. |
| Hard afternoon light | Tri-X 400 · Multigrade | Move from grade 2 to 3. Can you still see the weave of fabric in shadow? |
| Neon after dark | CineStill 800T · Vision 2383 | Toggle halation. Watch the dark wall just outside the letters. In daylight, try a sunlit reflection in glass. |

<details>
<summary><strong>Open the contact sheet · One scene, 25 films</strong></summary>

![One synthetic scene rendered with 25 film profiles](docs/images/film-contact.png)

Compare **12 · 800T** and **24 · Vision3 500T**. Both use Vision 2383. Look at the rim of the sun, then the sky farther away. This [synthetic target](docs/films-and-papers.md#one-target-25-profiles) compares models. Calibration against real film would require a matched physical reference.

</details>

### Three ways to adjust exposure

- **Camera exposure** changes the signal recorded at capture. If the window is blowing out, start with compensation in the metering menu.
- **Film exposure** changes the light reaching the modelled emulsion. Automatic print compensation can hold mid-grey steady while skin and highlights change.
- **Print brightness** lifts the finished picture when the negative already looks right. [Compare exposure brackets](docs/LIGHT_BRACKETS.md) on your own photo.

## Film Lab

<details>
<summary><strong>Open the field guide · Sampling, development, slides and paper white</strong></summary>

**Try the same trees two ways.** Keep the exposure, stock and paper fixed.
In **Colour path**, compare **Classic** with **Balanced**. Check the neutral
parts of the frame before judging the leaves. On tungsten stock, check for
an extra amber filter. The [technical notes](docs/FILM_LAB.md) explain when
a colour shift is intentional and what cannot be inferred from RGB.

**Measure the same leaf.** In the phone editor, open **Compare colour on
this photo**. Drag the divider, then turn on **Sample the same spot**.
Tap a leaf, a wall, then a face. [Read the four numbers](docs/PLATE_LENS.md)
before applying the right-hand choice. Close it to keep the original edit.

**Try a different print, not a global hue correction.** In Balanced, try
800T with 2383 and open Foliage comparison. Switch the print medium while
watching both leaves and skin. [The proof table](docs/data/foliage.csv)
shows where this helps and where it does not.

**Keep the paper and change the developer.** In **Pro → Development →
Compare DIR strength**, compare 100% with 75%. A small move away from yellow
can come at the cost of duller leaves or darker shadows. [What changes in
the negative](docs/DEVELOPMENT_PROOF.md) and why one new default cannot
solve this for every stock.

**Check the whites.** In the split view for a paper or 800T halation
comparison, turn on **Mark channel limits**. Amber means at least one
channel reached 255, ice blue means one reached 0. These are values in
the small preview, not a verdict about detail in a RAW file or the export.
The stripes never become part of the image.

**Trace a material.** Open the current film or print curves. Select
455, 525 or 665 nm to line up sensitivity and dye density; compare the
negative base separately. Try [Prism 64](docs/OPTICAL_SUPPORT.md): its
four violet samples are marked as estimates. The original Kodachrome
profile is still available unchanged.

**Compare one variable.** Direct-scan Kodachrome 25 or 64, then open
**Film → Compare the two slide models**. Check a sunlit wall against
[Quartz](docs/SLIDE_TRANSMISSION.md#4-quartz-25), or white and green
against [Prism](docs/OPTICAL_SUPPORT.md). Drag to compare. Only **Apply**
changes the film; neither model replaces an existing stock.

**Look at the paper white.** With a colour negative, select Ultra Endura or
[Lumen 40](docs/REFLECTION_SUPPORT.md) in Pro → Print. Wipe across a face
and a bright wall. Lumen is a separate, lighter-base study with its own
printer lights, not a silent change to Ultra.

**Try one community preset.** In the editor or camera choose **Film Lab →
Leica style**. It scans Provia 100F and applies the
[Ying Wang / filmic adaptation](docs/COMMUNITY_DISPLAY.md). Select ordinary
Provia 100F to compare the same white wall without that grade. Other film
selections clear the effect. It is an unofficial 8-bit sRGB preset, not
a measured film stock, a Leica calibration or a cure for yellow greens.

**Develop a cinema negative.** In the film browser select **Film Lab → Double-X
5222** and pair it with **Silver Print 2302**. Keep the print at 5:00, then
compare the D-96 negative at 4:00, 6:30 and 12:00. These are different
sensitometric curves, not a contrast slider. [Twelve experimental materials](docs/FILM_LAB.md#the-twelve-materials)
sit beside the original 117 films and nine print media. Experimental options
in source may not yet be in the latest signed release.

[Green contact strip](docs/images/stock-plate.svg) · [Per-film colour table](docs/data/colour-audit.csv) · [Matched tests, limitations and phone protocol](docs/FILM_LAB_VALIDATION.md)

</details>

## Image pipeline

**Why does the wall beside a neon sign turn red?** A 3D LUT maps a pixel using its RGB value alone. Two identical dark pixels get the same result even if only one sits beside a neon tube. Halation depends on the distance to a bright source. Argentroom combines a model of the material with operations that sample the surrounding image.

```mermaid
flowchart TD
  A["Camera or gallery"] --> B["Linear RGB"]
  R["RAW / DNG"] --> L["LibRaw"] --> B
  B --> F["Spectral estimate and film exposure"]
  F --> D["Development and density"]
  D --> E["Enlarger and filtration"] --> P["Paper or print film"] --> S["Scan"]
  D -->|Direct scan| S
  S --> O["Grade, masks and output"]
  B -->|Scene-linear input| T["32-bit float TIFF"]
```

1. **RGB to exposure.** Many spectra can produce the same RGB triplet. The engine estimates a plausible distribution of light and evaluates the emulsion’s sensitivity across wavelengths. Detail clipped out of a JPEG stays lost.
2. **Exposure to density.** Characteristic curves shape the shadows, midtones and highlights. Colour materials use dyes and interactions between layers. Silver stocks use neutral channels. Scattering, back reflection and grain affect local structure.
3. **Negative to paper.** Filtered enlarger light passes through the negative onto a medium with its own response. Changing paper can shift contrast, base white and colour. A direct scan skips this stage, a useful route for slides.
4. **Density to file.** The scanner converts density back to colour. The app handles grading, masks, framing and output conversion. Save a recipe to carry editing parameters. A `.cube` or CLF samples the colour transform alone, leaving out spatial halation and stochastic grain.

[Model notes](docs/how-it-works.md) · [Profile provenance](docs/UPSTREAM_PARITY.md) · [Input colour tests](docs/INGRESS_CHART.md)

### Highlight headroom on 800T

The 800T profile adapts Vision3 500T with a different backing and halation model. It has no independent 800T spectral measurement. If a white wall washes out in daylight, keep strength fixed and reduce **Follow film** headroom from the default **4 EV** to **1 EV**. Recorded highlights can still glow at 0 EV. Zero strength turns off both back reflection and the extra boost.

| Near-white pixels · Fast / Vision 2383 / strength 1 | 0 EV | 1 EV | 4 EV |
| :--- | ---: | ---: | ---: |
| Oia by day · 650 × 434 | 0% | 0% | 33.948% |
| Hong Kong at night · 542 × 509 | 0.019% | 0.248% | 2.181% |

The same three-stop reduction affected much more of the daylight frame. These CPU tests count pixels whose weighted encoded sRGB luma reaches 245/255. The percentages tell us neither halo radius nor RAW clipping. [Reproduce the comparison](docs/films-and-papers.md#one-target-25-profiles) · [Investigate dark rims](docs/HALATION_RIMS.md)

## Export and performance

| Goal | File | Considerations |
| :--- | :--- | :--- |
| Share a print | JPEG · sRGB | Lossy. Ultra HDR JPEG requires Android 14+ and an sRGB base. Playback depends on the viewer and display. |
| Save losslessly | 8-bit PNG | The default. Fine grain can increase file size. |
| Retouch further | 16-bit PNG / TIFF | More tonal precision for subsequent grades. |
| Keep floating-point results | Rendered TIFF 32F | Includes the film look. Use a float-aware editor. |
| Develop elsewhere | Scene-linear input TIFF 32F | Bypasses film simulation. Keeps input primaries without an embedded ICC profile. |

**Fast and Exact select the computation.** The editor runs Fast on a bounded linear preview. Export starts from the full-resolution source. Fast can fuse printing and scanning into a lookup table. Choose Exact in the export sheet for a slower CPU reference path that uses double precision where parity requires it. Grain patterns and small colour differences can change. The preview stays in Fast.

**CPU and Vulkan determine where it runs.** Fast can dispatch suitable work to a compatible GPU. Driver support, memory limits and recipe choices can keep a stage on the CPU. Some noise recipes deliberately run the film stage on the CPU to avoid round trips. Eligible large exports share exposure and halation results across bands before adding grain. With less memory, bands can recompute them independently.

**Where did the time go?** After a single save, open **Settings → Diagnostics and error logs → Show breakdown**. Separate reading, rendering, encoding and writing. Reusing a saved file tells you little about fresh render time. [Formats and metadata](docs/exporting.md) · [800T band tests](docs/PERF_EDGE_EXPORT.md) · [Phone timing protocol](docs/RELEASE_CHECKLIST.md#measure-a-phone)

## Build from source

Use JDK 21, Android SDK platforms 37.0 and 36, Build Tools 36.0.0, NDK 28.2.13676358 and CMake 3.22.1. The first build needs network access for dependencies. Check the [Gradle configuration](app/build.gradle.kts) and [CI workflow](.github/workflows/build.yml) for current pins.

```bash
git clone https://github.com/zy839971925-zyy/Argentroom.git
cd Argentroom
./gradlew :app:assembleDebug -Pspk.abis=arm64-v8a
```

Find the debug APK in `app/build/outputs/apk/debug/`. Substitute `x86_64` for a matching emulator. Use Releases for signed production builds.

### Source map

- **[`:app`](app)** — Kotlin and Jetpack Compose coordinate capture, editing state, recipes and exports. [1.3.14](docs/releases/v1.3.14.md) uses Material 3 throughout. The developing tray animation affects only the UI.
- **[`:lib:libraw`](lib/libraw/README.md)** — Decodes supported RAW files into linear ProPhoto RGB.
- **[`spektra_jni.cpp`](engine/spektra-core/src/main/cpp/spektra_jni.cpp)** — Passes interleaved float32 RGB in direct buffers between Kotlin and C++, avoiding per-pixel JNI calls.
- **[`:engine:spektra-core`](engine/spektra-core)** — Under `src/main/cpp/`, start with `runtime/stages` for orchestration, `model` for photographic maths, `kernels` for numeric primitives and `gpu` for Vulkan.

<details>
<summary><strong>Checks and release preparation</strong></summary>

```bash
bash tools/ci/source_checks.sh
./gradlew :app:testDebugUnitTest :app:lint
bash tools/parity/run_engine_parity.sh
SPK_GPU_VALIDATE=1 bash tools/gpu_gates/run_gpu_gates.sh
```

Source checks require Python 3.11+. CPU parity tests use each fixture’s oracle tolerance. They establish numerical agreement within the tested model. They cannot certify film accuracy or phone performance. GPU checks need a Vulkan environment. Look for `engaged=1` in the log.

[Release preparation](docs/RELEASE_PREPARATION.md) produces one ARM64 candidate. Protected signing consumes that preparation run ID on the same main commit. Optional cross-commit reuse applies only to LibRaw qualification evidence. The candidate stays bound to its commit.

</details>

[Documentation](docs/README.md) · [Technical index](docs/EXECUTION_INDEX.md) · [Maintainer guide](docs/MAINTAINERS.md) · [Contribute](CONTRIBUTING.md) · [Report an issue](https://github.com/zy839971925-zyy/Argentroom/issues/new/choose)

---

## Credits and license

Argentroom is an independent derivative. It is not affiliated with or endorsed by the upstream
projects or the owners of the film trademarks.

> **Spektrafilm for Android** by **Akshay Sharma** — <https://github.com/thetechgeekko/Spektrafilm-android>
>
> Film modeling powered by **spektrafilm** (Andrea Volpato) — <https://github.com/andreavolpato/spektrafilm>

The darkroom interface, film art and reference behaviours draw on
[Silverphase](https://github.com/akinal5765-byte/Silverphase) v1.2.5 by akinal5765-byte and
contributors. Thanks to [SpektraLab](https://github.com/JamesQiu2005/SpektraLab),
[SpektraLab-Android](https://github.com/SAINTTaiYi/SpektraLab-Android),
[colour-science](https://www.colour-science.org/), [LibRaw](https://www.libraw.org/),
Google Material Symbols and the [pixls.us](https://pixls.us) community.

Combined application: [GPL-3.0-only](LICENSE). Preserve both attribution lines above. Profile data, LUTs and film art
include CC BY-SA 4.0 material. Bundled fonts are under the SIL Open Font License.
See [third-party notices](NOTICE.md) and the [licensing record](docs/LICENSING.md).
