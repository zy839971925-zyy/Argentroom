# ARM64 release preparation and retry

> Historical reusable full-qualification workflow. The current official version-specific distribution contract is the [release checklist](RELEASE_CHECKLIST.md). Do not dispatch the generic older workflow as a new version release or reuse its old tag/asset layout without an exact reviewed binding.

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

## Experimental per-gate reuse: LibRaw only

A separately reviewed pilot adds optional **`libraw_prepared_run_id`** to the
prepare invocation. It accepts a cold proof only from the official `Release`
workflow, manual dispatch on the official repository's `main`, with the
producer commit an ancestor of the current reviewed checkout, the expected
job successful, the producer's projected Git bytes independently rehashed
against the current inputs, and an immutable unexpired artifact of that actual run and
attempt. Fork/PR artifacts, unrelated workflows, missing, expired or
mismatched evidence are never accepted. A hit does **not** mint a replacement
reusable proof or extend its original seven-day retention. A miss executes
the complete gate. If the isolated execution is unavailable, the exact-commit
original gate still runs and emits no reusable proof.

This gate cannot accidentally observe the rest of a checkout: the helper
projects raw, regular Git blobs (no checkout filters, symlinks, untracked
files, or git history) into a read-only container mount. It includes the
complete LibRaw module, exact notice/license copies, distribution-route
assertions in the app and docs, and workflow and gate/helper implementation
bytes. The upstream archive is pinned by full SHA-256, validated again inside
the gate, and mounted read-only. The Linux/x64 Docker Official Image manifest
is pinned by digest, not a tag; network access is disabled inside the
container. Receipt expiry and the historical legal-document dates are checked
against the consumer clock on each hit attempt (including clock rollback). GitHub runner image revision, kernel, Docker client/server
identity and host CPU feature identity are all input key components.
The existing audit, double independent deterministic bundle/SpDX comparison
and exact repository/source/relink verification remain required. The APK
job still generates and checks its own exact candidate's compliance materials
and app SPDX.

| Gate | Required input boundary beyond its implementation | Reuse policy |
|---|---|---|
| LibRaw reproducibility | Projected legal/source/relink Git blobs; authenticated official upstream archive; pinned isolated runtime; host profile | Experimental cross-SHA only when all inputs and trusted cold proof match. |
| CPU O2 and Shipping | Native source/include closure, golden/fixture/assets, complete compile flags/macro/env set, compiler/linker/libc/libstdc++/math and runner CPU | Exact commit; no content-pinned host/toolchain closure yet. |
| Vulkan O2 and Shipping | CPU closure plus headers/loader/ICD/LLVM driver and layer manifests/binaries, SPIR-V compiler, validation, software GPU policy and thread knobs | Exact commit; installed Mesa/Khronos apt packages are not an approved immutable platform. |
| Sanitizer | All native/JNI/writer sources & fixtures; compiler, sanitizer runtimes/options, libc, OS and kernel policy | Exact commit; sanitizer/runtime closure not pinned. |
| App JVM/lint, Gradle classpaths, APK, compliance manifests | Full Gradle project graph/lockfiles/plugins/toolchains/SDK/NDK, remote artifact bytes, resources, ABI flags and outputs | Exact commit; locks plus URL/version do not independently authenticate all Maven binaries. |
| Protected APK signature, 16-KiB/R8/legal/cover upgrade | Exact unsigned/signed byte digests, protected original signer, previous production APK and emulator image/device conditions | Same immutable candidate/retry only; no generic cross-SHA reuse. |

The experimental optimization is intentionally narrow: skipping this very
short gate on a trusted hit is evidence for the design, not the main source
of release speed. In particular, no opt-in seam sharding is enabled by this
pilot. Local exhaustive A/B showed promising CPU and Vulkan O2 speedups with
the same measured gate outputs; equivalent hosted evidence for each
affected variant is still needed before promoting the sharded route.

### Pilot evidence and what remains unmeasured

The no-secret [first hosted trial](https://github.com/zy839971925-zyy/Argentroom/actions/runs/50440912645)
and [tightened-policy trial](https://github.com/zy839971925-zyy/Argentroom/actions/runs/50441114921)
both ran the original full LibRaw checks using the digest-pinned isolated
runtime. The latter also independently recomputed the historical commit's
projection. A distinct real Git commit that adds an unrelated file kept
identical projected inputs; a change to the actual legal document or to the
runner/kernel identity denied the hit. The emitted LibRaw bundle matched
SHA-256 `d27deffff96da3ea91a5b7c054b4ead49f17455d7d55fbd14f2c89f6d62faee1`
across both runs. Cold execution (from the fingerprint log through completion)
was about 5.8s then 7.3s on those runners, including the container pull.

The inspection job used the real immutable GitHub Actions archive ID and
digest. It rejected the real artifact after advancing the consumer clock past
its actual expiration and rejected the actual feature-branch push run as
production evidence. Local cases additionally check self-hosted runner and
legal clock rejection, including clock rollback. No release was signed,
uploaded, or published; a real prepared-main producer → unrelated-main
consumer hit is still unmeasured. Enabling it for a real release requires an
independent review and two observed trusted preparation invocations. The
temporary shadow workflow has been removed from this branch's proposed diff.
