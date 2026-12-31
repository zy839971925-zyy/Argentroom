# Argentroom · source of truth

Start at the [photographer's guide](README.md) for the app or the [release checklist](RELEASE_CHECKLIST.md)
for the maintained distribution procedure. This page describes this tree, not a claim that a build has shipped.

## Where to check a claim

| Question | Authority |
| :--- | :--- |
| Which version is available? | [Official Releases](https://github.com/zy839971925-zyy/Argentroom/releases) and their attached APKs. The current source version may be newer. |
| What does this source build? | [App configuration](../app/build.gradle.kts), [version catalog](../gradle/libs.versions.toml), [wrapper](../gradle/wrapper/gradle-wrapper.properties) and module lockfiles. |
| Which film, paper or preset? | [Stock catalogue](../app/src/main/assets/silverphase/stock_catalog.json), [printing rules](../app/src/main/java/com/argentroom/app/look/catalog/SilverPrint.kt), [preset values](PRESETS.md) and [profile provenance](UPSTREAM_PARITY.md). |
| What should match? | [Engine fixtures](../tools/parity/run_engine_parity.sh), [maintainer contracts](MAINTAINERS.md) and [mask schema](MASK_JSON_SCHEMA.md). |
| What changed in the interface? | [Studio styles, permission matrix and fallback checks](STUDIO_STYLES_AND_ACCESS.md). |
| What changed in Fast export? | [800T strip: timings, pixel comparisons, memory, limitations and replay](PERF_EDGE_EXPORT.md). |
| What proves a phone export time? | [Physical-device protocol](RELEASE_CHECKLIST.md#measure-a-phone). CPU kernels, software GPU and emulator results have narrower scope. |
| Who signs and publishes? | [Release checklist](RELEASE_CHECKLIST.md), [automation reference](../.github/workflows/README.md) and [manual Release job](../.github/workflows/release.yml). |
| Which notices and source bundles ship? | [Notices](../NOTICE.md), [licensing](LICENSING.md), [LibRaw integration](../lib/libraw/README.md) and [bundle verifier](../tools/compliance/libraw_bundle.py). |

## Checked versions

| Component | Source setting |
| :--- | :--- |
| App | `2.0.4` / versionCode `53` · `com.argentroom.app` |
| SDK | min 24, target 36, compile 37 |
| Build tools | Android `36.0.0`, JDK 21, JVM target 17 |
| Build system | AGP `9.5.0`, Kotlin `2.4.21`, Gradle `9.6.1` |
| Native | NDK `28.2.13676358`, CMake `3.22.1` |
| RAW | Patched LibRaw `0.22.2`. Upstream archive verified by SHA-256. |
| Engine table | 62 cases per leg + 1 Linux-only GNU ld refusal probe (63 on Linux CI), `-O2` and `-O3 -ffast-math -fno-finite-math-only`. Read the logs for conditional skips. |
| ABI | Optimized test build: `arm64-v8a`. Release candidate: `arm64-v8a`. API 35 smoke translates ARM64 on its x86_64 guest. |

The Android build needs platforms 37.0 and 36, platform tools, the pinned native tools and a
compatible SDK installation. Android Studio or an equivalent command-line environment is fine.
The SDK level for compiling is not the minimum Android version supported at runtime.

[Android pipeline checks](ANDROID_PIPELINE_CHECKS.md) cover the JVM, native bitmap and device-specific paths.

## Start a change

1. Run `bash tools/ci/source_checks.sh` with Python 3.11+ and Bash. This does not need an Android SDK or a production signing key.
2. Run the tests relevant to your change. Native numeric changes need both compiler settings and
   the applicable GPU checks. UI changes need small and large screens, both languages, larger text
   and reduced motion. A desktop capture is not a device test.
3. Re-run [CI](../.github/workflows/ci.yml) on the reviewed commit. Follow
   [the checklist](RELEASE_CHECKLIST.md) before distributing a build.

The inherited [production plan](PRODUCTION_READINESS_PLAN.md) and [R5](history/PERF_R5_REPORT.md) /
[R6](history/PERF_R6_REPORT.md) performance notes are historical context. They do not prescribe release
steps for this fork. Never infer a current phone SLA from an earlier host measurement.
