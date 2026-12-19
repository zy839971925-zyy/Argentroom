# Releasing Argentroom

> Start with [ARM64 release preparation and retry](RELEASE_PREPARATION.md): the
> sign-only/publish dispatch now requires a successful exact-main preparation run ID.

This is a manual operation on the official `main` branch. A push or tag alone cannot publish.
Use the [source archive handoff](../RELEASE_HANDOFF.md) when integrating a ZIP. The
[execution index](EXECUTION_INDEX.md) lists current versions, tool pins and source authorities.

## Before any tag

- [ ] Preserve the existing package, release certificate and user data. Run the
      cover-install from the official v1.3.9 APK on a disposable profile before roll-out.

- [ ] Review the complete merged diff, dependency locks, wrapper digest, upstream notices,
      [license records](LICENSING.md), release notes and both README files. Preserve both notices
      required by [NOTICE.md](../NOTICE.md) in the app, documentation and release description.
- [ ] Check `com.argentroom.app`, a stable version higher than the previous public version and a
      strictly increasing version code. Do not reuse an existing tag or a published version.
- [ ] Inspect the actual [Build](../.github/workflows/build.yml) APK. It is a **test-signed**,
      optimized ARM64 build. It is not the release candidate and must never be published.
- [ ] Run [CI](../.github/workflows/ci.yml) manually on `main`. Check each stage, including
      software Vulkan, numerical fixtures, native safety checks, JVM suites and emulator smoke.
      Review individual skips. A passing wrapper is not evidence for a skipped hardware path.
- [ ] Run [Release](../.github/workflows/release.yml) on the same `main` SHA with `tag=v1.3.10`
      and **both sign_only and publish unchecked**. The tag can be absent. Signing and publication must be skipped.
      Require a valid unsigned candidate, the APK gate companion, ARM64-only libraries, R8/JNI
      checks, 16 KiB checks, exact source/relink archive and both SPDX documents.
- [ ] Prepare release evidence with synthetic or consented photos. Review portrait, landscape,
      small-screen controls, larger type, motion reduced, a cancelled export and a new export.
      Check film switching, undo, black-and-white grade changes and a saved edit after reopening.
      Compare a hard daylight reflection, skin beside a bright window, a flat sky and a night sign.
      Do not accept a solid red cast, band seams, stale previews or a lost original.
- [ ] On 800T, set custom headroom, open the [three-way comparison](editing.md#compare-highlights-on-this-photo)
      and switch between drafts. Check cancel, background/return and a different source. Only
      an explicit **Use** should change the value. Check an unavailable draft and a large-font
      landscape layout. On a silver stock, check the film edge inscription against the export.
- [ ] Check both [interface styles](STUDIO_STYLES_AND_ACCESS.md), skip/deny and selected-photo access.
      With the same source, recipe, renderer, seed and output settings, switching styles must not alter
      the render or cache key. On API 24–28 check that a private capture stays private after recovery.
      Review the [Fast strip test limits](PERF_EDGE_EXPORT.md), including non-finite input findings,
      memory pressure, cancellation and a late device-noise refusal. Verify on actual hardware.
- [ ] During a long export, check that progress stays readable with reduced motion and TalkBack.
      Background the editor, return, and verify the final state against the saved file.
- [ ] Record a physical phone check as described below. Missing hardware is a missing result,
      not permission to cite a host number. Never claim a 15-second guarantee from an emulator.

See the [Android pipeline checks](ANDROID_PIPELINE_CHECKS.md) for separate bitmap ingress and compilation gates.

## Measure a phone

Use a dedicated, owner-authorized ARM64 device, fresh rendered outputs and an identical, matching
pair of app and instrumentation APKs. For pre-release device work, sign local **copies** of both
with the same isolated **test** identity; never use production keys locally. Label those numbers
as test-signed. Keep any matching production test companion private. A production companion is
not included in the public GitHub Release.

The controlled [render gate](../tools/baseline/run_render15.py) is separate from editor latency.
Install the matching pair on a dedicated Android 10+ ARM64 test phone, then pass the exact
installed **app** APK. Finish active edits first: the harness force-stops the app per group,
overwrites benchmark scratch files and briefly publishes synthetic rows in Gallery. Use a
new report directory. Add `--serial` if more than one device is connected.

```bash
python3 tools/baseline/run_render15.py /path/to/installed-app.apk --matrix ./phone-check
```

Allow about an hour, potentially longer: 32 minutes of idle plus exports, verification
and cooling. See the [measurement protocol](../tools/baseline/README.md#one-local-report-for-all-40-timed-exports)
for stop conditions, privacy and single-case commands. The local Markdown and JSON reports
distinguish a verified miss from invalid or incomplete evidence. A partial run is not a pass.

For each combination the harness exercises **4080×3060** and **6000×4000**, one cold and four
warm full renders per size. Every run, including the first, must be fresh, full resolution and at
most **15,000 ms** from decode to publication for that group to pass. Retain the device model,
Android build, APK hash, thermal status, route, dimensions, format, effect settings, individual
times and any failures. Do not average away a miss, use cached frames, disable grain or halation,
or substitute a smaller output. Report each tested combination separately.

Also export in the editor and inspect a **local** diagnostic report:

```bash
python3 tools/baseline/check_editor_export.py /path/to/report.txt --size 6000x4000 --look 800t --format JPEG
```

This is one observed editor command-to-Gallery interval. It does not replace the repeated
instrumentation gate. Redact local information before sharing any evidence. Real photos, original
reports and personal metadata do not belong in Actions artifacts or a public issue.

## Protected environments

The repository owner must configure the following on GitHub **before** selecting publication.
Restrict both environments to the reviewed main branch, require trusted reviewers, protect
release tags and enable [immutable releases](https://docs.github.com/en/code-security/concepts/supply-chain-security/immutable-releases).
Review the exact workflow and commit before each approval. Never paste secret values into
an issue, prompt, terminal transcript or workflow log.

| Environment | Configuration held by the owner |
| :--- | :--- |
| `release-signing` | Secrets `SIGNING_KEYSTORE` (base64), `SIGNING_KEY_ALIAS`, `SIGNING_KEYSTORE_PASSWORD` and `SIGNING_KEY_PASSWORD`. Variable `RELEASE_CERT_SHA256` must match the v1.3.0 certificate pinned in check_candidate.py. |
| `release-publication` | For the in-workflow publisher only: `RELEASE_GITHUB_TOKEN` restricted to this repository, with Contents: write and Administration: read. No signing credentials here. An owner-authorized `sign_only` run can instead publish its exact verified asset set through the owner's authenticated GitHub CLI, without this separate token. |

The v1.3.0 certificate digest is pinned in [check_candidate.py](../tools/release/check_candidate.py):

```text
9e872928865be610c16c5eae357ef37d167074bb368882df122ebb6c487592e4
```

This is an explicit signing-lineage migration approved by the repository owner on 2026-12-13:
the v1.2.0 production key material was not present in GitHub or the release workspace, so the
unpublished v1.3.0 was re-signed with a new production certificate. It cannot cover-install
v1.2.0. A mismatch or missing signing configuration is a stop condition. The publication token
is needed only for the in-workflow `publish` path; the owner-authorized CLI path does not create
or store a replacement token. Do not change repository protections or generate further credentials
as part of a routine release.

Recheck the pinned certificate and environment configuration before approval. `release-signing`
approval is required for either signed route; `release-publication` approval applies only when using
the in-workflow publisher. The expected public artifact is `com.argentroom.app`, version
1.3.10 (code 34), only `arm64-v8a`, signed with the new v1.3.0 certificate above.
It is a fresh install relative to v1.2.0, not a cover upgrade. A green **Build** or an
`optimized` filename does not qualify: that artifact uses a debug certificate. If the
configured certificate differs from the pin, the approved key is unavailable, or a digest,
tag or commit disagrees, stop. Do not substitute a rebuilt APK.

## Sign the reviewed commit

1. Confirm a human has authorized publication and the reviewed SHA is still the tip of the official
   main branch. Create the protected version tag there through the owner's normal process.
   Both lightweight and annotated tags must resolve to that exact commit. Never force-move a tag.
2. After the tag is verified, run **Release** on `main` with the same tag and `sign_only` checked,
   `publish` unchecked. It requalifies the source and rebuilds the unsigned candidate in this run;
   the previous unsigned preflight is not the artifact that gets signed.
3. Review the run, candidate ID, digest and attempt before approving `release-signing`.
   Gradle does not run in that job. Only the exact verified candidate and test companion are
   signed. Signing material is removed before later checks. Both signer fingerprints must match.
4. Verify exact APK identity, the ARM64-only native inventory, R8 declarations, legal files and 16 KiB
   alignment. The API 35 guest must advertise ARM64; it installs the pinned, signed 1.3.8 app, updates in place to the signed candidate without uninstalling, checks package identity, pulls the installed base, compares
   its bytes and runs instrumentation. This exercises the same APK users receive, **not** an ARM
   performance test. No substitute or x86-only APK qualifies.
5. The `sign_only` job leaves only the five public assets as a short-lived artifact. Download that
   artifact whose name starts with `public-` (not the internal `signed-release-` artifact), without rebuilding or replacing files. With the owner's explicit publication authority,
   create a draft using the authenticated `gh` CLI, upload the five named files below, compare their
   remote SHA-256 digests with `SHA256SUMS.txt`, and verify the tag still points to the reviewed SHA.
   Publish the draft only after those checks pass. This route does not use or set
   `RELEASE_GITHUB_TOKEN`; the alternative in-workflow `publish` path still requires it and the
   `release-publication` approval. Never upload production signing files, a production-signed test
   companion or personal data.

## Verify the public release

Check the [published page](https://github.com/zy839971925-zyy/Argentroom/releases) for the right
repository, tag, commit, notes, attribution and immutable status. For v1.3.10 the five uploaded
files are:

```text
Argentroom-v1.3.10.apk
Argentroom-v1.3.10-libraw-source-relink.zip
Argentroom-v1.3.10-app.spdx.json
Argentroom-v1.3.10-libraw.spdx.json
SHA256SUMS.txt
```

GitHub's automatic source archives are separate. Download all five files into an empty directory,
compare upload and download digests, run `sha256sum -c SHA256SUMS.txt` and verify the installed
APK's signing certificate with Android build-tools. Confirm a fresh install on a disposable test device; do not claim that v1.2.0 edits carry
over, because the signing certificate changed.

## If anything fails

Stop at the failed gate. Re-run **all jobs** after a transient failure; never stitch together
artifacts from different attempts. If a published version already exists, compare its commit and
asset identities rather than overwriting it. The publisher handles only a draft it can attribute
to the same run. It must not delete a foreign draft or modify a published release. Source changes
after tagging need fresh review and a new version where appropriate. Keep the previous working
release available and report exactly what passed and what remains unverified.
