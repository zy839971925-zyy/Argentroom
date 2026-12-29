# Scanner black/white levels: keep detail when a physical 18% anchor is unreachable

Fixed audit base: `0135753b868dfb585cf86b6fb366fed140ef16ca`. This is a
surgical shared C++ safety correction, not a new film profile, LUT, automatic
grade, exposure meter, or a redefinition of the paper-gamma normalization.

## Observed product failure, not a speculative device patch

The Android scanner black and white correction controls independently allow
0–1 sRGB display level. They tell the scanner which Y values to map the
measured optical references to. Their affine mapping is valid even when the
artist deliberately compresses everything into a high-key or low-key interval,
or selects inverted/equal levels.

The existing native color-reference service also tried to compensate the
physical film or paper exposure so that middle gray remains 18% linear.
For the affine correction `y' = m y + q`, the inverse is
`y_ref = (0.184 - q)/m`. When the selected levels do not bracket 0.184
(or m=0), no middle-gray target exists in the measured optical interval.
Nevertheless the historical helper computed `-log10(y_ref)`.
For black 0.60 / white 0.98, Portra/Endura produced a positive map
m=.78781254 but y_ref=-.16705686 and NaN exposure multiplier. Downstream
pixel clamps turned this invalid exposure into an essentially uniform white
image. For black 0 / white .10 the inverse was 14.8372, unattainable in paper
reflection; clipping to the density curve also erased nearly every tone.

Actual old and actual guarded native renders of a 96x8 twelve-level
linear-ProPhoto neutral wedge (.001–5.0), with noise, spatial effects and
automatic exposure disabled to isolate the failure, demonstrate:

| Real materials | Levels B/W | Old encoded output luma span | Guarded span |
|---|---|---:|---:|
| Portra 400 / Portra Endura | .60/.98 | 0 | .376750 |
| CineStill 800T / Kodak 2383 | .60/.98 | 0 | .381660 |
| HP5+ / Multigrade IV RC | .60/.98 | 0 | .379608 |
| Portra 400 / Endura | 0/.10 | .0001776 | .099513 |
| CineStill 800T / 2383 | 0/.10 | .00015566 | .099721 |
| HP5+ / Multigrade IV RC | 0/.10 | 0 | .099914 |

No slider was clamped, swapped, cleared or rescaled. These are synthetic
numerical controls rendered through real packaged material data, not measured
phone/film-negative color comparisons.

## Narrow policy and compatibility

- Use the *same* historical affine scan map for finite distinct measured
  references and finite active levels. This includes intentionally reversed
  targets (negative slope) and equal targets (constant luminance).
- Do physical exposure re-anchoring only when the finite inverse is strictly
  positive and within the measured reference luminance interval (allowing
  tiny prior-denominator rounding); its target interval must contain 18%.
  Otherwise the exposure multiplier is exactly one, while the user's scanner
  mapping is still applied. This means only unreachable legacy behavior
  changes; previously collapsed or invalid images are a bug, not a saved
  aesthetic to preserve.
- An active nonfinite level or a nonfinite/equal/reversed **measured optical**
  reference has no defined map at all; fall back to the uncorrected scan
  without changing saved controls. An unused nonfinite level is ignored.
  A nonfinite or nonpositive recovered exposure factor also falls back to one.
- The same helper serves positive direct-slide and paper print paths; the
  negative-direct-scan route remains unaffected. No settings/JSON schema
  change or ABI-tail extension is required. Existing cache keys already include
  the upstream inputs, so there is no new persistent versioned memo.
- Existing films, print curves, scanner viewing illuminants, gamma slider
  meaning, and physical exposure/midgray normalization are not otherwise changed.

The directed proof uses the actual `print_density_cmy` (and direct positive
`film_density_cmy`) taps to require the underlying density to be bit-identical
to no correction when the anchor is unattainable; the final scan must still
retain the requested compressed luminance and nonflat detail. For one-side
white .1, scanner black remains the measured stock's own reference; the
HP5+/Multigrade black is about .066 encoded, so its available .034 range is
obviously less than a two-side .1 range.

## Separate upstream issue, intentionally not changed

Spektrafilm's old `c1d0e44` reference curve calculation used print gamma.
[Commit a7f0f9a, print curves morph](https://github.com/andreavolpato/spektrafilm/commit/a7f0f9a5606fa9e7290af5d5fa2317e4a88598df)
explicitly changed both reference developments to nominal gamma 1.0. This is
still present in [current pinned 3bb2c2d color_reference.py](https://github.com/andreavolpato/spektrafilm/blob/3bb2c2d2801ff68b92019cf1dbcbb133d60832bc/src/spektrafilm/runtime/services/color_reference.py#L58-L68).
Unlike the unreachable inverse, this is a deliberate independent interpretation
of nominal scanner calibration versus tracking user creative paper gamma.
A separate temporary production A/B with only the reference gamma changed
found up to ~.034 encoded luminance differences at paper gamma .7 and .0082
at 1.4 for the three tested material pairs and common .01/.98 targets. No
independent optical print measurement establishes which artistic interpretation
is best, so this change does not adopt the nominal reference or rewrite the
historical gamma behavior.

The prior CineStill highlight headroom continuity work in this same base
already feathered highlight transitions and gracefully turns off direct exposure
headroom when halation radius/amount approach zero. Its ordinary stronger
back-reflection core is an explicit upstream look; available synthetic tests
cannot justify asserting that saturated daylight RGB cores must always be red.
No unrelated halation tuning is included here.

## Reproduction

The directed branch workflow builds the independently pinned old and current
production C++ source lists. It compares full 77 historical frame buffers
(old vs new; including all scanner toggle combinations, five paper gammas,
inverted levels, Fast, compensated and direct-scan routes), checks the prior
scanner B/W goldens, 21 unattainable cases' real density taps, nonfinite active
and ignored values, live exact preview memo hit/miss/restoration, actual forced
output bands, real Mesa Vulkan spectral print (the existing scanner XYZ-level
map remains correctly CPU-gated), and actual GPU print+scan when malformed
controls safely fall back to no correction, with Khronos validation. Android
uses the actual settings and recipe serialization through production JNI, then
the ARM64 native debug packaging. These are host/GPU-software-path validation,
not claims of a physical Qualcomm/Huawei/iOS device installation or formal release.
