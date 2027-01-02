# Public-RAW host proof
Input is the pinned CC0 Sony A7 III ARW from the public raw.pixls.us fixture
mirror (see product docs/research/raw-reference-brightness.md); verify SHA-256
before use. No sample files or generated images are checked in.

Compile host_probe.cpp against the product's current patched LibRaw
raw_decoder.cpp/raw_preview.cpp and their CMake host dependencies, and
the current native spektra engine (same exact-release CPU flags; not the
unretained scanner optimization prototype). Pass:
`host_probe input.arw /path/to/engine/spektra-core/src/main/assets/spektra output-directory`.
It writes local float32 little-endian study proxies and the actual embedded
JPEG plus source dimensions. A host Kotlin compiler plus coroutines JAR
can compile ActualReferenceFit.kt alongside production
RawReferenceBrightnessFit.kt; run ActualReferenceFitKt with the same
output-directory. Its three conditions require a meaningful fit on
reversal and unlinked negative output, refusal on linked negative. The
probe deliberately uses a 250×166 area study independent of Android UI and
does not claim handset or export equality.
