# Android regression suite

This branch contains Argentroom’s Android JVM/Robolectric regression sources and their small fixtures, portable checks, optional Flutter widget tests and reproducible development proofs. It is not an app or a release branch. Product revisions select a precise suite commit; never substitute this branch’s latest tip for that pin. The single LibRaw release/legal attribution test and on-device APK instrumentation remain alongside the corresponding product checkout. Run Gradle tests in that checkout, not here.

Edit test code on this QA branch, review it along with the product change, then bump the product’s QA pin. Existing sources retain their original headers and attributions. The Android module, dependencies and test runner remain in the main project.

The `proofs/` directory contains optional Apple archive, Android RAW/burst/device, web animation and JPEG fixture tools. Invoke these from the matching product checkout, not a standalone checkout of this branch. Historical sample descriptions are not product guarantees.
