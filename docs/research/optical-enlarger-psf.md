# Optical printing lens PSF: project negative light, then develop paper

Independent research on Argentroom baseline
`0135753b868dfb585cf86b6fb366fed140ef16ca`. The historical Android
"Enlarger lens blur" scalar was marshalled, stored, and shown (the expanded
panel explicitly marked it inactive), but the native printing stage never
consumed it. This change realizes the previously missing optical operation,
not a new film profile, global hue/saturation compensation, scanner blur,
or a claim to have measured a particular enlarger lens.

## Primary and independent references

- [Spektrafilm 3bb2c2d, printing.py](https://github.com/andreavolpato/spektrafilm/blob/3bb2c2d2801ff68b92019cf1dbcbb133d60832bc/src/spektrafilm/runtime/stages/printing.py):
  film transmission is spectrally integrated into paper exposure, multiplied
  by the enlarger factors, diffused in **linear light**, then converted to
  log10 for development. Its [params schema](https://github.com/andreavolpato/spektrafilm/blob/3bb2c2d2801ff68b92019cf1dbcbb133d60832bc/src/spektrafilm/runtime/params_schema.py)
  exposes `enlarger.lens_blur`, but the pinned printing stage has no such
  consumer. Public upstream HEAD still matched this pin when researched.
- [Silverphase 061fc49 printing.cpp](https://github.com/akinal5765-byte/Silverphase/blob/061fc495e077643abc7686f65d306bc81aa836f3/engine/src/core/printing.cpp)
  and [darktable c3f5a8a spektra_sim.c](https://github.com/darktable-org/darktable/blob/c3f5a8a1c9dedafca5921292787048f3b85d702e/src/common/spektra_sim.c)
  were examined as derived implementations. No identically named enlarger
  lens scalar consumer was found. Do not claim this is a newly discovered
  exact Python/Silverphase/darktable port.
- [Fotufilm 046f9d0 PrintMTFTests.swift](https://github.com/DhaliwalX/fotufilm-engine/blob/046f9d07c6fd7c894fab1b1b51200ffa823312de/Tests/FotufilmCoreTests/PrintMTFTests.swift):
  independent implementation/tests validate physical sampling scale, optical
  rerouting for paper versus direct slides/negative viewing, broadened
  printed grain, and the important asymmetry of spreading light versus
  averaging density. Its layered model itself says illustrative transport
  is not measured construction for most commercial films. No Fotufilm data
  was copied into any profile.
- [Nikon EL-Nikkor optical enlarger history](https://imaging.nikon.com/imaging/information/story/0064/index.html)
  explains projection of negatives onto photographic paper;
  [Ilford darkroom guide](https://www.ilfordphoto.com/beginners-guide-darkrooms/)
  and [paper exposure testing](https://www.ilfordphoto.com/exposure-testing/)
  establish the separate optical exposure and development operation.
- [Kodak VISION 2383/3383 technical information](https://www.kodak.com/content/products-brochures/motion-picture/KODAK-VISION-Color-Print-Film-2383-3383-technical-information.pdf)
  gives the print **emulsion's** MTF and exposure/characteristic curves,
  not the measured enlarger lens MTF. We do not turn those film curves
  into a guessed lens sigma or alter the proprietary stock response.

## New physical operation

With the existing negative's density (D(x,y,lambda)), filtered enlarger
illumination (E_lambda), and print sensitivity (S_k(lambda)), the paper
light is

    R_k(x,y) = C * sum_lambda E_lambda * 10^(-D(x,y,lambda)) * S_k(lambda)

where C includes existing midgrey/exposure decisions and the established
preflash/contrast-mask terms are retained. A chosen achromatic, normalized
Gaussian PSF convolves **R_k**, not D, not log10(R_k), and not the already
developed output JPEG:

    sigma_samples = sigma_equivalent_film_plane_um / actual_film_pixel_size_um
    R'_k = G(sigma_samples) * R_k
    print_log_raw'_k = log10(max(R'_k,0) + 1e-10)

The same reflected-boundary Gaussian functions used by existing lens
effects are reused. A wavelength-independent spatial PSF commutes with the
linear spectral sum, allowing us to blur paper-record light instead of
retaining 81 enormous wavelength planes. This is an achromatic
shift-invariant lens approximation, not a measured off-axis/chromatic
aberration model or exact individual optical printer simulation. The
paper's own density curve and scanner remain separate and unchanged.

The slider is now explicitly **equivalent negative-plane µm** (0–20).
Its resolution-dependent pixel sigma derives from existing real negative
pitch (including crop/physical frame geometry), so twice the sampling
density gives twice the pixel sigma, not a different physical lens. A
zero-radius sampled FIR is identity; extreme pathological pitches cap
sigma at 256 pixels to avoid invalid support calculations. An ordinary
direct-to-scan or true digital-intermediate route has no paper projection
and never uses this effect.

### Legacy and new recipes

Historical recipes saved an inert number, including potentially nonzero
values. Their existing visual output must not silently change:

- A missing `enlarger.lensBlurModelVersion` or any unknown version with a
  nonzero stored value retains that value and sends **0 effective sigma**
  to JNI. New or explicitly edited values set version 1.
- The real editor shows a legacy dormant notice and an **Activate optical
  blur** action. Moving the slider is also explicit activation; opening,
  editing other controls, undoing, serializing, or reloading is not.
- Old zero values remain identity and do not acquire a dirty chip. The
  stored value/model version participates in category reset and history.
- Preset amount interpolates effective physical sigma when mixing an
  active and a dormant look, while the exact source endpoints retain their
  original stored numbers/versions. It never jumps to old inert blur when
  crossing 50%.
- The native ABI's existing float is unchanged but now consumes only the
  verified effective value. New direct C API callers choosing a nonzero
  positive sigma explicitly request the new physical operation.

### Fast, Exact, GPU and memory

Exact uses the real paper irradiance plane and the existing double Gaussian
operators. CPU Fast reuses the already verified pointwise Fast maps,
splits the original exposure (log10) table at the *linear light* coordinate,
applies the identical spatial PSF, then uses the same existing paper curve
and scan lookup. A LUT lattice is never blurred when built. No change to the
ordinary fused zero path. The pointwise resident Vulkan route declines
active spatial blur; on an available device the actual GPU spectral
integral/scan may run, with the same intervening CPU PSF.
Opt-in blur plus other spatial features follows the correct existing
staged path. Banded renders add the optical support to both film+print
and print-only margins because the blur is sequential, not an independent
parallel mixture. The new nominal 4M-pixel band target limits the added
light/plane/FIR scratch, but overlapping margins and the rest of the
engine's buffers still count; this is not a measured cap on total RSS.
The print-density memo keys the active control. Colour-only `.cube` baking
forces it off. Default known sRGB/RAW/film and profile data are not modified.

## Executed local proof (x86-64 Linux CPU, two requested workers)

Separate builds of the actual old/new production C++ source lists (O2,
same flags, not Python replacement). Old/new 161x513 whole outputs for
Fast zero, Exact zero and direct scan zero are byte-identical; native
historical nonzero 20 inert is exactly new effective zero. Zero-path
regression gates are maintained in the directed workflow.

An independent direct two-dimensional reflected Gaussian of the actual
paper-stage zero exposure, expanded into linear light, agrees with the
real candidate FIR output (37x29, Portra 400 / Portra Endura, sigma=1.42):
worst log-exposure absolute error 5.9605e-8. Averaging the log domain instead
would disagree by 0.258809. Uniform-light control remains constant.

Physical scale: 20 µm on 35mm at 2048px resolves to 1.17028571px; 4096
resolves to 2.34057143px; 70mm at 4096 again 1.17028571px.

| Actual rendering | Control | Observed maximum absolute RGB error / RMS |
| --- | --- | --- |
| 161x513 Portra/Endura, Exact FIR | whole vs 6 bands | 0 / 0 |
| Same, CPU Fast FIR | whole vs 6 bands | 0 / 0 |
| Portra/Endura + actual contrast-mask | whole vs banded | 0 / 0 |
| 97x1601, Super 8 pitch, IIR + scanner lens blur | whole vs 21 bands | 5.96e-8 / 1.48e-9 |
| 161x513 CineStill 800T / Kodak 2383 | active Fast vs Exact | 0.0003456 / 0.0000881 |
| 161x513 Ilford HP5+ / Multigrade IV RC | active Fast vs Exact | 0.0000220 / 0.00000139 |
| 384x512 real public indoor photo, Portra/Endura | Fast vs Exact zero | 0.0012004 / 0.00002886 |
| Same photo, optical active | Fast vs Exact | 0.0011883 / 0.00002569 |

The real photo is the public CC BY-SA
[Google HDR+ dataset](https://hdrplusdata.org/dataset.html) final JPEG
`0127_20161018_111029_303`, pinned SHA-256
`10d5c5e7b830546ef60c1166aa72870a265d5e7ef65baf96e92f246c530e273d`.
Its actual ICC is converted to sRGB and linear ProPhoto for a frozen
display-referred optical stimulus, not called a native RAW/film truth.
The active lens effect changed the real final RGB (max 0.70779, RMS
0.05842 at the deliberately small 8mm optical demonstration format).
Both positive slide and negative direct scan with/without a lens setting
are bit-identical. Preview zero → active → zero returns identical first/last
output, proving cache identity. `.cube` with/without lens is byte-identical.

Reproduce with `tools/research/enlarger_psf/build_host.py`,
`probe.cpp`, and `make_scene.py`, or the independent workflow
`.github/workflows/enlarger-optical-proof.yml`. The latter builds actual
CPU and explicitly selected Mesa Vulkan, checks GPU stage counters and
validation messages, compares the old pinned source, and verifies Android
JNI recipe persistence and the actual editor panel. No physical
Android phone or measured optical lens is claimed by a host result.
No downloaded image or output photograph is committed or uploaded.

## Measured benefit of preserving Fast's split maps for optical printing

The first implementation correctly fell back to full spectral print and
scan on an active CPU Fast PSF. That was unnecessarily expensive. We
compared two builds of the same candidate engine differing **only** in
Fast lens route eligibility: the control forced the proper Exact
print/scan stages after Fast filming; the candidate kept the original
Fast LUT exposure/curve/scan maps separated at the light PSF.
Identical Portra 400/Endura, 768x1024 frozen public indoor photograph,
16mm frame, 20 µm optical sigma, CPU Fast, no stochastic effects, no full
frame memos, two requested workers. Each process had one separate warm-up
render; five A/B rounds alternated execution order.

| Whole warm render on contended x86-64 host | Actual five wall ms | Median |
| --- | --- | ---: |
| Exact print/scan fallback (same Fast filming + physical PSF) | 4546.31, 4964.68, 7311.58, 4302.69, 11310.90 | 4964.68 |
| Existing Fast maps split at linear exposure PSF | 519.673, 607.753, 1017.220, 597.284, 548.782 | 597.284 |

Final matched output had 2,359,296 actual finite values, max absolute RGB
difference 0.00119042, RMS 0.00002638, p99 0.00007379. The distinct
zero-sigma existing path remains bit-identical; no claim that the whole
software or Android handset runs 8.31× faster. This measurement concerns
the new active optical Fast route versus a correct but inefficient first
implementation on this host. GPU routes need separate real stage counters.
The ample A/B variance is disclosed. The separate first call (LUT build)
is excluded from both legs alike.

For reproducing this local A/B use `bench.cpp` and
`make_scene.py ... large`. Make a temporary, untracked copy of spektra.cpp,
change only `fast_lens_ok` to the zero-sigma check, and compile that
translation unit alongside the same candidate stage objects. Link the two
libraries separately, warm the engine once per process, alternate order,
and compare actual output bytes/values and wall time. No diagnostic test
override or second blend path is shipped.
