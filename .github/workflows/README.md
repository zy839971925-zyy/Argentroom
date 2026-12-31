# Actions: which workflow should I use?

| Task | Entry point |
|---|---|
| Build Android from a PR or main | `build.yml` |
| Independently qualify a revision (JVM, native, Vulkan, emulator) | `ci.yml` |
| Investigate camera behavior on an emulator | `camera-reliability-evidence.yml` (host evidence), then `v2-camera-avd-smoke.yml` (emulated hardware only) |
| Validate an Apple / OpenHarmony preview | `unified-apple-native.yml` / `unified-openharmony-native.yml` |
| Prepare and sign a stable APK | The active, version-bound release workflow. For the 2.0.6 line: `v206-build-only.yml`. Protected signing, retained artifact identity and checks must still pass. `release.yml` is the full qualification pipeline. |

For normal main pushes, the ordinary Build checks Actions for a matching official **push on the exact same commit** before producing a test APK. Commit titles do not control this decision. PR and manual builds are unchanged; if no owner can be verified, the normal build runs. This check has no signing or publication permission.

Completed one-off Android branch proofs and past version-specific signing buttons are **not current release entry points**. Their exact workflow definitions remain readable at [the 2.0.4 source snapshot](https://github.com/zy839971925-zyy/Argentroom/tree/e451baf7e88228addf429b8f8475431132105d35/.github/workflows). For example, use `git show e451baf7:.github/workflows/v203-build-only.yml` to inspect how an earlier release was built. The cleanup does not change a previous artifact, tag or test receipt.

## Evidence boundaries

- The [parity table](../../tools/parity/run_engine_parity.sh) is shared by CI and Release.
  Each compiler leg builds a fresh set of engine objects and links each native fixture against it.
  Software Vulkan tests run on Mesa lavapipe. Neither check establishes mobile performance.
- Both workflows invoke the [same committed fourteen-suite ASan+UBSan/TSan runner](../../tools/release/run_native_safety.sh).
  Its exact fourteen-suite host inventory covers native regression cases. The locked eight
  ASan+UBSan plus six TSan inventory is checked by the release contract tests. The Android JNI
  bridge is exercised separately by the emulator, not by a host-only test.
- An upload receipt includes the source commit, workflow run, attempt, artifact ID and digest.
  If the unsigned build itself must run again, re-run **all** jobs so both qualifications are
  produced in that attempt. If only signing/device smoke or publication failed, re-run the failed
  jobs in the same workflow: consumers still require their successful dependency's exact upload
  receipt (same run, commit, artifact ID and hash), with its actual producing attempt. An artifact
  from a different run or commit is never reusable.
- The signing job never runs Gradle. It checks the production certificate, aligns the candidate
  and verifies the exact installed base APK against the signed artifact. The API 35 guest must advertise ARM64 and actually install/run the ARM64 build over the pinned previous official APK. A native-bridge run is a compatibility check, not a measurement of ARM64 phone performance.
- The current approved public Release asset inventory is one signed ARM64 APK;
  necessary LibRaw corresponding source/relink, SPDX documents and checksum list
  remain verified public compliance companions linked from an immutable
  release-support commit. The older reusable workflow's own artifact inventory
  is not a license to add files to a future Release. Workflow artifacts can
  also be readable: use authorized public or synthetic test sources only.
  Never publish test APKs, instrumentation, signing files, local device logs
  or internal artifacts.

### GitHub direct-release channel

Only this workflow chooses `-Pspk.updateChannel=github`. Local/default, debug and optimized builds stay offline. The APK checks at assembly, transfer, after signing, staging and public-release verification all re-read the **binary AndroidManifest.xml**. The app must have the unique application-level GitHub update boolean and only the original approved permissions plus INTERNET, ACCESS_NETWORK_STATE and REQUEST_INSTALL_PACKAGES. The candidate receipts bind this channel to the APK digest; the publisher must not substitute an offline or test build. The app cannot silently install an update.

After upgrading, the private evidence set also records the [real Photo Picker → first Save test](../../tools/ci/GALLERY_SAVE_PROBE.md). This is the exact signed APK on an emulator, not physical hardware. Failure to produce the edited, uniquely decoded gallery output or to witness a genuine technical phase blocks this release.

## Source and changes

The candidate, attestation and Android smoke steps adapt
[Spektrafilm for Android at bb53c80](https://github.com/thetechgeekko/Spektrafilm-android/tree/bb53c80ab81f6f1d885ff613f4218f83c6c87f65/.github/workflows)
by Akshay Sharma (GPLv3). Argentroom keeps its own identity and release history, removes automatic
tag publishing, checks the shipping ARM64 ABI, qualifies software Vulkan and separates the signing
and publishing environments. The CI workflow is scoped to checked-in deterministic tests and
source integrity; it does not claim parity with every upstream research job.

[GitHub environment protection](https://docs.github.com/en/actions/how-tos/deploy/configure-and-manage-deployments/manage-environments) ·
[Artifact metadata](https://docs.github.com/en/rest/actions/artifacts) ·
[Release API](https://docs.github.com/en/rest/releases/releases)
