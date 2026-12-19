![Argentroom · daylight, dusk, tungsten](docs/brand/darkroom.svg)

# Argentroom

**Develop a digital photograph on film, from the first exposure to the final print.**<br>
An offline darkroom for Android. No account, advertising or network permission.

**English** · [简体中文](README.zh-CN.md)　/　[Download APK](https://github.com/zy839971925-zyy/Argentroom/releases/latest)　/　[Start here](docs/getting-started.md)　/　[Build](#build-from-source)

<p align="center">
  <img src="docs/images/darkroom/en-gallery.png" width="24%" alt="Library">
  <img src="docs/images/darkroom/en-stocks.png" width="24%" alt="Film selection">
  <img src="docs/images/darkroom/en-film.png" width="24%" alt="800T halation">
  <img src="docs/images/darkroom/en-compare.png" width="24%" alt="Compare Original and paired preview detail at 4×">
</p>

[Screens and sample credits](docs/images/darkroom/README.md) · Compose rendered on a host with sample data, not device captures.

## Shoot once. Develop again.

Choose a film before taking the picture. The camera keeps the negative and a private,
editable recipe; the finished JPEG is for viewing or sharing. Reopen the camera shot
to change the film or undo an edit without applying yesterday's look twice. Opening a
recognised print from the gallery lets you **Edit original** instead of starting over.
[How it works, including RAW and JPEG](docs/CAMERA_DRIVE.md) · [1.3.10 release notes](docs/releases/v1.3.10.md)

## One frame, three ways

| Light | Start with | What to watch |
| :--- | :--- | :--- |
| A face beside a window | **Portra 400** · Portra Endura | Set exposure for skin. Look at the transition from cheek to window light. |
| A hard line of afternoon sun | **Tri-X 400** · Multigrade | Start at grade 2, then compare grade 3. Watch the texture in the shadows. |
| A bright sign against a dark wall | **CineStill 800T** · Vision 2383 | Compare the edge of the lettering with halation off and on. In daylight, try a glint of sunlight on glass. |

[See 25 sample looks side by side](docs/images/film-contact.png) · [Films and papers](docs/films-and-papers.md) · [125 built-in presets](docs/PRESETS.md)

On the [contact sheet](docs/films-and-papers.md#one-target-25-profiles), compare the glow around
the sun in **12 · 800T** and **24 · Vision3 500T**. Both use Vision 2383 and the same synthetic
scene, so you can see the effect of the film profile without changing the paper.

The film profile controls how the emulsion responds to light. The print changes how the negative
lands on paper. Try changing just the paper, or scan the film directly. Both choices keep your
original intact.

## Film Lab

Open a frame, not a help sheet. **Simple** keeps the film, light, colour and crop
controls close. **Pro** brings back the entire desk, including masks and curves.
Switch at any time. This changes the tools on screen, not your edits or the
rendering engine. Help is still in **More**.

**Want a brighter print?** Use **Print brightness** in Simple. **Film exposure**
changes the negative, and automatic print compensation can hold the midtones
almost still. Compare the leaves and highlights before committing to an EV.
[Why the two controls differ](docs/LIGHT_BRACKETS.md) · [Phone colour test](docs/INGRESS_CHART.md)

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

## The darkroom

**Material 3** is the default. Existing selections are preserved. Switch to **Liquid Glass** In Liquid Glass, adjacent controls briefly join when pressed and stay independently clickable. See [motion and accessibility notes](docs/ui/liquid-glass-motion.md).
under **Settings → Interface style**. Turn off the darkroom animation in **Appearance** for the classic shutter.
[The controls](docs/STUDIO_STYLES_AND_ACCESS.md) change, not the photo. You can skip all setup
permissions and open one picture with the system picker. The sample screens above predate this change.

- **Bring in a frame.** Choose a single photo with the system picker, shoot in the app, or open
  a supported RAW/DNG file through LibRaw. Start with one photo without granting gallery-wide access.
- **[Shoot, then develop](docs/CAMERA_DRIVE.md).** Tap to meter. Adjust sensor exposure in the
  metering menu, film exposure with a vertical swipe. The split shutter and the film slip
  mark different events: capture started, then the actual file entered the developer.
  Use the 3/10 second timer for a steady shot. The finder is not a simulated live print.
- **[Revisit an edit](docs/editing.md#history-and-framing).** Hold Undo to inspect the timeline,
  including a crop still in progress. Pick an earlier step and use Redo to return. See the
  [full-width crop measurements](docs/FULL_WIDTH_CROP.md) for the 16:9 example.
- **Try a film on your photo.** In the phone’s film or paper picker, tap the picture icon
  to [compare the visible choices](docs/films-and-papers.md#try-your-own-frame). These small,
  grain-free previews leave the edit untouched until you choose a card.
- **Work in the light.** Set white balance and exposure. Compare the original, tune grain and
  halation, then use curves or local masks. The skin mask runs on your device with a bundled model.
- **Check the edges.** Tap **Compare Original** and drag across a bright sign. If there’s room
  below the photo, **Preview detail** shows the same area before and after at 2× or 4×.
- **Keep the edit.** Export a fresh JPEG for sharing or a high-bit-depth PNG or TIFF for further
  work. Use a recipe to repeat a look. A LUT carries colour, not the spatial grain or glow.
- **Stay offline.** Editing and exports process photos locally. From 1.3.10 the official GitHub
  APK can check for updates and prepare a verified download; automatic checks and pre-download
  are optional, and installation requires Android confirmation. Other builds remain offline.

[Editing](docs/editing.md) · [Export formats](docs/exporting.md) · [Troubleshooting](docs/faq.md)

## Install

1. Open the [latest official Release](https://github.com/zy839971925-zyy/Argentroom/releases/latest)
   on your Android device. Choose the **APK** under **Assets**, not the source ZIP or a CI artifact.
2. From 1.3.9, use an **ARM64 (arm64-v8a)** Android 7.0 (API 24) or newer system. There is no x86_64 build in this release.
   Use the system installer. If asked, allow installation from that source only for this install.
3. Choose a style, review or skip permissions, then open one photo. Install 1.3.10 over 1.3.9
   from the Release page once; future official updates can also be checked in Settings.

An official update needs both a matching signing certificate and a higher version code. A test build
may use the same application ID with a different key. **Back up your work before switching builds**:
uninstalling deletes local edits. If a release provides `SHA256SUMS.txt`, compare the APK's SHA-256
with its entry. See the [1.3.10 release notes](docs/releases/v1.3.10.md) for changes and
the [800T strip measurements](docs/PERF_EDGE_EXPORT.md)
for host-only performance, image comparisons and device checks still needed.

## What the engine does

```text
RGB or RAW → scene light → film exposure → development → print → scan → colour-managed output
                                                     ↳ direct film scan
```

The C++ engine combines spectral data with spatial effects. Fast previews and exports use
approximations such as a fused print-and-scan lookup table. **Settings → Export → Exact export**
selects the slower reference path for export. The editor still previews in Fast mode. Grain patterns
and small colour differences can vary. Vulkan accelerates eligible operations; the CPU remains
available when an operation or device is unsupported.

**800T is a simulation**, derived from the Vision3 500T profile with a different backing and
halation treatment. It is not a separate laboratory measurement. A flat sky should not turn red:
look for a bright edge against a darker surround. Halation and white balance are separate controls.

**White wall too bright?** Under **Film → Halation → Follow film**, try **1 EV** instead
of the default **4 EV**. At **0 EV**, recorded highlights can still glow. Even a small
nonzero strength uses the full headroom you set. At zero strength, both the back
reflection and the boost switch off. [Compare the three levels on your photo](docs/editing.md#compare-highlights-on-this-photo)
before you apply one.

**Where did the time go?** After exporting one photo, open **Settings → Diagnostics and
error logs** and tap [Show breakdown](docs/exporting.md#when-a-single-photo-takes-minutes).
Compare rendering against reading and writing. A reused file is not a new render.
Work after the save is listed separately.

The [engine tests](tools/parity/run_engine_parity.sh) compare reference stages against their
recorded oracle tolerance. Those tests check numerical agreement, not export speed. A host timing
or emulator run is not a phone benchmark. See [how the engine works](docs/how-it-works.md) and
[how to measure an uncached export](docs/RELEASE_CHECKLIST.md#measure-a-phone).

## Build from source

Use JDK 21, the Android SDK and the [pinned tools](docs/EXECUTION_INDEX.md). A first build needs
network access for dependencies; the installed app does not.

```bash
git clone https://github.com/zy839971925-zyy/Argentroom.git
cd Argentroom
./gradlew :app:assembleDebug -Pspk.abis=arm64-v8a
```

For a source ZIP, start in the extracted folder and run the last command. Use `x86_64` for a
matching emulator. The test APK lands in `app/build/outputs/apk/debug/`. Do not publish it.

[Documentation](docs/README.md) · [Contribute](CONTRIBUTING.md) · [Check the source](tools/ci/source_checks.sh) ·
[Release handoff](RELEASE_HANDOFF.md) · [Report an issue](https://github.com/zy839971925-zyy/Argentroom/issues/new/choose)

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
