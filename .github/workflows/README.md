# Argentroom automation

| Workflow | Start | Result |
| --- | --- | --- |
| [Build](build.yml) | Pull request, push to main, manual | Test-signed optimized APK for ARM64. Not a Release. |
| [CI](ci.yml) | Manual | Host parity on two compiler settings, software Vulkan, offline contracts, JVM tests, Android 35 smoke. No publication. |
| [Release](release.yml) | Manual on the official `main` branch | Default: unsigned preflight only. `sign_only` signs and verifies the exact candidate, then retains its public asset set as a short-lived Actions artifact; the owner can publish it through the authenticated GitHub CLI without a separate publication token. `publish` uses the protected in-workflow publisher. |

The repository retains the generic full-qualification [Release](release.yml) workflow as a
maintenance/reference route. Current official per-version distribution uses a separately
reviewed exact-source version binding, the protected original production signer, and a
single APK; see [release checklist](../../docs/RELEASE_CHECKLIST.md) and the
[actual previous official run](https://github.com/zy839971925-zyy/Argentroom/actions/runs/52189431994).
Never reuse an old version workflow for a new release. Never upload a test APK as a stable release. Never commit production signing files.
Historical version-locked 1.4.6/1.4.7 research recipes are archived in their respective source revisions. Current native, camera and V2 research evidence workflows remain available, alongside the regular qualification and official release workflows.
The Gradle wrapper, action commits and Android tool versions are pinned. Changes to those pins
need review together with the [source checks](../../tools/ci/source_checks.sh).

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
