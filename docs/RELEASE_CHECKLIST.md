# Releasing Argentroom

The [execution index](EXECUTION_INDEX.md) describes this source tree; [official
GitHub Releases](https://github.com/zy839971925-zyy/Argentroom/releases/latest)
is the authority for the actually published signed version. A newer source
version or test APK is not a release.

The current version-specific route is exemplified by the [verified v1.4.9
workflow and release](https://github.com/zy839971925-zyy/Argentroom/actions/runs/52189431994).
The repository also retains the [reusable full qualification procedure](RELEASE_PREPARATION.md)
as a separate maintenance reference. The owner must explicitly authorize a
new exact reviewed main binding; never dispatch a historical tag workflow
for an unreviewed future version.

## Before the exact version dispatch

- [ ] Preserve the original package `com.argentroom.app`, current production
      certificate, increasing version code, and the previous official
      immutable APK's actual SHA-256, identity and signing certificate as the
      upgrade anchor. Do not reuse, delete, or move an existing published tag.
- [ ] Review the actual complete merged source tree, dependencies, Gradle/tool
      pins, user-facing notes, [licenses](LICENSING.md), and attribution
      [NOTICE](../NOTICE.md). A V2 source tree can be an unreleased development
      candidate. Do not point Latest download text at a nonexistent APK.
- [ ] Confirm the exact current reviewed workflow identifies this source tree
      and current tag/version. The last official version used one ARM64
      assembly, verified immutable unsigned artifact, normal protected
      production signer, then upload of the very same signed APK. No repeated
      build/sign just to publish. A normal [Build](../.github/workflows/build.yml)
      artifact is test-signed and never eligible for public distribution.
- [ ] Run actual relevant source, native, Android and UI checks; use
      [CI](../.github/workflows/ci.yml) and the [Android pipeline
      checks](ANDROID_PIPELINE_CHECKS.md). A skipped native/device path is
      not a pass. Reuse evidence only where its real source/artifact binding
      applies, not by matching a version string. Preserve exact safety,
      signature, upgrade, 16 KiB alignment, ABI/R8/JNI and source compliance
      gates of the approved workflow.
- [ ] Complete LibRaw source/relink and SPDX verification, actual app runtime
      SPDX, and checksums before publisher review. The approved current
      public Release contains exactly **one signed ARM64 APK**; necessary
      corresponding source/compliance companions are made available from
      the public, immutable linked release-support commit, not discarded.
- [ ] No private source photos, passwords, private signing files, local logs,
      test companions or internal work documents in public distribution.
      Actual on-device cover upgrade, original retention and capture
      behavior are separate checks, not inferred from host tests.

Before rolling out, test one disposable physical install if available; keep
real RAW/JPEG sources and user data, compare a 3.4× RAW crop and portrait edge,
camera/editor/original archive, indoor exposures, cancellation, permissions,
2× font/TalkBack, reduced motion and export after return. A missing real
device is a missing result; it must be stated clearly.

## Product regression checks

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

## Protected production signing

The repository owner controls the protected production signing environment,
reviews the exact source and artifact before approval, and retains the
existing authorized signing configuration. Never paste private signing
material into source, issues, prompts, terminal transcripts or logs.
Do not change environment protections or mint new credentials to make a
routine release succeed.

The existing public production certificate digest is pinned by
[check_candidate.py](../tools/release/check_candidate.py):

```text
9e872928865be610c16c5eae357ef37d167074bb368882df122ebb6c487592e4
```

The historical 1.3.0 signing-lineage migration does not cover-install the
older 1.2.0 package. Upgrades within the current production certificate
lineage still require the original signer, higher version code, and actual
APK identity. Never infer data preservation merely from the fingerprint.

Use only the approved version-specific workflow on its authorized branch.
Its signing job must consume the verified unsigned artifact without a new
Gradle build. The publishing step verifies the signed artifact's origin,
source/run/attempt and bytes, exact tag and APK identity. It publishes only
after the required public compliance companions and checksums are available.
A preparation/signature failure must be investigated; never disable guards,
overwrite another Release, substitute a test signer or reuse unbound bytes.

## Verify the public release

Confirm the new tag resolves to the reviewed exact source and the public
Release is the intended stable or prerelease, with exactly one ARM64 APK
asset. Download that actual APK, verify SHA-256, package, version/code and
original production signer, and compare byte-for-byte with the signed
artifact. Verify the linked public corresponding-source bundle,
license/SPDX and hashes separately. Preserve existing releases.
If only a downstream step fails, follow reviewed workflow artifact-reuse
rules; do not reflexively rebuild or re-sign a completed verified artifact.
