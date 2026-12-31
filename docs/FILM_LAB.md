# Film Lab · reading the evidence

Argentroom keeps its original recipes. A physical response, matching another
application, and preserving the appearance of a photograph are **three
different tests**. No reference roll, scanner target or matched photograph is
bundled. A pleasing grade or a low numerical error against a model cannot
certify a real emulsion. Conversely, an intended yellow-green bias is not a
reason to rotate every stock's green hue.

[Validation report and reproduction commands](FILM_LAB_VALIDATION.md) · [One row per stock](data/colour-audit.csv)
· [Positive H&D, passive limits and historical transparency targets](SLIDE_TRANSMISSION.md)

## A spectral observation, not an RGB preset

The **Spectral fit** input option first uses the existing radial CIE xy gamut
compression. It then compares two independent predictions for each reference
patch under the selected stock's own D55 or tungsten source:

1. Integrate reflectance × reference light × layer sensitivity, including any
   chosen glass or UV/IR passband. Normalize each layer to a perfect reflector.
2. Integrate XYZ from the same specimen, then sample the actual 192 × 192
   Hanatos t/c table using the production Mitchell interpolator. This path
   includes the normal adaptation window.

Their difference in log₂ exposure is centered across the three layers to
exclude a common exposure shift. Fit a regularized nine-term chromaticity
surface plus twelve local Gaussian terms in four robust least-squares passes. A single weight per patch reduces
the influence of poorly reconstructible spectra. The field is flat around
neutral, continuous away from it, and bounded to ±0.40 stop per layer. It is
baked into the ordinary film table on cache miss. It does not change a dye,
rotate a hue, modify a source photograph or require an inference service.

This is a **conditional estimate**. Metamers can have the same RGB but respond
differently on film. A different lens filter, paper, development or scan can
change the final cast. Silver film, a disabled window, an explicit adaptation
surface, spectral blur or an unsuitable table keeps the XY path without the
additional fit. Film Lab is not a replacement for a reference scan.

### Training data

185 of the 190 [RAW to ACES training patches](https://github.com/AcademySoftwareFoundation/rawtoaces-data/blob/e9b8503cf8a0641f40e5345d9757bde60c15f423/data/training/training_spectral.json)
at 380–780 nm, 5 nm intervals, qualify as passive reflectances (five have
samples above unity). The generated table is unsigned 16-bit reflectance, not a
photograph or a learned color look. The importer verifies the exact revision
and licence before emitting the header. No download occurs at build or run
time. To verify from a local copy of that JSON:

```sh
python3 tools/lab/training_table.py /path/to/training_spectral.json --check
```

Paints and foliage with similar chromaticities can have *opposite* errors.
A first, general-only fit improved the aggregate CIE 2017 test set and
regressed on real Tilden foliage. Rather than shifting all greens, the second
fit uses 12 observed leaf reflectances as additional supports. Cluster
centres are chosen jointly in the D55 and tungsten t/c planes, snapped to
actual samples and weighted by the square root of their population. Their
responses are integrated anew for each stock, through the same glass as the
image. Local basis widths are 0.021/0.062 (D55) and 0.012/0.038 (T).
All terms share the zero plateau at the white point. No image classifier,
foliage mask, hue rotation or guessed RGB-to-spectrum inverse is involved.

```sh
python3 tools/lab/leaf_table.py /path/to/Griffith-etal-2022-Tilden-ASD-spectra-corrected-means.csv --check
```

Data attribution, licence and modifications: [project notices](../NOTICE.md).
The film-profile licences have separate terms from the reference table.

## Reproduce the stock audit

Use Python 3.11+ in an isolated environment with NumPy, SciPy ≥ 1.12 and
`colour-science==0.4.7`. Build the native probe with the same compiler and flags
for both paths. Set a fixed worker count; do not compare timers across machines.
The following are **host CPU diagnostics**, not phone export times.
The historical `--shipping` name selects the `-O3` fast-math stress leg;
omit it for the `-O2` host leg. Neither reads the
[actual Android compile commands](ANDROID_PIPELINE_CHECKS.md#which-optimization-did-gradle-use):

```sh
export SPK_NUM_THREADS=2
python3 tools/qa/portable_suite.py --init quality
python3 tools/quality/film_matrix.py --shipping --csv /tmp/film.csv
python3 tools/quality/spectral_audit.py /tmp/stock-audit --samples --headroom --ablations
```

The fixture contains a neutral ramp, linear controls and CIE test colors plus
BabelColor reflectances rendered under D65, illuminant A and LED-B3
(380–730 nm common range). These evaluation datasets come from the local
colour-science installation. They are not included in the application. Images
are linear ProPhoto inputs; the display comparison uses sRGB and CIEDE2000 in
D65 Lab. Hue differences are signed in the chromatic plane (green toward
yellow is negative), and masked below C* 5. Clipping is counted separately.
Spatial effects, grain and metering are off; this isolates chromatic behavior
rather than testing 800T halation or a complete editor export.

**Film modeling powered by spektrafilm**, by Andrea Volpato,
https://github.com/andreavolpato/spektrafilm. See the
[profile and LUT licence](../app/src/main/assets/legal/spektrafilm/SPEKTRAFILM_LICENSE.txt)
and [changes](../app/src/main/assets/legal/spektrafilm/CHANGELOG.txt).

## Colour intents and compatibility

Classic preserves the legacy input and scanner (no new hue curve). **Balanced**
and **Studio** both apply a CAT16-aligned spectral-locus input; the output knee
is OKLCH or CAM16-UCS respectively. The fourth intent pairs the experimental
stock observer with OKLCH. Intents are derived from two existing fields and
committed together. A manual combination is **Custom**, not overwritten when
changing stock, desk, or reopening a preset.

* The older D55 branch adapts ProPhoto to the negative with CAT02. The 3200 K
  branch already uses CAT16. The current desktop reference uses CAT16 for both.
  Correct D55 on the new path at **LUT build time** with
  `T = M_CAT16 × inv(M_CAT02)`. For each old cell with `u = (x,y,1-x-y)`,
  `v=T u`, `b=sum(v)`: compress the chromaticity of `v/b` and multiply the
  result by `b`. Without the last step, a nominal chromaticity fix also changes
  exposure. The native constant-table test verifies this gain. This reuses the
  same radial resampling pass and does not add any per-pixel matrix multiply.
* The optional amber control is a legacy **additional** D50→2856 K creative
  Bradford transform. It is not a model of the transmission spectrum of a
  particular glass filter. The native tungsten profile already adapts to its
  own reference. Check the amber filter, RAW white balance and creative white
  balance before diagnosing a yellow cast. Legacy settings retain their exact
  numeric behaviour.
* The Fast planar scan applies the same boundary tables and double-precision
  colour kernels one pixel at a time, before blur, sharpening and EDR. It does
  not allocate a full-frame double RGB image just for gamut compression. A
  deferred edge shortcut that cannot apply the knee stays restricted to Off.
* The CAM16 mathematical interface retains the signed upstream extension.
  Display scans resolve non-positive luminance/lightness to black rather than
  reintroducing spurious hot pixels in an inverse with an undefined chroma.
  Clamping after blur alone cannot protect neighbouring pixels.

Additional model checks from the same directory:

```sh
python tools/quality/observer_audit.py /tmp/observer.csv --shipping
# Optional: provide the original corrected means from the DOI below.
python tools/quality/observer_audit.py /tmp/foliage.csv --shipping \
  --reflectances /path/to/Griffith-etal-2022-Tilden-ASD-spectra-corrected-means.csv
python tools/quality/observer_audit.py /tmp/japan.csv --shipping \
  --reflectances /path/to/Reflectance_v1-2.csv
# Add --subset leaves for the 70 accepted leaves, --original to exclude Lab stocks.
```

[Griffith et al., corrected Tilden field spectra](https://doi.org/10.5281/zenodo.7537164)
([CC BY 4.0](https://creativecommons.org/licenses/by/4.0/)): the script selects
380–780 nm at 5 nm, rejects one row with negative reflectance in that range and
checks the exact source file SHA-256. `SHA256(OTU)[0:8] mod 4 == 0`
selects 117 diagnostic spectra, disjoint by operational taxonomic unit from
the 513 training candidates. This split and the CIE table **informed model
selection**; neither is a blind external evaluation. The whole Tilden set
had already exposed the first model's failure.

[Morimoto, Zhang, Fukuda and Uchikawa](https://doi.org/10.5281/zenodo.5217752)
([CC BY 4.0](https://creativecommons.org/licenses/by/4.0/), [paper](https://doi.org/10.1364/OE.441063))
provide a geographically separate dataset of Japanese natural objects.
Evaluation uses the authors' 307 rows marked “Used in analysis”, including
70 leaves, not all 359 recorded rows. The reflectance file is not packaged
in the app. No input files are automatically downloaded. Reference-light tests pass the *same* known reflectances through a
direct spectral integral and a three-channel camera input, then replay the
measured log-exposure vectors through the same development and scan. This is a
controlled comparison against the selected model, **not** a physical-film
ground truth or a proof that a film should render foliage identically to sRGB.

## The twelve materials

The original 117 film and nine print profiles keep their identifiers. The
[138-entry catalogue](../tools/lab/catalogue.csv) records a source, revision,
licence, data hash, adaptation and evidence class for each material. **U**
is inherited data, not a score. **B** means a fit from published response data
for documented conditions. **C** means technical literature constrains an
independent model. **D** means a design hypothesis. **A** would require
matched physical targets and independent checks. No Lab asset claims A.

| Material | Evidence | How to see the difference |
| :--- | :---: | :--- |
| Double-X 5222 | B | A new D-96 cinema negative; compare detail in a dark coat at 4:00 and 12:00. The existing Double-X stock remains separate. |
| Tri-X 7266 | B | A one-minute silver reversal process at 24 °C. Use direct scan for a positive, not the still-film Tri-X paper chain. |
| Silver Print 2302 | B | Pair this transparent D-97 print stock with a negative. Use development time, not a variable-contrast paper grade. |
| Altitude D | C | Clear-base aerial family. Broad red response and a 0.78 midscale gamma inside the documented range. Not a measured 2460. |
| Silver R | C | A panchromatic silver transparency with 1.1 gradation. Direct positive scan without paper. |
| [Prism 64](OPTICAL_SUPPORT.md) | D | An explicit counterfactual: same direct slide and known data as Kodachrome 64, but twelve inferred short-wave dye entries. Compare white walls and foliage. This is not a fresh measurement or a more accurate reproduction claim. |
| [Quartz 25](SLIDE_TRANSMISSION.md#4-quartz-25) | D | A bounded clear end on a separate K25-derived direct positive. Try a bracket on white walls: fewer false-colour highlights but less separation in the last few stops. Does not override the source slide. |
| Blue Hour | D | Orthochromatic negative: compare a red sign and a blue sign. The relative change occurs at exposure, not by desaturating the scan. |
| Nocturne T | D | A tungsten negative with a retained-silver hypothesis in the developed density. Try a bright lamp and deep shadows. |
| Umber Fibre | D | Seven calibrated contrast settings on a warm silver support. Compare paper white beside a neutral border. |
| [Lumen 40](REFLECTION_SUPPORT.md) | D | An experimental lighter paper base, with bounded changes to two layer peaks. Retains the dye spectra and uses its own printer lights and SDR shoulder. No reference target identifies our paper. |
| Carbon Print | D | A second silver-retention experiment, this time after the negative. It changes the print density rather than the scene exposure. |

**A paper-light exercise.** In Pro, use a colour negative and Ultra Endura
or Lumen 40. Print → Compare Ultra and Lumen 40 compares two previews using
the current frame and each paper’s own neutral pack. Look at paper white,
skin and shadow detail, then decide whether to change paper. This requires a
negative and a print path, not a direct positive or digital intermediate.

**A two-clock exercise.** Start with Film Lab Double-X and Silver Print 2302.
Leave the print at 5:00. Compare the negative under D-96 at **4:00 / 5:00 /
6:30 / 9:00 / 12:00**. Restore the negative to 6:30, then compare the D-97
print at **2:00 / 3:30 / 5:00 / 7:00 / 9:00**. Both clocks refer to 21 °C in
this model. Each is an actual sampled process column, not a linear interpolation
of the centre curve or instructions for operating a darkroom.

The clock stores the canonical stock and a time in seconds. Missing or unknown
times resolve to the centre. A non-centre time selects a private profile before
JNI dispatch, after proof retargeting. Cache entries use the resolved identity.
An ordinary stock never receives another stock's process, and no hidden curve
is listed as a separate material.

### Reading the curve source

In either editor, open the film or print curves and expand **Model source**.
For example, 800T identifies its Spektrafilm/Silverphase lineage and
VISION3 500T model reference. This is an ungraded derived model (`U`):
the parent spectral and characteristic curves and neutral print filters stay
unchanged; the model changes the backing/reflection behaviour. It does not
assert that all measured properties of the two processed films are equal,
or a manufacturer relationship between this app and any film maker.
[CineStill's product/processing FAQ](https://cinestillfilm.com/collections/for-beginners-gift-guide/products/800tungsten-c41-36exp-35mm-high-speed-color-negative-135) and
[exposure-index guidance](https://help.cinestillfilm.com/hc/en-us/articles/360028874632-How-do-I-rate-CineStill-800Tungsten) distinguish C-41 and ECN-2
contrast/density and effective EI. No independently measured 800T C-41
sensitometric curve is present here. The community LC look is applied after
scanning; its film link deliberately shows the underlying material, not a
fictitious LC emulsion.

B, C and D describe **how the model was built**, not how attractive it is
or how a particular photo will reproduce. Imported U records are ungraded
here, not a fourth quality tier. The source row identifies the family,
supporting material where applicable, source revision, model terms and a
short SHA-256 fingerprint. Full credits and document links remain below.

The inspector checks the **opened** file against the offline
[curve index](../app/src/main/assets/silverphase/curve_sources.json).
The 138 profiles and eight non-default development variants have separate
bindings. For example the 300 s and 540 s Double-X developments have
different digests. Only CRLF is normalized to LF. An absent index, unknown
ID, changed grade or mismatched content suppresses the source card and
grade, not the curves. This is a consistency check, not a digital signature.
It runs in the curve browser, never when selecting stock, rendering or saving.

### Sources and reproducible builds

[Materials and references](../tools/lab/materials.json) identify sources,
process assumptions, links and checksums where available. Kodak, FOMA and
HARMAN documents inform constraints; the project does not redistribute their
charts. The three cinema fits use data from
[Spektrafilm](https://github.com/andreavolpato/spektrafilm/tree/6cd00c8d4f30b5b550f50f4bbd3753c9f2a48507)
and can be checked against the corresponding
[darktable data](https://github.com/darktable-org/darktable-spektrafilm/tree/b15cfe18fb35ec15084f78c986b0ebc730338e6e).
These copies of related source data are **not** independent observations.
See the [modifications and attribution](../app/src/main/assets/legal/spektrafilm/CHANGELOG.txt).
Source data and adaptations retain their own licence; source-code terms do
not relicense the data.

Check offline regeneration from the repository root. Use the same Python
environment for both passes. The normal app build needs neither Python nor a
networked data import. Keep **two** Spektrafilm checkouts:
`3bb2c2d` for the desktop engine comparison above, and `6cd00c8` for the
three single-emulsion profile families below. The former does not contain
those three data files. The importer verifies the licence and source hashes
before working with the profile values.

```sh
python3 tools/lab/build_profiles.py --check
python3 tools/lab/catalogue.py
python3 tools/qa/portable_suite.py --init lab
python3 tools/lab/cinema.py /path/to/spektrafilm-6cd00c8 --check \
  --darktable-data /path/to/darktable-data-b15cfe1
python3 tools/quality/cinema_process.py --shipping --csv /tmp/cinema.csv
```

To change the model, work on a separate branch. Use
`tools/lab/build_profiles.py --sandbox DIR --seeds` to inspect initial values.
`tools/lab/calibrate.py` and `tools/lab/silver_grades.py` both accept
`--probe PATH --check` for a compatible host spectral probe. Their
`--solve` modes update the fitted packs, not the originals. Regenerate with
`build_profiles.py --install`, review the hashes, then regenerate
`tools/upstream/gen_upstream_parity.py --write` and `tools/lab/catalogue.py --write`.
A neutral pack balances channels at a defined reference. It cannot establish
how the colour of skin, foliage or a particular scene ought to look.
