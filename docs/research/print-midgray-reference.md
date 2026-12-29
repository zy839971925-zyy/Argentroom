# Film gamma, rather than paper gamma, in the optical print exposure reference

## A real coupling; not a new grade or measured stock claim

Fixed audit base: `0135753b868dfb585cf86b6fb366fed140ef16ca`.
This scalar reference is upstream of paper development. The paper gamma correctly
controls *paper* density curves, but previously also entered the reference
calculation of the developed *negative*. That makes a print's automatic midgray
compensation depend on the wrong emulsion whenever the two gammas differ.

Primary source: [Spektrafilm 3bb2c2d, filming.py, lines 136–143](https://github.com/andreavolpato/spektrafilm/blob/3bb2c2d2801ff68b92019cf1dbcbb133d60832bc/src/spektrafilm/runtime/stages/filming.py#L136-L143)
develops the neutral reference with the **film** rendering density-curve gamma
before multiplying dye densities by the printing illuminant. Its [printing
stage](https://github.com/andreavolpato/spektrafilm/blob/3bb2c2d2801ff68b92019cf1dbcbb133d60832bc/src/spektrafilm/runtime/stages/printing.py)
uses that negative-derived spectral density for normalization. Argentroom's
`runtime/print_digest.h` already documents gamma as film gamma and
`exposure_factor_for_gray` actually interpolates the film's measured curves;
the incorrect use was the `run_print` argument in `spektra.cpp`.

Write F(g, E) for the positive paper exposure factor obtained by developing
0.184 times 2^E gray in the film at gamma g, then integrating the negative's
spectral transmittance against the filtered enlarger light and paper response.
Reference mode 0 retains F(paper gamma, E); mode 1 supplies F(film gamma, E).
The existing four combinations of normalization and automatic print compensation
remain intact: compensated/uncompensated ratio, F(g,E), F(g,0), or unity.

No filter, global hue shift, negative sensitometry, dye spectra, paper profile
data, or independent scanner B/W reference is changed here. This does not claim
a physical sample measurement and is not a fix for all import or camera exposure
issues. In particular, JPEG camera ISP processing cannot be recovered from these
three channels. Both physical gammas equal to one means identical native arithmetic.

## Version/compatibility

- C ABI defaults (and standalone low-level Kotlin defaults) retain mode 0;
  all native binaries must be rebuilt together for the additive struct tail.
- Fresh Android editor recipes explicitly encode `print.midgrayReferenceModelVersion=1`.
  A historical complete recipe without that key decodes as 0, not as today's
  constructor default. Existing film and paper gamma values are retained.
- The print exposure panel offers an explicit reversible switch with a legacy
  explanation. Per-category reset, partial recipes and sparse built-in presets
  cannot unexpectedly change the compatibility definition. Older full looks
  retain mode 0 until the user requests the change.
- Save/reopen/undo and preset amount anchors carry the integer model. It is
  categorical rather than an invented fractional physical definition. Unknown
  or fractional persistent model versions fail before mutating live state.
- The exact print-density memo folds the selected mode and its independent native
  film gamma (film pixel contents alone do not establish the reference). The
  existing Fast LUT already keys the actual exposure factor. Native scan-only
  and digital intermediate routes do not perform an optical print reference.

The native defaults intentionally do not claim that Apple/Harmony clients have
already adopted the new Android recipe field. Their separate UI and basic recipe
implementation continues its historical default until explicit integration and
cross-platform numerical verification.

## Reproducible discriminating evidence

The small fixed 64x8 eight-tone neutral linear-ProPhoto wedge isolates the real
film/material/paper exposure arithmetic (AE disabled, no stochastic grain,
glare, halation or scanner unsharp). It uses the actual C++ engine with built-in
Portra 400 / Portra Endura, CineStill 800T / Kodak 2383 and HP5+ / Multigrade IV RC
profiles; six pairs of film/paper gammas and -2, 0, +2 EV. The initial
one-argument A/B, changing only the reference gamma, demonstrated:

| Stock / paper | EV | Historical RGB midgray | Film-gamma RGB midgray |
| --- | ---: | --- | --- |
| Portra 400 / Endura | -2 | .811887/.820232/.830664 | .442386/.456970/.483855 |
| Portra 400 / Endura | +2 | .130511/.147596/.151943 | .432261/.460531/.486068 |
| CineStill 800T / 2383 | -2 | .797653/.776447/.753634 | .445969/.452642/.471900 |
| CineStill 800T / 2383 | +2 | .096017/.143091/.147477 | .440770/.456097/.471521 |
| HP5+ / Multigrade | -2 | .581077/.581155/.581138 | .378059/.378113/.378101 |
| HP5+ / Multigrade | +2 | .205168/.205200/.205193 | .378059/.378112/.378101 |

Film Gamma .7, paper Gamma 1.4; the independent native reference gives Portra
+2 EV factor-relative-to-unity film -.358745 EV vs paper +.46807 EV. This is
not a proposal to force all images to middle gray: the existing compensation
switch and tone dependence remain; it fixes the specific optical neutral
reference. Default unity gamma and EV-comp golden behavior remain the legacy
oracle.

The branch workflow compiles both the independently pinned old engine and
candidate using production source lists and equal FP32 flags and requires the
54 historical rendered frame buffers to compare byte-for-byte. It also checks
the 54 candidate comparisons, the nine unity cases, six actual Fast/Exact pairs,
all three material pairs' no-balance/direct/DI routes and exact memo transitions,
and actual Mesa Vulkan printing with the Khronos validation layer. No claim of
physical Snapdragon/mobile timing or color-chart measurements is made.

Android host validation exercises explicit model ownership, complete historical
JSON vs fresh state, partial edits, persistence/undo, categorical blending,
real C++ JNI render digests and the actual print-exposure Compose panel at
320dp / 2x text, followed by a separate unsigned-for-release ARM64 debug build.
The host run is not a phone installation or a formally signed release.
