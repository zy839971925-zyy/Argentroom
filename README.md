![Argentroom · daylight, dusk, tungsten](docs/brand/darkroom.svg)

<h1 align="center">Argentroom</h1>

<p align="center">
  <strong>A photographic darkroom for Android</strong><br>
  One negative, as many prints as you like
</p>

<p align="center">
  <a href="https://zy839971925-zyy.github.io/Argentroom/"><strong>Explore the product</strong></a>　·
  <a href="https://github.com/zy839971925-zyy/Argentroom/releases/latest"><strong>Download APK</strong></a>　·
  <a href="docs/getting-started.md">Quick start</a>　·
  <a href="#image-pipeline">Image pipeline</a>　·
  <a href="docs/DARKROOM.md">Technical guide</a>　·
  <a href="#build-from-source">Build</a>　·
  <a href="README.zh-CN.md">简体中文</a>
</p>

Shoot, develop and print photographs on Android. Argentroom brings film selection, development, printing and scanning into one open-source darkroom. Start with a JPEG from your gallery or a supported RAW or DNG. Keep the original and revisit the recipe whenever you want a different print.

[**125** film profiles · **13** print media](docs/films-and-papers.md)　/　[**125 built-in presets**](docs/PRESETS.md)　/　[Release history](https://github.com/zy839971925-zyy/Argentroom/releases)

**Native development previews:** [iPhone/iPad](platform/apple/README.md) · [Harmony/OpenHarmony](platform/harmony/README.md). These are independent engineering targets, not additional signed releases.

## Through the Argentroom viewfinder

**REDMI K80 Ultra · captured directly in Argentroom**

Four real photographs supplied by the repository owner, taken with the in-app
camera rather than generated images or controlled laboratory benchmarks.

<p align="center">
  <a href="docs/images/camera-samples/late-afternoon.webp"><img src="docs/images/camera-samples/late-afternoon.webp" width="47%" alt="Long shadows at late afternoon"></a>
  <a href="docs/images/camera-samples/metro-exhibit.webp"><img src="docs/images/camera-samples/metro-exhibit.webp" width="47%" alt="Metro exhibit"></a>
</p>

<p align="center">
  <a href="docs/images/camera-samples/sunset-platform.webp"><img src="docs/images/camera-samples/sunset-platform.webp" width="47%" alt="Sunset through a platform"></a>
  <a href="docs/images/camera-samples/blue-sky.webp"><img src="docs/images/camera-samples/blue-sky.webp" width="47%" alt="Architecture against a blue sky"></a>
</p>

<p align="center"><sub>Real photographs · no added grading or crop · web copies at 1440px max edge · <a href="docs/images/camera-samples/README.md">Credits and notes</a></sub></p>

## One morning, two prints

At half past six the streetlights are still on. Start with CineStill 800T and follow the broken reflections on the wet asphalt. Switch to Fujifilm Velvia 100 and look up. A strip of blue above the trees stands out against the warm light below.

<p align="center">
  <img width="27%" src="site/rain.webp" alt="Original wet street at dawn">
  <img width="33.3%" src="site/tungsten.webp" alt="CineStill 800T">
  <img width="26.6%" src="site/velvia.webp" alt="Fujifilm Velvia 100">
</p>

<p align="center"><sub>Original　/　CineStill 800T　/　Fujifilm Velvia 100　·　<a href="https://zy839971925-zyy.github.io/Argentroom/#prints">Switch between prints</a></sub></p>

These two edits of the same photograph retain their own framing and borders. To isolate a change of emulsion, hold exposure, white balance and print medium constant where supported, then disable borders and switch stock.

## All 125 film profiles at a glance

For portraits in available light, try Portra 400. On a clear day, start with C200. For a street corner in hard light, choose Tri-X 400 and use the paper grade to decide how much detail stays in the shadows.

[![The complete illustrated catalogue of 125 film profiles. Open at full size.](site/overview.webp)](site/125.webp)

**[Full-size catalogue · 3600 × 4800](site/125.webp)**　·　[Search by name, type or print medium](https://zy839971925-zyy.github.io/Argentroom/#films)　·　[Image credits](site/CREDITS.md)

| Film type | Profiles | A starting point |
| :--- | ---: | :--- |
| Colour negative | 74 | C200 · Portra 400 · Vision3 500T |
| Colour positive | 29 | Velvia 50 · Provia 100F · Kodachrome 64 |
| Black-and-white negative | 20 | HP5 Plus 400 · Tri-X 400 · Delta 100 |
| Black-and-white positive | 2 | Silver R · Tri-X 7266 |

The [material catalogue](app/src/main/assets/silverphase/stock_catalog.json) lists 117 original profiles and eight Film Lab films. The 125 include push variants, derivatives and experimental materials. Print media are counted separately.

## Inside the darkroom

**V2.0 (2.0.1)**　Camera compatibility reissue: prefer genuine RAW and disclose same-shutter JPEG fallback. A major camera-to-darkroom upgrade: truthful physical RAW capture and source recovery, direct same-shutter original editing, portable projects and batch backups, matrix/point development metering, refined native interactions, and lossless row-based TIFF output. Experimental RAW and night capture remain opt-in; real device availability varies. The official package is Android ARM64 only; Apple and OpenHarmony remain separate previews. See the [release notes](docs/releases/v2.0.1.md).

**Shoot now, develop later.** Tap to meter in the camera. Development starts after the shutter. When the gallery recognises a camera print, reopen the retained source and try a different treatment.

**Choose with your own photograph.** Switch from boxes to proofs and the stock browser fills with small prints of the current frame. Pick two or three, then check skin, hair and shadow detail in the larger view. Small proofs omit grain so you can concentrate on tone.

**Inspect the print.** Set brightness and framing in Simple, then carry the same edit into Pro for curves, development and masks. Wipe across the original and zoom in on a sign to see whether the glow obscures the lettering.

<p align="center">
  <img src="docs/images/darkroom/en-gallery.png" width="24%" alt="Library">
  <img src="docs/images/darkroom/en-stocks.png" width="24%" alt="Film selection">
  <img src="docs/images/darkroom/en-film.png" width="24%" alt="800T halation">
  <img src="docs/images/darkroom/en-compare.png" width="24%" alt="Compare Original and paired preview detail at 4×">
</p>

<p align="center"><sub>Library　/　Film stocks　/　800T halation　/　Detail comparison　·　<a href="docs/images/darkroom/README.md">Earlier Compose renders and image credits</a></sub></p>


## Your first print

New photos default to **Fujifilm Velvia 100**, directly scanned as a positive when the user has not saved another default film. Existing preferences and recipes are not reset. The camera can store its own film-edge and date/metadata output preset.

Download the signed APK under **Assets** on the [official Release page](https://github.com/zy839971925-zyy/Argentroom/releases/latest). Use an **ARM64 system running Android 7.0 (API 24) or later**. You can skip setup permissions and open a single frame with the system photo picker.

1. **Choose a frame**　Open a familiar photograph or tap to meter and shoot in the app. LibRaw decodes supported RAW and DNG files. The finder shows the scene. Development starts after capture.
2. **Try a film**　Tap the picture icon beside the star to replace film boxes with small proofs of your photo. Check grain in the larger preview. Selecting a film can change the paper, so check both labels before comparing stocks.
3. **Inspect one detail**　Drag the **Compare Original** divider across hair, foliage or lettering. When space permits, use **Preview detail** at 2× or 4×. Start in Simple for light and framing, then switch to Pro for curves and masks. Your edits carry over.
4. **Save a print**　Export a new file. When the gallery recognises a camera print, choose **Edit original** to develop the retained source again without applying contrast and grain twice.

[Camera and negatives](docs/CAMERA_DRIVE.md) · [Editing and history](docs/editing.md) · [Proofs](docs/films-and-papers.md#try-your-own-frame) · [FAQ](docs/faq.md)

> **Local processing and updates**  
> Editing requires no account or connection. The default offline build strips update permissions. Official GitHub builds can check online for updates, with one background check per cold start (can be disabled) and optional advance downloads. Android asks before installation. Upgrades require a matching signature and higher version code. Test builds can use a different key. Back up originals and edits before uninstalling, which clears private app data. [Update details](docs/DIRECT_UPDATES.md)

![Illustration of film on a light table](site/negative.webp)

## Choose a film for the light

**C200 in daylight.** Follow the sunlit willow branches into the shade beneath the roof. The print retains its film border. To adjust the brightness of the print while keeping the negative exposure fixed, start with print brightness.

<p align="center">
  <img src="site/pond.webp" width="40%" alt="Original pavilion and willow">
  <img src="site/c200.webp" width="49.2%" alt="Fujifilm C200">
</p>

**A direct look at Velvia 50.** A slide is already a positive, so you can skip printing. [Drag the divider](https://zy839971925-zyy.github.io/Argentroom/#wipe) and check the snow as the trees and water deepen.

<p align="center">
  <img src="app/src/main/res/drawable-nodpi/guide_harbour.webp" width="48%" alt="Original lake, jetty and mountains">
  <img src="app/src/main/res/drawable-nodpi/guide_harbour_800t.webp" width="48%" alt="Velvia 50 simulation with deeper water and forest shadows">
</p>

<p align="center"><sub>Original at left · Fujifilm Velvia 50 simulation at right. Look under the jetty, then at the snow on the ridge. <a href="docs/releases/v1.4.1.md">First Light · 1.4.1</a></sub></p>

**Film, print medium or preset?** A film profile describes how exposure becomes density. A print medium responds to light passing through that negative. A preset can change several settings together. The 125 profiles include derived stocks and push variants. The 125 presets are starting recipes for those materials. A direct scan lets you view a slide without printing it.

| Scene | Film and print | Change one thing |
| :--- | :--- | :--- |
| Window portrait | Portra 400 · Portra Endura | Keep the negative and switch to Supra Endura. Follow the light across the cheek, then check the white wall |
| Hard afternoon light | Tri-X 400 · Multigrade | Move from grade 2 to 3. Can you still see the weave of fabric in shadow? |
| Neon after dark | CineStill 800T · Vision 2383 | Toggle halation. Watch the dark wall just outside the letters. In daylight, try a sunlit reflection in glass |

<details>
<summary><strong>Open the contact sheet · One scene, 25 films</strong></summary>

![One synthetic scene rendered with 25 film profiles](docs/images/film-contact.png)

Compare **12 · 800T** and **24 · Vision3 500T**. Both use Vision 2383. Look at the rim of the sun, then the sky farther away. This [synthetic target](docs/films-and-papers.md#one-target-25-profiles) compares models. Calibration against real film would require a matched physical reference.

</details>

### Three ways to adjust exposure

- **Camera exposure** changes the signal recorded at capture. If the window is blowing out, start with compensation in the metering menu.
- **Film exposure** changes the light reaching the modelled emulsion. Automatic print compensation can hold mid-grey steady while skin and highlights change.
- **Print brightness** lifts the finished picture when the negative already looks right. [Compare exposure brackets](docs/LIGHT_BRACKETS.md) on your own photo.

### Keep the light in a window portrait

When the window looks right but the face falls into shadow, try a local proof.

1. Add a radial mask in Pro. Choose **Position on photo**, centre it on the cheek and adjust each radius until the transition falls beyond the hair.
2. Lift exposure inside the mask slightly. Watch the window frame and fine hair. Reduce opacity if the outline glows. Equal fractional radii make an ellipse on a landscape frame because each axis uses its own image dimension.
3. To compare crops, hold **Undo**, choose an earlier history entry and use Redo to return. A single tap on Undo inside the crop tool discards the draft first.

[Masks and history](docs/editing.md#history-and-framing) · [Preview films on your picture](docs/films-and-papers.md#try-your-own-frame)

## Film Lab

**Why might a change of paper help yellow leaves?** Check a grey wall in the same light. If it looks yellow too, inspect white balance and filters. If the wall stays neutral, keep the negative, exposure and development fixed. Change the print medium and watch what happens to leaves and skin together.

![Green samples across eight films and their print or scan paths](docs/images/stock-plate.svg)

In a separate 800T chart test with Balanced + EDR, switching from Kodak 2383 to Fujifilm Crystal Archive Type II reduced the median absolute green hue shift from **13.01° to 4.40°**. The skin value rose from **13.68° to 13.94°**. The reference is the input colour. Decide which change suits the subject. [Method and limits](docs/FILM_LAB_VALIDATION.md)

<details>
<summary><strong>Open the field guide · Sampling, development, slides and paper white</strong></summary>

**Try the same trees two ways**　Keep the exposure, stock and paper fixed.
In **Colour path**, compare **Classic** with **Balanced**. Check the neutral
parts of the frame before judging the leaves. On tungsten stock, check for
an extra amber filter. The [technical notes](docs/FILM_LAB.md) explain when
a colour shift is intentional and what cannot be inferred from RGB.

**Measure the same leaf**　In the phone editor, open **Compare colour on
this photo**. Drag the divider, then turn on **Sample the same spot**.
Tap a leaf, a wall, then a face. [Read the four numbers](docs/PLATE_LENS.md)
before applying the right-hand choice. Close it to keep the original edit.

**Try a different print, not a global hue correction**　In Balanced, try
800T with 2383 and open Foliage comparison. Switch the print medium while
watching both leaves and skin. [The proof table](docs/data/foliage.csv)
shows where this helps and where it does not.

**Keep the paper and change the developer**　In **Pro → Development →
Compare DIR strength**, compare 100% with 75%. A small move away from yellow
can come at the cost of duller leaves or darker shadows. [What changes in
the negative](docs/DEVELOPMENT_PROOF.md) and why one new default cannot
solve this for every stock.

**Check the whites**　In the split view for a paper or 800T halation
comparison, turn on **Mark channel limits**. Amber means at least one
channel reached 255, ice blue means one reached 0. These are values in
the small preview, not a verdict about detail in a RAW file or the export.
The stripes never become part of the image.

**Trace a material**　Open the current film or print curves. Select
455, 525 or 665 nm to line up sensitivity and dye density; compare the
negative base separately. Try [Prism 64](docs/OPTICAL_SUPPORT.md): its
four violet samples are marked as estimates. The original Kodachrome
profile is still available unchanged.

**Compare one variable**　Direct-scan Kodachrome 25 or 64, then open
**Film → Compare the two slide models**. Check a sunlit wall against
[Quartz](docs/SLIDE_TRANSMISSION.md#4-quartz-25), or white and green
against [Prism](docs/OPTICAL_SUPPORT.md). Drag to compare. Only **Apply**
changes the film; neither model replaces an existing stock.

**Look at the paper white**　With a colour negative, select Ultra Endura or
[Lumen 40](docs/REFLECTION_SUPPORT.md) in Pro → Print. Wipe across a face
and a bright wall. Lumen is a separate, lighter-base study with its own
printer lights, not a silent change to Ultra.

**Try one community preset**　In the editor or camera choose **Film Lab →
Leica style**. It scans Provia 100F and applies the
[Ying Wang / filmic adaptation](docs/COMMUNITY_DISPLAY.md). Select ordinary
Provia 100F to compare the same white wall without that grade. Other film
selections clear the effect. It is an unofficial 8-bit sRGB preset, not
a measured film stock, a Leica calibration or a cure for yellow greens.

**Develop a cinema negative**　In the film browser select **Film Lab → Double-X
5222** and pair it with **Silver Print 2302**. Keep the print at 5:00, then
compare the D-96 negative at 4:00, 6:30 and 12:00. These are different
sensitometric curves, not a contrast slider. [Twelve experimental materials](docs/FILM_LAB.md#the-twelve-materials)
sit beside the original 117 films and nine print media. Experimental options
in source may not yet be in the latest signed release.

[Green contact strip](docs/images/stock-plate.svg) · [Per-film colour table](docs/data/colour-audit.csv) · [Matched tests, limitations and phone protocol](docs/FILM_LAB_VALIDATION.md)

</details>

## Image pipeline

<p align="center">
  <img src="docs/brand/frame.webp" width="28.5%" alt="A strip of film emerging from a phone">
  <img src="docs/brand/amber.webp" width="38%" alt="Amber film">
  <img src="docs/brand/prism.webp" width="28.5%" alt="A prism splitting light">
</p>

<p align="center"><sub>Concept illustrations · Frame, emulsion and spectrum</sub></p>

**[Technical guide → From linear RGB to a saved photograph](docs/DARKROOM.md)**　Follow the two Fast lookup tables, band boundaries, a pixel trace and a repeatable test protocol.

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

1. **RGB to exposure**　Many spectra can produce the same RGB triplet. The engine estimates a plausible distribution of light and evaluates the emulsion’s sensitivity across wavelengths. Detail clipped out of a JPEG stays lost.
2. **Exposure to density**　Characteristic curves shape the shadows, midtones and highlights. Colour materials use dyes and interactions between layers. Silver stocks use neutral channels. Scattering, back reflection and grain affect local structure.
3. **Negative to paper**　Filtered enlarger light passes through the negative onto a medium with its own response. Changing paper can shift contrast, base white and colour. A direct scan skips this stage, a useful route for slides.
4. **Density to file**　The scanner converts density back to colour. The app handles grading, masks, framing and output conversion. Save a recipe to carry editing parameters. A `.cube` or CLF samples the colour transform alone, leaving out spatial halation and stochastic grain.

[Model notes](docs/how-it-works.md) · [Profile provenance](docs/UPSTREAM_PARITY.md) · [Input colour tests](docs/INGRESS_CHART.md)

![Concept illustration of emulsion layers, not a micrograph](site/layers.webp)

### From 81 wavelengths to a print

The engine samples **380–780 nm** in **5 nm** steps, giving **81 samples** including both endpoints. Exposure asks how strongly the emulsion responds to light at each wavelength. Scanning asks how the light that reaches the observer will look

<details>
<summary><strong>01　Exposure and scanning · How spectral computation fits on a phone</strong></summary>

#### Precompute the film response

The Hanatos2025 path indexes estimated spectra on a two-dimensional grid. Camera filters, UV and IR filtering and the adaptation window contribute to the effective sensitivity of each channel. For each grid point the engine computes

$$
T_c(i,j)=\sum_{k=0}^{80} S(i,j,\lambda_k)\,W_c(\lambda_k)
$$

$S$ is the estimated spectrum at that point and $W_c$ is the effective sensitivity of channel $c$. This contracts an $L \times L \times 81$ spectral table into an $L \times L \times 3$ response table. Pixels can interpolate that response without keeping 81 samples per pixel in memory

#### Turn dye density back into colour

When building the Fast print table, the scanner adds the contributions of cyan, magenta and yellow dyes to the base density at each wavelength. Given viewing illuminant $I$, the light entering the colour calculation is

$$
D(\lambda)=D_0(\lambda)+\sum_{c\in\{C,M,Y\}} a_c d_c(\lambda)
$$

$$
L(\lambda)=I(\lambda)\,10^{-D(\lambda)}
$$

An extra 0.3 density units at a wavelength roughly halves its light. The scanner weights the result by the **CIE 1931 2° standard observer** colour matching functions, sums across wavelengths and normalises to XYZ. Two papers with similar whites can still render foliage differently if their dye curves differ

[Spectral constants](engine/spektra-core/src/main/cpp/model/spectral.cpp) · [Film response](engine/spektra-core/src/main/cpp/runtime/stages/filming.cpp) · [Print and scan](engine/spektra-core/src/main/cpp/runtime/fast_print_lut.cpp)

</details>

<details>
<summary><strong>02　Development and grain · Why foliage and shadows can change together</strong></summary>

**Development inhibition (DIR)**　A 3 × 3 matrix describes how layers interact. Diagonal entries govern inhibition within a layer. Off-diagonal entries describe directional effects between layers. Reducing DIR from 100% to 75% can change shadow density along with the yellow cast of a leaf. Keep a neutral patch in the frame as a control

**Silver halide grain (AgX)**　The model estimates particle counts from the area a pixel covers on film and the particle area. The reference model draws a Poisson count of potential particles and a binomial count of those that develop. With mean count $\mu$ and development probability $p$, the developed count is itself Poisson with mean $\mu p$, allowing a single draw

**The Fast approximation**　Fast grain estimates the mean and variance of density contributions across sublayers, accounting for how dye-cloud blur changes variance. Compare texture scale and fluctuations in an even patch. Individual grains need not land in the same positions

[DIR matrix](engine/spektra-core/src/main/cpp/model/couplers.cpp) · [AgX model](engine/spektra-core/src/main/cpp/model/grain.cpp) · [Fast approximation](engine/spektra-core/src/main/cpp/model/fast_grain.cpp)

</details>

### Highlight headroom on 800T

| Scene | 1 EV | 4 EV |
| :--- | :---: | :---: |
| Oia · walls | ![oia 1 EV](docs/images/darkroom/800t-oia-1.png) | ![oia 4 EV](docs/images/darkroom/800t-oia-4.png) |
| Hong Kong · signs | ![hong-kong 1 EV](docs/images/darkroom/800t-hong-kong-1.png) | ![hong-kong 4 EV](docs/images/darkroom/800t-hong-kong-4.png) |

Open **Film → Halation → Follow film** with positive strength. Once the preview settles, tap **Compare highlights on this photo**. Inside the dialog, only **Use** commits a draft. Outside it, shortcuts apply immediately. These grain-free dialog proofs show brightness. Inspect halo width in the main preview. [Photo credits and settings](docs/images/darkroom/README.md#reference-photos)

The 800T profile adapts Vision3 500T with a different backing and halation model. It has no independent 800T spectral measurement. If a white wall washes out in daylight, keep strength fixed and reduce **Follow film** headroom from the default **4 EV** to **1 EV**. Recorded highlights can still glow at 0 EV. Zero strength turns off both back reflection and the extra boost.

| Near-white pixels · Fast / Vision 2383 / strength 1 | 0 EV | 1 EV | 4 EV |
| :--- | ---: | ---: | ---: |
| Oia by day · 650 × 434 | 0% | 0% | 33.948% |
| Hong Kong at night · 542 × 509 | 0.019% | 0.248% | 2.181% |

The same three-stop reduction affected much more of the daylight frame. These CPU tests count pixels whose weighted encoded sRGB luma reaches 245/255. The percentages tell us neither halo radius nor RAW clipping. [Reproduce the comparison](docs/films-and-papers.md#one-target-25-profiles) · [Investigate dark rims](docs/HALATION_RIMS.md)

![Concept illustration of a print in a developing tray](site/tray.webp)

## Export and performance

**One copy to share, another to revisit.** Choose JPEG for broad compatibility. For further work, keep the source and recipe and export a high-bit-depth file. Send the render when someone needs to see the same grain, glow and borders in a different app.

| Goal | File | Considerations |
| :--- | :--- | :--- |
| Share a print | JPEG · sRGB | Lossy. Ultra HDR JPEG requires Android 14+ and an sRGB base. Playback depends on the viewer and display |
| Save losslessly | 8-bit PNG | The default. Fine grain can increase file size |
| Retouch further | 16-bit PNG / TIFF | More tonal precision for subsequent grades |
| Keep floating-point results | Rendered TIFF 32F | Includes the film look. Use a float-aware editor |
| Develop elsewhere | Scene-linear input TIFF 32F | Bypasses film simulation. Keeps input primaries without an embedded ICC profile |

**Fast and Exact select the computation**　The editor runs Fast on a bounded linear preview. Export starts from the full-resolution source. Fast can fuse printing and scanning into a lookup table. Choose Exact in the export sheet for a slower CPU reference path that uses double precision where parity requires it. Grain patterns and small colour differences can change. The preview stays in Fast.

**CPU and Vulkan determine where it runs**　Fast can dispatch suitable work to a compatible GPU. Driver support, memory limits and recipe choices can keep a stage on the CPU. Some noise recipes deliberately run the film stage on the CPU to avoid round trips. Eligible large exports share exposure and halation results across bands before adding grain. With less memory, bands can recompute them independently.

**Where did the time go?** After a single save, open **Settings → Diagnostics and error logs → Show breakdown**. Separate reading, rendering, encoding and writing. Reusing a saved file tells you little about fresh render time. [Formats and metadata](docs/exporting.md) · [800T band tests](docs/PERF_EDGE_EXPORT.md) · [Phone timing protocol](docs/RELEASE_CHECKLIST.md#measure-a-phone) · [Development refinement notes](docs/ULTRA_PRODUCT_REFINEMENT.md)

<details>
<summary><strong>03　Large frames · How much memory does a 50 MP image need?</strong></summary>

At **8192 × 6144**, one RGB buffer with three float32 channels takes **576 MiB**. Keeping an input, an output and one equally large temporary buffer alive together would take **1.69 GiB**. This is a layout calculation. Actual peak memory depends on reuse, banding and the device path

| Stage | Implementation | Consequence |
| :--- | :--- | :--- |
| RAW decode | LibRaw uses camera white balance and linear 16-bit processing, then converts through an ACES intermediate to linear ProPhoto RGB | Memory pressure can trigger half-size or embedded previews. A DNG decoded by Android as a fallback is labelled display-referred |
| GPU dispatch | Eligible scatter and halation work can run on Vulkan. Consecutive stages can avoid readback when the image stays resident | Check which stages engaged and how much data moved before attributing a speedup to the GPU |
| Band boundaries | Filters read neighbouring rows beyond the core they write. Supported DIR pyramids anchor their sampling grid to the canvas | Adjacent bands sample a bright edge in phase, reducing seam risk |
| Grain fallback | On supported Fast Noise paths, if the device refuses grain after earlier bands used it, the engine discards the private result and restarts once from row zero with CPU grain | One frame keeps one grain sampler. Cancellation takes priority |

[RAW decode](docs/MAINTAINERS.md#raw-decoding) · [Band scheduler](engine/spektra-core/src/main/cpp/spektra.cpp) · [Performance and image comparisons](docs/PERF_EDGE_EXPORT.md)

</details>

<details>
<summary><strong>04　From memory to gallery · What happens after rendering?</strong></summary>

A direct `ByteBuffer` is a view of native memory. A `DataLease` keeps that allocation alive. Closing the engine requires a write lease so that an active render or cancellation callback can finish safely. Increasing generation IDs keep stale preview and export results from superseding newer work

- **Android 10 and later**　The MediaStore entry stays pending until the copy passes SHA-256 verification. A journal lets the app recover or remove unfinished exports on the next launch
- **Android 7–9**　Public Pictures exports go to a temporary `.part` file which is synced, verified and renamed
- **Storage Access Framework (SAF)**　The writer closes and reopens the document for verification. On failure it removes the document it created

[Native lifetime](docs/MAINTAINERS.md#native-boundary-and-lifetime) · [Storage and recovery](docs/MAINTAINERS.md#storage-and-publication)

</details>

### What should I keep?

| Next step | Keep |
| :--- | :--- |
| Revisit the edit | Keep the source and recipe together. Check mask positions again if you reuse a recipe on another frame |
| Transfer colour to another editor | Export .cube or CLF. Recreate grain, halation, masks and framing separately |
| Send the finished picture | Share the render. Gallery saves go to `Pictures/Argentroom` and survive dismissal of the share sheet. Location is off by default. Check metadata before sharing |

## Build from source

Use JDK 21, Android SDK platforms 37.0 and 36, Build Tools 36.0.0, NDK 28.2.13676358 and CMake 3.22.1. The first build needs network access for dependencies. Check the [Gradle configuration](app/build.gradle.kts) and [CI workflow](.github/workflows/build.yml) for current pins.

```bash
git clone https://github.com/zy839971925-zyy/Argentroom.git
cd Argentroom
./gradlew :app:assembleDebug -Pspk.abis=arm64-v8a
```

Find the debug APK in `app/build/outputs/apk/debug/`. Substitute `x86_64` for a matching emulator. Use Releases for signed production builds.

### Source map

- **[`:app`](app)** — Kotlin and Jetpack Compose coordinate capture, editing state, recipes and export. [1.4.1](docs/releases/v1.4.1.md) defaults to Material Design. The developing tray animation affects only the interface.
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

The street and pavilion photographs come from the project author. The light table, emulsion, developing tray and amber triptych are AI-assisted illustrations. [Catalogue attribution and image notes](site/CREDITS.md)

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
