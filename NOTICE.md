# Attribution & Third-Party Notices

Spektrafilm for Android is licensed under the **GNU General Public License v3.0** (see `LICENSE`).

> **Dedicated to the [pixls.us](https://pixls.us) community** — for keeping open photography and
> open color science alive. Thank you. 💛

Authored and directed by **Akshay** —
[Instagram @akshay.pool](https://www.instagram.com/akshay.pool/) ·
[YouTube @Akshayishere](https://www.youtube.com/@Akshayishere/videos).

## Required attribution (GPLv3 section 7(b) additional term)

This project is distributed under the GNU General Public License v3.0. As permitted by
**GPLv3 section 7(b)** — *"requiring preservation of specified reasonable legal notices or
author attributions in that material or in the Appropriate Legal Notices displayed by works
containing it"* — the following attribution is a required notice.

**If you convey this software, or any work based on it, you must preserve this attribution and
display it in your Appropriate Legal Notices** (an about screen, a credits screen, a licences
screen, a store listing's description, or the documentation — somewhere a user can actually
find it):

> **Spektrafilm for Android** by **Akshay Sharma** —
> https://github.com/thetechgeekko/Spektrafilm-android
>
> Film modeling powered by **spektrafilm** (Andrea Volpato) —
> https://github.com/andreavolpato/spektrafilm

Where the medium allows a hyperlink, both URLs must be clickable. Where it does not, the URLs
must appear as text. This applies to every form of conveyance, including a Google Play or other
app-store listing of a derivative work.

**Both lines are required, and the second is not optional courtesy**: the film-simulation engine
here is a port of Andrea Volpato's spektrafilm, whose own attribution request this project has
always honoured. Crediting the Android port while dropping the upstream engine would misrepresent
the work — and removing either notice removes your licence to convey the software at all
(GPLv3 section 8).

This term adds **no restriction beyond attribution**. It does not limit commercial use,
modification, or redistribution, and it is deliberately confined to what section 7(b) permits so
that this project stays GPL-compatible and can still be combined with other GPLv3 software. If
you receive this work with this term attached and prefer not to carry it, section 7 lets you
remove *additional* terms from material you convey — but the GPLv3 obligations themselves, and
the upstream spektrafilm attribution required by the engine's own licence, remain.

## Film modeling powered by spektrafilm

The film-simulation engine in this project is a port of **spektrafilm** by Andrea Volpato.

- Upstream: https://github.com/andreavolpato/spektrafilm
- License: GPLv3
- Citation: see `CITATION.cff` upstream / the project's Zenodo DOI.

Per the upstream request: *film modeling powered by `spektrafilm`*. Any academic use should
cite the upstream repository.

## Vulkan orchestration reference: spektrafilm OFX

Selected Vulkan host and resource-lifetime orchestration is adapted from
**spektrafilm OFX** by Aedan Oskar Otto Diez.

- Upstream: https://github.com/chaert-s/spektrafilm-ofx
- Pinned source: `86476afc5b077de77e2278e3658d1ba9309892a1`
- License: GPL-3.0-only
- Adaptation record: `docs/research/spektrafilm-ofx-port.md`
- Shader code adapted (modified copy, GPL-3.0-only, both copyright lines kept):
  `shaders/vulkan/SpektraHalation.comp` -> `engine/spektra-core/src/main/cpp/gpu/halation_scatter.comp`
  The derived `halation_scatter_128.comp` variant and its embedded SPIR-V use the same
  licensed source and arithmetic, changing only the workgroup/transpose dispatch geometry.

This Android project is independent and is not endorsed by the upstream author. No official
binary-only resources or spektrafilm OFX-exported LUTs are included.

## Color science: colour-science

Color-matching functions, illuminants, chromatic adaptation, and color-space transforms follow
**colour-science** — the reference used by spektrafilm and the ground truth for this port.

- Upstream: https://www.colour-science.org / https://github.com/colour-science/colour
- License: BSD-3-Clause

## RAW decoding: LibRaw

<!-- libraw-license-route: LGPL-2.1-only -->

LibRaw Android distribution route: LGPL-2.1-only.

Full-resolution RAW/DNG decoding uses **LibRaw**.

- Upstream: https://www.libraw.org / https://github.com/LibRaw/LibRaw
- License: LibRaw is offered under a choice of LGPL-2.1-only or CDDL-1.0. This
  application's static integration is distributed under **LGPL-2.1-only**; both
  upstream license texts remain included for provenance. CDDL-1.0 is not
  generally treated as GPL-compatible and was declined. The reproducible
  source/relink package described in `docs/LICENSING.md` ships with each release.
  The route marker cannot be changed alone: the canonical decision record also
  identifies the human approval and confirms rights to license the local patch
  contributions under the elected route.

## Lossy-JPEG DNG decoding: libjpeg-turbo

Lossy-JPEG DNG files (for example Samsung and Pixel "Expert RAW") are decoded by
LibRaw through **libjpeg-turbo** 3.1.4, statically linked into the RAW library and
built unmodified from its official release archive (a byte-identical copy is
kept at `lib/libraw/third_party/`; SHA-256 pinned in
`lib/libraw/cmake/LibJpegTurboVendor.cmake`).

This software is based in part on the work of the Independent JPEG Group.

- Upstream: https://libjpeg-turbo.org / https://github.com/libjpeg-turbo/libjpeg-turbo
- License: the IJG License (libjpeg API library), the Modified (3-clause) BSD
  License (build system), and the zlib License (SIMD extensions); see the
  upstream `LICENSE.md` and `README.ijg`. Only the libjpeg API is linked; the
  TurboJPEG API is not built.

## Full-content in-memory memo hashing: xxHash

The shared native renderer uses **xxHash 0.8.3 (XXH3-128)** for its complete
in-memory film/print-density memo keys. This is not a cryptographic file
signature; original-source and release identities continue to use SHA-256.

- Upstream: https://github.com/Cyan4973/xxHash
- Pinned upstream commit: `e626a72bc2321cd320e953a0ccf1584cad60f363`
- License: BSD-2-Clause, copyright Yann Collet. Complete notice/conditions and
  disclaimer: `engine/spektra-core/src/main/cpp/third_party/xxhash/LICENSE`,
  bundled in each application as `legal/xxhash/LICENSE.txt`.
- The only upstream code modification is a defined byte-vector load on GCC
  AArch64, using the intrinsic already present in the upstream Clang branch
  instead of its misaligned typed dereference. See `docs/dependencies/XXHASH.md`
  for the original/modified SHA-256 and independently tested provenance.

## Icons: Material Symbols

The app's icons are Google's **Material Symbols** (Outlined, weight 400, 24 px), built into
`app/src/main/java/com/argentroom/app/MaterialSymbols.kt` as vector paths from the upstream
SVGs, unmodified.

- Upstream: https://github.com/google/material-design-icons
- License: Apache License 2.0

## Translations

- **Simplified Chinese (zh-CN):** translated by
  [q8987308-design](https://github.com/q8987308-design/Spektrafilm-android) (GPLv3), imported
  into `app/src/main/res/values-zh-rCN/strings*.xml`. Strings added after that translation are
  in `strings_zh_draft.xml`, drafted by Claude and awaiting native-speaker review.
- **Japanese (ja):** machine-drafted by Claude (2026-11) in `app/src/main/res/values-ja/`;
  awaiting native-speaker review. Corrections are welcome as issues or pull requests.
- **Korean (ko), Spanish (es), Brazilian Portuguese (pt-BR), German (de), French (fr):**
  machine-drafted by Claude (2026-11) in `app/src/main/res/values-{ko,es,pt-rBR,de,fr}/`;
  awaiting native-speaker review. Corrections are welcome as issues or pull requests.
- The idea of shipping the app in Chinese also came from
  [hwx959](https://github.com/hwx959/Spektrafilm-android); none of that fork's files are used.

## Film & paper profiles

The 28 film/paper JSON profiles and the spectral-upsampling LUT binaries originate from
the spektrafilm project. See `docs/ASSETS.md`. Since Argentroom C06 the 28 profiles and
`filters/neutral_print_filters.json` are spektrafilm's 2026-05-28 refit (andreavolpato/spektrafilm
commit ad5c8d2), exactly as Silverphase v1.2.5 ships them (its colour papers add their
`data.edr_tone_map`); upstream licenses these profile data under **CC BY-SA 4.0** — "spektrafilm
profile by Andrea Volpato" — with the terms in each file's `metadata.license`
(https://github.com/andreavolpato/spektrafilm/blob/main/SPEKTRAFILM_LICENSE.txt). They are
redistributed unmodified (`tools/upstream/sync_silverphase_profiles.py`).

CineStill 800T (`cinestill_800t.json`) is derived from spektrafilm's Kodak Vision3 500T profile
with only its descriptive tags changed (`tools/upstream/derive_profiles.py`).

The black-and-white profiles (Kodak Tri-X 400, Kodak T-Max 100, Ilford HP5 Plus 400,
Fujifilm Neopan Acros 100 II and the Ilford Multigrade IV RC paper) and the Multigrade
paper-grade table are by **Hanze Qiu** (https://github.com/JamesQiu2005), GPLv3, built from the
manufacturers' published datasheets. They are redistributed unmodified under GPLv3; what each
one takes from its sheet and what it assumes is recorded in the profile's `metadata`. Kodak,
Tri-X, T-Max, Fujifilm, Neopan, Acros, Ilford, HP5 and Multigrade are trademarks of their
respective owners and name only the published data each profile was built from.

The additional 92 film profiles, grain ratings and matching neutral filter
packs come from Hanze Qiu’s [SpektraLab product data](https://github.com/JamesQiu2005/SpektraLab/tree/2be4d3be0514486039ca9f97a4f2f8ce43354b43/engine/resources_product)
(GPLv3). The profiles retain their original metadata and manufacturer
datasheet references. See the [upstream data notice](https://github.com/JamesQiu2005/SpektraLab/blob/2be4d3be0514486039ca9f97a4f2f8ce43354b43/engine/resources_product/NOTICE.md).
`tools/upstream/spektralab.json` records each input blob. The Android
importer combines the filter tables, maps the catalogue and generates
one-tap recipes. Four aliases sharing parent data are omitted.

### Film Lab data notices

Film modeling powered by **spektrafilm**, by Andrea Volpato,
https://github.com/andreavolpato/spektrafilm. The original profile and LUT
[CC BY-SA 4.0 notice](app/src/main/assets/legal/spektrafilm/SPEKTRAFILM_LICENSE.txt)
and [profile change log](app/src/main/assets/legal/spektrafilm/CHANGELOG.txt)
are also included in the app. Direct derivatives retain CC BY-SA 4.0.
This does not relicense the code or unrelated datasets.

**Lumen 40, 2026-12-16.** Argentroom contributors adapted Andrea Volpato’s
[Spektrafilm](https://github.com/andreavolpato/spektrafilm) profile
`kodak_ultra_endura`, credited in the [inventory](tools/lab/catalogue.csv),
under [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/).
The separately named profile, its exposure-table modifications and its new
filter packs are shared under the same terms. Changes: base density, bounded
layer peaks, monotone H&D fit, CDF amplitudes, midscale trace, D50 SDR headroom and printer
filtration. [Source references and limits](docs/REFLECTION_SUPPORT.md).
No Kodak chart, calibration standard or physical reference target is
distributed. There is no claim of manufacturer approval or measurement.

**Quartz 25, 2026-12-16.** Argentroom contributors modified Hanze Qiu’s
[SpektraLab product profile](https://github.com/JamesQiu2005/SpektraLab/blob/2be4d3be0514486039ca9f97a4f2f8ce43354b43/engine/resources_product/profiles/kodak_kodachrome_25.json)
using a new passive highlight continuation, remapped layer tables,
a residual transfer to the optical base and a separate ID/name. The
derivative is distributed under GPLv3 with its generator
(`tools/lab/passive.py`). Original metadata and notices are retained
under `parent_metadata`. The source profile remains available unchanged.
This is not derived from a Spektrafilm CC BY-SA array or from IT8 data.
It is an experimental model, not a new Kodak measurement or endorsement.

**Prism 64.** Argentroom contributors adapted Andrea Volpato’s
[Spektrafilm](https://github.com/andreavolpato/spektrafilm) Kodachrome 64
profile. The original and modified profile are
[CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/).
`lab_prism_64` has a different ID/name and extrapolates twelve dye-density
coefficients at 405–420 nm. It retains the original profile metadata,
including source and copyright. The four additional bands are estimates.
The unmodified stock and its preset remain available.

**Film Lab silver-cinema profiles.** Derived from spektrafilm by Andrea Volpato,
https://github.com/andreavolpato/spektrafilm, licensed
[CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/).
Modified by Argentroom contributors. The three licensed
[development families](https://github.com/andreavolpato/spektrafilm/tree/6cd00c8d4f30b5b550f50f4bbd3753c9f2a48507/src/spektrafilm/data/profiles)
are adapted to the Android silver representation and print path. This covers
`tools/lab/cinema_curves.json`, `lab_double_x`, `lab_tri_x_r`,
`lab_print_2302` and their timed variants under `spektra/processes/`.
See the change log above for all alterations. No manufacturer's charts or
darktable assets are redistributed in this adaptation.

**RAW to ACES Utility training data** (scitech, Academy Software Foundation,
2017-04-16, dataset UUID 09a6f5b3-6d14-4cd6-8913-ec95aa566960):
[190 training patches](https://github.com/AcademySoftwareFoundation/rawtoaces-data/blob/e9b8503cf8a0641f40e5345d9757bde60c15f423/data/training/training_spectral.json),
[Apache-2.0](app/src/main/assets/legal/apache/LICENSE-2.0.txt).
Argentroom Android contributors selected the 185 patches within the passive
reflectance interval, transposed them and quantized each sample to 16 bits
for the optional, local exposure fit. No endorsement or ACES certification
is claimed. The test-only evaluation sets are not packaged.

**California flora reflectance data**: Daniel M. Griffith (2023), *Dataset:
Variation in leaf reflectance spectra across the California flora partitioned
by evolutionary history, geographic origin, and deep time*, Zenodo,
[10.5281/zenodo.7537164](https://doi.org/10.5281/zenodo.7537164),
[CC BY 4.0](https://creativecommons.org/licenses/by/4.0/).
Argentroom Android contributors selected 12 representatives from the Tilden
corrected means, kept 380–780 nm every 5 nm, quantized reflectances to 16 bits
and added cluster sizes for weighting. These data remain under CC BY 4.0.
This adaptation does not imply endorsement. No warranties are given.

## ICC color profiles

The bundled ICC profiles under `engine/spektra-core/src/main/assets/spektra/icc/` are
redistributed from two upstream sets (carried over from spektrafilm's asset bundle) so the
export writers can embed a correct color interpretation. They are kept under their original
upstream filenames for traceability. See `engine/spektra-core/src/main/assets/spektra/icc/README.md`.

- **`icc/ellelstone/` — Elle Stone's well-behaved ICC profiles.** Copyright 2016, Elle Stone
  (http://ninedegreesbelow.com/). Licensed under **Creative Commons Attribution-ShareAlike 3.0
  Unported (CC BY-SA 3.0)**; attribution required. Upstream:
  https://github.com/ellelstone/elles_icc_profiles — license text:
  `icc/ellelstone/LICENSE-CC-BY-SA-3.0`. The profiles remain under their own
  license; no GPL compatibility or relicensing claim is made here.
- **`icc/saucecontrol/` — Compact ICC Profiles** by Clinton Ingram. Licensed under the **MIT
  License**. Upstream: https://github.com/saucecontrol/Compact-ICC-Profiles — license text:
  `icc/saucecontrol/LICENSE-MIT`.

## Argentroom and Silverphase port

Argentroom is an unofficial derivative. The Silverphase v1.2.5 film-rebate,
gate, perforation, manufacturer marking, fog, leak and optical date-back
algorithms in `engine/spektra-core/src/main/cpp/model/overscan*` were adapted
from Silverphase contributors / akinal5765-byte under GPL-3.0-or-later.
The source revision is
[061fc495e077643abc7686f65d306bc81aa836f3](https://github.com/akinal5765-byte/Silverphase/tree/061fc495e077643abc7686f65d306bc81aa836f3).
Android uses portable CPU exposure kernels and an independent outline rasteriser.
Its print Highlight Expansion also adapts Silverphase's EDR code. Argentroom
regularizes near-cancelling, mixed-sign linear RGB after sharpening; the
original eight print data tables are unchanged.

- Silverphase material covers were downscaled and re-encoded as WebP. See
  [ARTWORK.md](app/src/main/assets/legal/silverphase/ARTWORK.md) and
  [CC BY-SA 4.0](app/src/main/assets/legal/silverphase/Silverphase-Artwork-CC-BY-SA-4.0.txt)
  for the original attribution, changes and exclusions for third-party packaging.
- Argentroom Edge is a subset of outlines derived from Liberation Sans regular
  and bold, copyright Google (2010) and Red Hat (2012), under SIL OFL 1.1.
  [Font licence](app/src/main/assets/legal/silverphase/ARGENTROOM-EDGE-OFL.txt).

### Film Lab · community display look

[filmic](https://github.com/yingwang/filmic/tree/219e30356cc80ae90e98d78be2af5da149d49116)
by Ying Wang, MIT. Argentroom adapts the hand-tuned `Leica_Standard`
(`lc_standard`) in `Styles.kt` and the matrix and tone path of
`LutProcessor.kt` to RGB bands in `FilmicLcStandard.kt`. This is a
community approximation for 8-bit sRGB, not an official camera profile or
an endorsement. No vendor LUTs, firmware, sample photos or weights are included.

```text
MIT License

Copyright (c) 2026 Ying Wang

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```


### Optional photographic proof table

The native proof surface remains Compose. The optional animated proof tab in the official
Android package uses [Flutter 3.50.4](https://github.com/flutter/flutter/tree/fd84ba6db81a704a5cc59ea539c3ecc244c930b3)
(BSD-3-Clause and its bundled notices), Material UI 1.14.0 (BSD-3-Clause) and [PrismUI](https://github.com/chen08209/prism_ui/tree/9e728349ffc6c33b910be5fe602f8060d8cdc590)
(GPL-3.0; additionally Apache/MIT/BSD components identified in the upstream NOTICE).
The proof-enabled Android package includes those PrismUI notices and the complete Flutter-generated dependency notices. Native-only developer builds keep Compose without the guest.
See [the module](lab/proof_table/README.md) for build inputs and scope.
