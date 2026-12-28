# Output verification: file identity, privacy and gain maps

## Which file is about to leave the editor?

After a JPEG save with location, turn location off and press Share. Do not infer
redaction by reading a gallery URI: the platform may hide EXIF on read without
changing one byte in the file. A new JPEG must be written. Changing to PNG must
select another file again, not a renamed or relabelled JPEG. None of these choices
deletes or modifies an earlier copy.

The host test uses a synthetic bitmap with fictitious coordinates. It runs the
actual export state, source EXIF reader, bitmap encoder, EXIF writer, publication
transaction, result claim and chooser creation. It replaces MediaStore with
separate files, refuses stream reads after publication and captures the chooser
without starting it. For each chosen URI, it checks the file **directly**, including
MIME, signature bytes, dimensions, coordinates and altitude. The first JPEG must
have the coordinates, the second JPEG retains the model without location, and
the PNG must have none. Input and first-save SHA-256 must remain unchanged. This
does not test a particular phone's MediaStore, permissions, receiving app or UI.

## Ultra HDR: the scene layer is not the film image

The SDR base and gain map have different jobs. Ordinary JPEG, PNG, TIFF and the
editor preview do not use this gain-map projection. For an eligible Ultra HDR
export the scene tap keeps a single linear ProPhoto luminance per map cell, not
three emulsion exposures. It cannot recover the exact RGB film halo. Its purpose
is to let highlights and nearby bright reflections rise together on HDR displays.

- Strong and weak backings use Gaussian bounces, as does an explicit High
  override (`none`: 0.30 / 0.10 / 0.015). Off skips glow.
- Follow film on a bare-base stock (`no`, currently 800T) follows the fitted
  reflection, not that override. The native layer totals are 0.30 / 0.03 / 0.003.
  The effective base thickness is 120 μm × spatial scale × √amount. The crop
  does not change film format. A resize changes μm per output cell.
- For a neutral source, take each layer's reflected fraction after its own
  normalization, then project to luminance. For renormalized amount `a` and layer
  strength `s` this is `a·s/(1+a·s)`. The remaining mass stays direct. For additive
  mode use `a·s` and keep direct light unattenuated.
- Directly using signed lobes with rounded, coarse box filters can introduce
  negative rings. Instead fit two non-negative lobes with σ = 2 and 5 times the
  effective base thickness. Solve for one energy split at unit strength, holding
  total mass fixed. This takes two separable blurs rather than the old default
  three, with the same working planes. It is not an end-to-end speed measurement.

The Python check reads the repository's [native PSF](../engine/spektra-core/src/main/cpp/model/halation_psf.h)
and measures absolute error in the fraction of neutral reflected light inside
each of 256 radii. At unit strength with renormalization, the old 65 μm bounce
proxy misses by up to 0.754; the new continuous proxy misses by up to 0.039.
These are **normalized radial energy errors**, not colour errors or fractions of
total pixel brightness. The Kotlin impulse check separately covers box rounding,
different map scales, normalization, the amount law, narrow crops and an RGB gain
map. No change is made to the original optical data or film layers.

## Reproduce

From the repository root with the project's Android toolchain:

```sh
python3 tools/quality/verify_hdr_projection.py
./gradlew -Pspk.abis=arm64-v8a :app:testDebugUnitTest \
  --tests '*.HdrSceneGlowTest' --tests '*.SceneHighlightTapTest' \
  --tests '*.SceneTapCoverageTest' --tests '*.HdrGainMapTest' \
  --tests '*.ExportLocationHandoffTest' --tests '*.ExportRuntimeCancellationTest' \
  --tests '*.ExportSourceExifTest' --tests '*.ExportViewModelTest'
```

On a phone, test JPEG/R encoding and readback separately using the
[device procedure](../tools/baseline/README.md#check-the-ultra-hdr-file-not-just-the-in-memory-map).
For location checks use only a synthetic input on a test device. Cancel the
share sheet. Inspect a byte-preserving copy of each file, with permission to read
original metadata, and reject an inconclusive run if the positive control loses
its coordinates. Never use a personal image for this check.
