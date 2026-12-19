# ARM64 release preparation and retry

The release UI has two phases. Both phases must use the official repository's
reviewed `main` at the **same exact commit** and version. This design keeps
reusable evidence outside normal PR/build caches.

1. **Prepare:** run the existing `Release` workflow on `main` with the version,
   blank `prepared_run_id`, and both `sign_only` and `publish` unchecked.
   The job graph concurrently runs LibRaw, native sanitizers, Vulkan O2
   and Shipping, CPU O2 and Shipping, and the one unsigned ARM64 APK build.
   The APK job first resolves and hashes the selected locked Android dependency
   artifacts and reuses its own downloaded inputs. This avoids two cold runners
   competing for Maven Central (which returned HTTP 429 in the shadow run).
   Recorded hashes identify what was resolved; they do not independently attest
   third-party dependency contents. It seals the exact APK, both existing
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
  A failure between key use and verified upload may require signing again
  because there are no authenticated reusable bytes. The one-signature
  guarantee concerns the successfully stored production APK, not an
  unrecorded invocation that failed before any candidate artifact survived.
* For publication on the same invocation, choose **publish** on the first signing
  dispatch; its device gate and protected publisher use the identical signed
  bytes. Do not dispatch publish again after a successful **sign only** run.
  The signer rejects both an existing Release and an already successfully
  signed reviewed SHA, including separate dispatches and full reruns. To
  graduate an existing installable prerelease, first verify its release
  tag/source, original signing identity and APK asset ID and SHA-256 against
  the signed evidence; change only its prerelease metadata and verify that
  the same asset ID and digest remain. Never rebuild or re-sign just to
  change a release label.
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

### No-secret GitHub Actions observations

The initial [shadow run 50435046547](https://github.com/zy839971925-zyy/Argentroom/actions/runs/50435046547)
started its native jobs together and passed every native/LibRaw gate without
sharding or changed thresholds. Runner log intervals (initial runner log to
cleanup; excludes queue/approval):

| Job | Duration |
|---|---:|
| Vulkan O2 | 11m 10s |
| Vulkan Shipping | 11m 53s |
| CPU O2 | 14m 08s |
| CPU Shipping | 11m 32s |
| Native sanitizers | 4m 46s |
| LibRaw | 11s |

The longest native leg was **14m08s**. Do not add these times together, or
interpret them as total release latency. The unsharded Vulkan seam sweep took
9m24s (O2) and 9m40s (Shipping) on those particular runners. The APK job
surfaced an unrelated stale callback invocation in the source's JVM test;
the independent [exact test fix verification](https://github.com/zy839971925-zyy/Argentroom/actions/runs/50435931160)
compiled release unit tests and passed all four focused tests. The initial
standalone Gradle dependency job also failed; its
[diagnostic run](https://github.com/zy839971925-zyy/Argentroom/actions/runs/50436081675)
confirmed Maven Central HTTP 429. The candidate join correctly skipped.
This is evidence for native concurrency and fail-closed behavior, **not** a
successful prequalification or timed production release.

The [revised APK-first Gradle experiment](https://github.com/zy839971925-zyy/Argentroom/actions/runs/50436516606)
passed: 444 evidence rows across four locked app classpaths in 54s (cold),
followed by the existing runtime-classpath reporting task in 1s on the same
runner. No APK was assembled in that diagnostic. A local positive/negative
test verified that a valid Gradle distribution cache is accepted and that
changing four bytes of a disposable cached ZIP blocks it before it can change
the wrapper distribution seeded from the valid copy.

The [non-APK transport retry experiment](https://github.com/zy839971925-zyy/Argentroom/actions/runs/50436708965)
downloaded the identical verified artifact ID and archive digest after
`Rerun failed jobs`, with original producer attempt **1** and consumer attempt
**2**. Both attempts rejected a deliberately incorrect digest. The Jobs API
showed a retained successful producer row in attempt 2 even though the output
was from attempt 1; the production lookup now checks both the successful job
and actual immutable artifact for each historical attempt. It never treats a
retained job record alone as a new artifact. A [read-only Actions metadata check](https://github.com/zy839971925-zyy/Argentroom/actions/runs/50436900619) confirmed the real attempt and official-workflow API fields.
