# First light · one street, three gestures

The first launch is a rehearsal, not a questionnaire. The same page can be reopened from Settings. It uses Argentroom’s own Compose controls over two registered teaching photographs. These are **not screenshots**, nor are they a filter approximation drawn by the UI.

1. **Film** — try the original and a developed 800T frame. They are the same capture. This is a stored pair, not a fresh render during startup.
2. **Compare** — use the editor’s draggable divider or adjust progress with accessibility controls. Check a dark shopfront as well as a sign.
3. **Export** — inspect the actual format picker and read what JPEG or PNG means. No file or queued job is created, and this choice does not replace any saved preference.

The top action exits immediately; Back returns to the previous lesson first. A new user entering from home can choose the Android photo picker or the camera; an incoming photo, share or shortcut takes precedence instead. Returning users keep their existing completion state. Reviewing all access is a separate action in Settings. Only the actual camera, gallery or save flow may ask for the corresponding permission. The two samples decode off the main thread; no network, private gallery read or film engine startup is required by the guide.

## What shipped in the two WebPs

Source: Wilfredo Rodríguez (Wilfredor), [Hong Kong night street](https://commons.wikimedia.org/w/index.php?title=File:Hong_Kong_night_street.jpg&oldid=1309845437), original upload 26 November 2013, [CC0 1.0](https://creativecommons.org/publicdomain/zero/1.0/). Same allowlisted reference as [the darkroom comparisons](images/darkroom/README.md). Source is an sRGB IEC61966-2.1 JPEG, 2714 × 2549, upright. No extra ICC, EXIF or location fields are copied to the WebPs. The assets contain **only the rendered pixels**, not a LUT, spectral data, film box art or UI screenshot.

| Pixel source | SHA-256 |
|---|---|
| Original JPEG | `c7f8836356b8057f82130dab553f8814fb026ccf1479863c6b7be8089109e281` |
| Decoded RGBA8 | `3baaccdce463fede2db9244d93e023b9569ca7fcfbbe423ef40c4a7a72bae710` |
| 800T output, sRGB float32 × 3 | `2e69728cb6828274a2ab5d970573984b91b1114a556067d5669e4bfe7e760db1` |

The second frame is the full source exposed with center-weighted metering, Cinestill 800T → Kodak 2383, Classic, Fast, grain/glare, extended dynamic range, +4 EV halation headroom, no additional night boost, native Linux CPU fallback. It documents this recipe at the pinned source below, **not** the colour of a real film sample, and need not be identical to a future build. Both plates use identical 5 × 5 area footprints in linear sRGB, discarding the four incomplete pixels along the right and bottom edges, and a single sRGB WebP encode. No generated artwork or global tint.

These files are under `app/src/main/res/drawable-nodpi/`. Each is 542 × 509, quality 80, libwebp 1.5.0. Two ARGB_8888 images are about 2.1 MiB of decoded pixel storage before the platform’s own overhead.

| File | Bytes | SHA-256 | Git blob |
|---|---:|---|---|
| `guide_harbour.webp` | 54106 | `537de43bbef6b177a5be1259d7aabe3488e4a1405ad521bbed73757f1420959a` | `a7b9a954d7b96bba0ebedcd685b6b4890cc7b229` |
| `guide_harbour_800t.webp` | 54758 | `b3eb81e8dd842052bc5a50a8893dde32759a08be3ab763f305174909182ad63e` | `366c25b505b4e4549bed23e43bd2ede082fc92f7` |

## Reproduce outside Android

Use a clean Linux x86-64 source checkout of `73b8a98814c53f87ebce0f7119b64823aa7f9c87` for `photo_pair` and the assets; take `tools/quality/guide_webp.cpp` from this revision. GCC 14.2.0, Python with Pillow 13.0.0, NumPy, colour-science, and the WebP library were used. The decoder verifies the original JPEG’s SHA-256 and ICC profile. Keep the files in a fresh scratch directory, with its path in `work`, and point `jpeg` at that original. Worker count, compiler, CPU and JPEG/WebP library versions can change the last bits. Use the table above to distinguish exact reproduction from visually equivalent builds.

```bash
set -eu
export work jpeg PYTHONPATH=tools/quality SPK_NUM_THREADS=2 OPENBLAS_NUM_THREADS=1
python3 - <<'PY'
from pathlib import Path
import os
from film_matrix import compile_probe
from photo_pair import decode
p = Path(os.environ["work"])
p.joinpath("hk.rgba").write_bytes(decode(Path(os.environ["jpeg"]))[2])
compile_probe(p, 1, True, "photo_pair")
PY
"$work/photo_pair" engine/spektra-core/src/main/assets/spektra 2714 2549 1 \
  cinestill_800t kodak_2383 0 classic fast grain 1 1 "$work/render.f32" \
  <"$work/hk.rgba" >"$work/render.jsonl"
c++ -std=c++17 -O2 tools/quality/guide_webp.cpp -l:libwebp.so.7 -o "$work/encode"
"$work/encode" "$work/hk.rgba" "$work/render.f32" "$work"
sha256sum "$work"/{hk.rgba,render.f32,guide_harbour*.webp}
```
