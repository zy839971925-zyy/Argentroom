# ARM64 release preparation and retry

The release UI has two phases. Both phases must use the official repository's
reviewed `main` at the **same exact commit** and version. This design keeps
reusable evidence outside normal PR/build caches.

1. **Prepare:** run the existing `Release` workflow on `main` with the version,
   blank `prepared_run_id`, and both `sign_only` and `publish` unchecked.
   The job graph concurrently runs LibRaw, native sanitizers, Vulkan O2
   and Shipping, CPU O2 and Shipping, Gradle dependency preflight, and the
   one unsigned ARM64 APK build. It seals the exact APK, both existing
   instrumentation APKs, release reports, SPDX, and every gate marker only
   after all jobs succeed. Record the successful run ID from the Actions URL.
2. **Sign / qualify:** run on the same reviewed `main`, enter that
   `prepared_run_id`, and choose `sign_only` (or the existing
   protected official publication route if applicable). This takes the one
   hash-bound APK prepared in step 1, not another Gradle build. The production
   environment approves a signer job that uploads an immutable signed pair.
   A separate no-key job verifies the identity and exact bytes before replaying
   signed API 35 qualification and same-signer in-place upgrade. The final
   publication still consumes that exact qualified artifact. The old disposable
   Build/PR APK is never an eligible input.

## Reuse policy

* Named preparation jobs may carry successful receipts through **rerun failed
  jobs** within the same run and exact source/tree; the receipt records each
  producer attempt, architecture, GitHub runner image, and actual host package /
  compiler fingerprint. Do not extrapolate those receipts to a different
  commit or claim bare runner label pins a byte-identical toolchain.
* A formal run checks the prior producer's numeric workflow/run IDs, official
  repository and head repository, workflow path, trigger, head branch, commit,
  successful job, exact producer attempt, immutable artifact ID and SHA-256,
  and member hashes. A regular PR, a shadow run, expired artifact, a changed
  main commit, or an unavailable receipt cannot be used. If preparation is
  absent/stale, prepare the new reviewed commit rather than bypassing checks.
  Selective cross-commit reuse is intentionally not enabled: this project does
  not yet pin every external host dependency as a content-addressed input.
* If the official signer succeeded but API 35/system startup or publishing
  fails, **rerun failed jobs**, not all jobs. The downstream job reuses the
  unchanged signature artifact and verifies both its binding to the prepared
  candidate and its SHA-256. Do not rerun the signer merely because a device
  test or publication step failed. If signing never successfully created the
  artifact, it cannot be reused; keep approval and validate again normally.
* The release build may reuse only the pinned original Gradle distribution ZIP
  under an exact SHA-256 cache key. It independently verifies the wrapper JAR,
  distribution URL and SHA-256 before using a hit. The official main workflow
  is the only writer for that release cache path; no PR writing, no Gradle
  task cache, no restored dependency transformations, no cached APKs, and no
  cache access in the key-bearing or publish jobs.
* APK, signing identity, alignment/R8, source and licensing materials, and
  signed-device upgrade behavior are retained. In-place upgrades are still
  checked against the pinned previously published same-signer package.

## Timing methodology

Report all of: preparation queue, per-job critical path, artifact seal,
release queue, signing approval wait, key-bearing work, signed-device
qualification, and publication. Baseline run
[50316797122](https://github.com/zy839971925-zyy/Argentroom/actions/runs/50316797122)
took **94m36s** on its successful attempt. API job times: sanitizers **5m37s**,
software Vulkan **28m26s**, CPU O2 **18m32s**, CPU Shipping **16m10s**,
JVM/lint **9m16s**, app assemble **5m23s**, instrumentation assemble **2m03s**,
protected job **5m16s** including device smoke **4m17s**. Parallel work and
prequalification are expected to move most work off the click-to-publish path;
observation of the no-secret preparation DAG is **not** evidence of a measured
ten-minute production release. Capture the first approved signed run separately.
