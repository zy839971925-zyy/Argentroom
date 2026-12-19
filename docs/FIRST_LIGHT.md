# First light · one alpine lake, three gestures

The first launch is a rehearsal, not a questionnaire. The same page can be reopened from Settings. It uses Argentroom’s own Compose controls over two registered teaching photographs. These are **not screenshots**, nor are they a filter approximation drawn by the UI.

1. **Film** — try the original daylight lake photograph and a developed **Fujifilm Velvia 50** E-6 positive slide frame. They are the same capture; this is a stored pair, not a fresh render during startup.
2. **Compare** — use the editor’s draggable divider or adjust progress with accessibility controls. Check the evergreen pines, turquoise water, cobalt sky, and weathered cedar pier.
3. **Export** — inspect the actual format picker and read what JPEG or PNG means. No file or queued job is created, and this choice does not replace any saved preference.

The two samples decode off the main thread; no network, private gallery read or film engine startup is required by the guide.

## What shipped in the two WebPs

The reference plate is a crisp daylight alpine lake photograph (cropped and resized to `1084 × 1018` RGBA8). The second frame is rendered directly through Argentroom's native `spektrafilm` CPU engine (`tools/quality/photo_pair.cpp`) with:

- Film stock: `fujifilm_velvia_50` (E-6 daylight color reversal, direct positive scan `direct = 1`)
- Print profile arg: `kodak_2383` (bypassed when `direct = 1`)
- Intent: `classic`, route: `fast`, grain: `grain`, repeat: `1`, halo: `1`, `SPK_NUM_THREADS=2`
- Native render hash: `acda969b1b31133b` (wall time `2.36 s`, peak RSS `177.7 MiB`)

Both plates are downsampled via exact `2 × 2` linear-sRGB area averaging to `542 × 509` and encoded as sRGB WebP (quality `82`, method `6`) under `app/src/main/res/drawable-nodpi/`:

| File | Bytes | SHA-256 |
|---|---:|---|
| `guide_harbour.webp` | 71516 | `7158a47accfee748b29302736668659637dac226bd7e996d2f95b32ebf23384f` |
| `guide_harbour_800t.webp` | 75944 | `d1f8d62fc7370fb03639db7be363a099e2435641de426dd7210200190ccb5c7c` |
