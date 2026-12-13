# The approved export contract (issue 126)

The [benchmark corpus](../tools/baseline/corpus.json) and older reports link here.
Use the [maintainer’s identity table](MAINTAINERS.md#export-identity-contract)
to decide which bytes to compare. A repeatable result on one device and build
does not imply identical files across devices, app versions or render backends.

| Question | Evidence to use |
| :--- | :--- |
| Did the output change? | Compare engine samples (C0) and decoded pixels plus normalized metadata (C3). Compare whole files (C4) only where the corpus requires it, never for JPEG. |
| How quickly can an existing result be served? | Use the [warm cache protocol](../tools/baseline/README.md#measuring-the-encoder-vs-measuring-the-cache). Its timing target applies to cache hits for the designated cell and format. |
| Does a fresh full-size render finish in 15 seconds? | Run the [40-export phone matrix](../tools/baseline/README.md#one-local-report-for-all-40-timed-exports). Every uncached sample must pass, including the first in each process. |

For time from the editor’s export action to Gallery, use the
[separate editor check](../tools/baseline/README.md#normal-editor-export-without-root-or-adb).
A passing fixture, a cache hit or a fast native stage cannot certify the full phone export.
