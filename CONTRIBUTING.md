# Contributing

Thanks for looking. This project is a parity-first port of a research engine, so the bar for
engine changes is unusual: **numbers before opinions**. Read this before opening a pull request.

## The one rule that governs everything

The Strict Exact CPU route must match the pinned Python oracle within the declared tolerance (`max_abs <= 1e-4`, `rms <= 1e-5`) and stay byte-identical across
worker counts for the same build. It does not mean identical bytes across CPU architectures or
compiler flags — `-ffast-math` reassociates, and that is expected.

Any change under `engine/spektra-core/src/main/cpp/**` must keep the parity suite green. There is no
exception for "it looked the same to me".

## Before you start

Read [`docs/EXECUTION_INDEX.md`](docs/EXECUTION_INDEX.md). It declares which documents are current
authority and which are historical evidence. Dated files (`*_2026-*`, `AUDIT.md`) record what was
true when written; they are not a work queue.

Check the [Argentroom issue tracker](https://github.com/zy839971925-zyy/Argentroom/issues) first.
Do not treat a historical upstream ticket as a current request for this fork.

## Toolchain

| Tool | Pinned version |
|---|---|
| JDK | 21 (use Android Studio's JBR; a PATH JDK 26 breaks Gradle) |
| Gradle / AGP | 9.6.1 / 9.5.0 (Kotlin 2.4.21 built in) |
| NDK | r28c (`28.2.13676358`) |
| CMake | 3.22.1 |
| Build tools | 36.0.0 |

```bash
sdkmanager "platforms;android-37.0" "platforms;android-36" "platform-tools" "ndk;28.2.13676358" "cmake;3.22.1" "build-tools;36.0.0"
```

## Running the gates

```bash
# Portable source checks (Python 3.11+, Bash)
bash tools/ci/source_checks.sh

# JVM unit tests and lint (APK assembly itself does not need QA)
python3 tools/qa/android_suite.py init
./gradlew :app:testDebugUnitTest :app:lint

# Debug APK (defaults to ARM64)
./gradlew :app:assembleDebug

# The engine parity suite — the real gate. Runs on the host g++ toolchain.
bash tools/parity/run_engine_parity.sh /tmp/parity-out

# The second leg, at the flags the release APK actually ships with
SPK_PARITY_EXTRA_FLAGS="-O3 -ffast-math -fno-finite-math-only" \
  bash tools/parity/run_engine_parity.sh /tmp/parity-ship
```

Both legs must pass. See the [manual CI workflow](.github/workflows/ci.yml) and its
[release counterpart](.github/workflows/release.yml). Read per-case skips separately.

## Things that will fail review

- **A new `.cpp` not added to `engine/.../cpp/CMakeLists.txt`.** The host parity build globs; the
  Android build enumerates. A missing entry passes every host gate and fails only at the Android
  link step. Check with `tools/arm64_check/check_android_link.sh`.
- **A JNI-resolved symbol without a keep rule.** R8 removes members that only native code names by
  string. This shipped a real defect once: 19 engine parameters silently marshalled as `0.0` in
  every release build. `tools/r8_check/check_release_dex.sh` gates it now.
- **A performance claim from a debug build.** Debug and release differ unevenly per module. State
  the build type on every timing, and never size a lever from a debug APK.
- **A GPU change without a host gate.** The Fast GPU route is tolerance-bounded and fails closed to
  the CPU. New passes need a lavapipe gate that measures against the f64 CPU stage and proves the
  device actually engaged.

## Numeric work on the GPU

If you touch `engine/.../gpu/`, two hard-won rules apply:

1. **The shader derives no parameter of its own.** Sigmas, filter classes, weights, coefficients and
   tap radii are computed on the host in f64 and shipped in a table. Anything quantised — a class
   flag, an integer radius — will disagree with the f64 CPU somewhere reachable.
2. **Never silently clamp what the oracle does not clamp.** If the GPU cannot hold a parameter range
   inside the tolerance band, refuse the request and let the CPU render it.

## Test signing

Some Git checkouts include a public `debug.keystore` fixture for repeat installs across
development machines. In source archives without that file, Android Gradle Plugin uses its
normal machine-local debug key. Both `debug` and `optimized` are **test builds**. They cannot
upgrade an official release. Use a separate test device and back up your work
before changing signers. Never copy a release key into the repository.

## Commits and pull requests

Conventional commit prefixes: `feat`, `fix`, `refactor`, `docs`, `test`, `chore`, `perf`, `ci`.

A pull request should say what changed, what it measured, and which gates ran. Evidence beats
description: paste the numbers.

## Licence

GPL-3.0. This project is a derivative of the GPLv3 spektrafilm engine, so contributions are GPLv3
too. The attribution "Film modeling powered by spektrafilm" must stay.
