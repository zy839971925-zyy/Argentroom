# Optional RAW embedded-preview brightness reference / RAW 内嵌预览亮度

Source of the design exploration:
[Silverphase's CameraBrightnessFit.swift at 6275bb6](https://github.com/akinal5765-byte/Silverphase/blob/6275bb6d8e2f400ab79fa5ba6d0223cf15565ee4/modern_UI/Spektrafilm/Spektrafilm/Model/CameraBrightnessFit.swift)
uses independently rendered output quantiles rather than assuming the same
middle gray for every film/paper combination. Argentroom's implementation is
a separate, bounded Kotlin search using its existing real native film model.
It is an **explicit editor action**, not an additional sensor AE mode, not a
new default, not a JPEG look/LUT, and not an automatic brightening of all RAWs.

## Contract

- Phone simple and advanced exposure tools and the wide editor exposure
  section offer **Match embedded RAW preview** only for RAW. Tap again while
  running to cancel. A successful result edits only film EV, with the existing
  undo/recipe path; no metering method or anchor, RAW calibration, stock, or
  linked print compensation is rewritten.
- Require a settled current native RAW frame (a platform JPEG fallback is
  explicitly ineligible), a byte-confirmed source revision, and a real
  embedded JPEG extracted directly from that very RAW by LibRaw. No gallery
  thumbnail, previous viewfinder frame, Argentroom-generated film proof,
  latest camera cache, or unrelated JPEG is ever a target. A fresh source
  digest check precedes/follows reference extraction and precedes publication.
- Upright both sources, map the exact current source rectangle inward into
  the embedded JPEG; verify aspect and coarse luminance correspondence.
  No outside-crop pixels contribute. Straightened or crop-fit proxy geometry
  that cannot be independently aligned, unconfirmable provider source,
  missing embedded JPEG, or a native-decode fall back is a concrete refusal;
  it never blocks photography or ordinary editing/export.
- Convert encoded sRGB luminance to linear before comparison. The estimate
  uses five central luminance quantiles (at least three usable midtones).
  Count near-white in the entire chosen crop (not just central quantiles).
  The native current auto meter is measured once on the settled full frame;
  exact-ROI area averaging then builds a <=256-edge trial (reconstructing
  its physical film format proportionally), with the already-measured
  gain fixed internally. No new decode or cache generation.
- Evaluate at most seven genuine exact small film-pipeline trials within
  current EV range / +/-3 stops. Preserve the current paper and compensation
  coupling; decline when it eliminates the response. Grain and printed
  border/date are omitted from the proof only. Reject added highlight
  clipping beyond a small share budget, and reject futile matches. This is
  an approximate developed proof before any subsequent app grading, not
  sensor-level exposure, a promise of final matching, or film color copying.
- One 8-second source-ready wait and one 20-second work budget, cooperative
  native cancellation; no stale result may edit a different file or recipe.
  Provider metadata reads obey their runtime cancellation capabilities.
  Switching tools/meter, source, changing the edit, starting export, or
  tapping cancel invalidates the operation. Source bytes and the photograph
  remain unchanged.

## Evidence

The host study uses the **public CC0 Sony A7 III ARW** sample 2414,
distributed by [raw.pixls.us](https://raw.pixls.us/) and its public
[RevelRaw sample mirror](https://github.com/tellodaniel/revelraw-sample-raw-files/releases/tag/v1).
File SHA-256
`250784580ea527442c09004417bb0eead484f2bf3ee8f9121a776ac65bb50d0f`
matches the existing repository fixture pin. No customer images or metadata
are in the repository. Built the repository's own patched LibRaw 0.22.2
and current exact film engine; the extractor returned a 1616×1080 genuine
embedded JPEG (1,150,105 bytes, upright), and the area RAW proxy was
1000×667 linear ProPhoto. Coarse 250×166 RAW study, JPEG scaled to 512 edge.
Spatial luminance correlation was 0.980; actual native small-image S-RGB
render outputs were fed through the *same* Kotlin fitting function:

| Route | Initial median luminance error | Chosen film shift | Remaining error | Trials |
|---|---:|---:|---:|---:|
| Velvia 100, direct reversal scan | −0.949 EV | +0.656 EV | +0.005 EV | 7 |
| Portra 400, linked paper normalization/compensation | −0.988 EV | no edit | −0.988 EV | 7 |
| Portra 400, existing unlinked paper controls | −1.721 EV | +1.219 EV | +0.019 EV | 7 |

This is host-measured on a single known RAW, not an Android camera hardware
test or a film authenticity metric. In particular, a linked negative
cannot be honestly equated to a direct positive. Six focused pure JVM
regressions additionally exercise exact sRGB gray (0 EV), outside-crop
highlight exclusion, wrong framing, nonresponsive linked paper,
whole-crop highlight protection, no midtones, and cancellation.
QA additionally covers actual native-RAW provenance through source leases
and the real Compose action at double font scale. The separate QA proof
sources contain no sample bytes.
