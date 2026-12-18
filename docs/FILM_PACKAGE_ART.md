# Film labels · 胶片包装正面图案

**保留原有 34 张 Silverphase 图；其余取胶片包装上印的图案，不画盒子、罐沿或背景。**
The 105 illustrations in `assets/silverphase/package-studies/` are full-bleed,
straight-on label faces. They use the inherited covers as an art-direction
reference, not as clip art. The original 34 files in `silverphase/covers/` are
unchanged; the two pushed Portra 800 profiles still use its original label.

## What each label represents

- **76 package-supported designs.** The specifications cite a pictured package,
  a surviving object, or a manufacturer publication for that stock. We redraw
  the face, not its surroundings: e.g. a Vision2 can is represented by its
  yellow/black printed label. Historic Kodachrome, modern E100, professional
  Fujichrome, Ilford PLUS and DELTA each retain a different typographic structure.
  Earlier Portra NC/VC retain a yellow face and violet wedge, rather than
  retrofitting the modern purple Portra design. Illustrations are not scans or
  assurances that one design applies to every region, format or period.
- **15 family studies.** Exact presentation for this variant is not verified.
  These labels carry `FAMILY STUDY`; their stock name/code is distinguished
  from their inferred graphic treatment (e.g. Vision 500T 5279 and 5263).
- **12 independent Film Lab labels.** Argentroom names the maker. Densitometer
  wedges, fibres, contact strips and printed facets distinguish film from paper
  without inventing a retail package. The three emulsion studies are identified
  as studies, not Kodak tins.
- **2 derived.** E100 #2 is marked as a profile of E100. A separate, unofficial
  LC profile card remains deterministic for legacy uses; it is not a historical
  Leica film package. A watermark/print border is a separate feature, not
  packaging and not a film emulsion.

[Per-stock references and qualifications](../tools/artwork/package_studies.json).
Names identify the products; no source photographs, downloaded marks, barcode
images or official approvals are included. See the packaged
[artwork notice](../app/src/main/assets/legal/silverphase/ARTWORK.md) for attribution
and the original Silverphase terms and third-party exclusions.

## How to review

The editor uses a 96 × 54 dp cover; the camera crops centrally to 92 × 42 dp.
A select-few proof pairs an *actual* unchanged legacy asset with a related
stock, not another revision of the same SKU. The full proofs contain all new
assets at both sizes. These are image/layout proofs, not screenshots of a phone.
Labels are also available as application text and do not depend on raster text
for accessibility. No bitmap loader, stock ID, recipe, or rendering-engine
parameter was changed by this visual redesign.

With Python 3.9+, Pillow, Liberation and DejaVu fonts installed, run:

```sh
python3 tools/artwork/render_package_studies.py --proof-dir /tmp/argentroom-package-proofs
python3 tools/artwork/compare_legacy_label_faces.py /tmp/argentroom-package-proofs/actual-34-vs-new.png
python3 tools/artwork/check_package_studies.py
```

The offline check requires the 1.3.9 Git baseline. It compares the 34 originals
byte-for-byte, verifies catalogue paths, decodes every committed WebP, checks
both chip sizes and compares all 5,460 new pairs per size for substantial pixel
differences above paper noise. That is not a claim of physical-device or
all-display legibility. Runtime Compose coverage lives in `SpBoxLabelTest`.
