# Editor transient renders and external LUT handoff

## Ownership and responsiveness

The open placeholder, neighboring photo swipe and folder-strip preview are
speculation, not a committed edit. Previously the entire thumbnail render ran
under `NonCancellable`. A superseded render could continue through the JNI
engine and return an exclusively owned bitmap just as the caller's dispatcher
cancelled it. `FolderStripLooks` also returned an unconditionally produced
bitmap after detecting cancellation. This is a concrete resource and scheduling
problem, not proof of a particular device FPS.

The same `withOwnedContext` and `runCancellableNative` contracts as the main
editor now cover cancellation of input-band conversion, native preview, display
grading and the dispatcher's cancelled-return window. A private hardware bitmap
copy is released in `finally`. The three real consumers use one publication
helper; only an actually cached or displayed output is retained. No already
visible/borrowed bitmap is recycled. Native outcomes are emitted once, with
cancelled/superseded distinguished from consumption. Official references:
[Kotlin dispatcher return cancellation](https://kotlinlang.org/api/kotlinx.coroutines/kotlinx-coroutines-core/kotlinx.coroutines/with-context.html),
[resource-aware cancellable continuations](https://kotlinlang.org/api/kotlinx.coroutines/kotlinx-coroutines-core/kotlinx.coroutines/suspend-cancellable-coroutine.html),
[Android Bitmap ownership](https://developer.android.com/reference/android/graphics/Bitmap#recycle()).

## Correct export identity and .cube interoperability

The LUT export request now captures actual `SpektraParams`, size, selected
format, film and paper labels on the editor owner at the tap. Background baking
and the save chooser use the same request; later slider/stock changes cannot
rename or silently replace it. A pending document chooser owns its exact text;
failed chooser launch releases that text. Existing verified SAF write remains.

The native internal lattice is B-fastest; the Android shader, camera lookup
and CLF use that exact convention. External Adobe/Resolve-style `.cube` files
are instead R-fastest, as documented in the [ACES CLF implementation guide](https://docs.acescentral.com/clf/guides/).
Previously Argentroom wrote its internal B-fastest text directly, so another
application could interpret red and blue **input coordinates** in reverse. The
new external CUBE-only writer reorders the original decimal rows, with no
numeric parse, rounding or change in triplet values; it updates the order
comment. CLF serialization and internal preview bytes remain unchanged.

Actual independent FFmpeg `lut3d` test: a 4³ non-symmetric affine LUT, 8
RGB48 pixels (primary colors, neutral endpoints and mixed values), trilinear
lookup. Old internal B-fastest text as an external CUBE produced a worst
channel error of **42598 / 65535** against the affine oracle; corrected CUBE
produced **1 / 65535** (16-bit rounding). Host JUnit exercised all decimal rows
at 2/17/33/65, with and without terminal newline, malformed dimensions/counts,
and cancellation (2 tests passed). This is actual independent reader evidence,
not a claim of testing proprietary Resolve or measuring a device's frame rate.
No change to physical film modeling, profile data, RAW admission or camera
preview LUT math. A replacement CLF number formatter was rejected: a broad
250,000-value JVM probe had 254 differences on extreme values and no stable
speed win; the existing float decimal serialization is retained.
