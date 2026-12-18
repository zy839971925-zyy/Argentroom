# Camera data print

**相框 → 拍摄参数相纸 / Frame → Camera data print** adds a white digital proof footer
below an edited photo. It is also available under the export frame options and as
the default export frame (including camera direct output). It does not select a
film stock, simulate a paper response, adjust color, change the crop, or identify
the app with a camera manufacturer. The earlier LC/Provia card is no longer a
new film choice. Recipes and queued captures that already specify `filmic.lc_standard.219e3035`
continue to decode and render as originally saved.

The label is sourced only from that photo. Camera make/model, focal length
(actual first; 35 mm equivalent explicitly labeled when used as a fallback),
aperture, shutter speed and ISO are individually optional. Photo Info, the
existing shot caption/film-edge print and the new proof share standard tag
interpretation. The new white proof prints no location, timestamp, names or
serial numbers. This is separate from the file's existing EXIF/GPS export
preference. A composite half-frame pair prints a shared caption only if
the independently read shooting descriptions match.

- EXIF standard APEX fallback when FNumber/ExposureTime are absent:
  [CIPA DC-X008 Annex C](https://www.cipa.jp/std/documents/e/CIPA_DC-X008-Translation-2016-E.pdf#page=166).
- In RAW camera captures, the original, paired JPEG supplied metadata during
  development but was intentionally deleted when retaining the DNG. A private
  per-capture sidecar preserves its allowlisted exposure fields. Before and
  after retention use only exact same-shutter sources; originals never change.
  This cannot retroactively recover missing tags from an already deleted JPEG.
- A shared working copy ordinarily preserves its own non-location EXIF. Where
  a provider supplies an alternate representation, the still-granted exact
  original URI can fill only validated shot fields. If a provider stripped all
  EXIF and the original isn't granted, the white footer stays blank. No device
  model defaults or guessed values.
- The independent footer layout was informed by
  [Xiaomi's white camera watermark presentation](https://www.mi.com/global/product/xiaomi-13/);
  no Leica graphics or logos are used. The style follows the existing bitmap
  frame compatibility rules: JPEG/8-bit PNG (including normal camera direct
  JPEG), not the scene-linear/high-bit-depth routes or the native film-rebate
  output that outranks external frames.

The optical film rebate has a separate layout from the white paper footer. Its
“Also print capture data” switch now explains when the selected layout has no
physical spot for a second line (crop-only, panoramic, no date exposure or the
data-only style), instead of misrepresenting this as missing EXIF. The white
paper footer does not need a film rebate.

Completed JPEG/PNG cache replay is bypassed only when the requested output
could consume EXIF outside the immutable image bytes (the app's RAW sidecar
or a shared copy's alternate content grant). The engine's cached render payload
remains reusable; regular files with embedded EXIF keep the encoded fast path.
