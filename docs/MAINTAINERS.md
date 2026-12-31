# Maintainer guide

For people building the app or changing the engine. User guides start at [README.md](README.md).
[EXECUTION_INDEX.md](EXECUTION_INDEX.md) says which document owns what, and pins the toolchain.
[CONTRIBUTING.md](../CONTRIBUTING.md) is the step-by-step for a pull request. Build files,
workflows and tests outrank prose: if this page and the code disagree, the code is right and
this page needs fixing.

## Architecture

```text
content Uri / demo source
        |
        +-- supported RAW/DNG --> patched LibRaw 0.22.2 --> linear RGB
        +-- supported platform image --------------------> linear RGB
        v
LinearImage: interleaved native-order float32 RGB
        |
        +-- scene-linear TIFF32F: verbatim input primaries, untagged --> publication
        +-- preview: bounded linear proxy    +-- export: full-resolution source
        v
SpektraEngine JNI facade --> libspektra.so
        |
        +-- look bake: synthetic lattice, spatial/stochastic effects off --> .cube / CLF
        +-- Strict Exact CPU: f64 where parity requires it (the reference)
        +-- Fast: CPU approximations and eligible Vulkan stages with CPU fallback
        v
native-owned float32 RGB result + explicit lease
        v
app grade / masks / frame / output conversion
        v
JPEG / PNG8 / PNG16 / TIFF16 / TIFF32F / Ultra HDR --> digest-verified publication
```

| Module | What it is |
|---|---|
| `:app` | `com.argentroom.app`. Compose UI, editor state (`EditorViewModel` and friends), Library, recipes, presets, masks, preview and export orchestration. Manual DI in `AppContainer`. |
| `:engine:spektra-core` | `libspektra.so` and the Kotlin facade `SpektraEngine` / `SpektraParams`. Profiles, spectral LUTs and ICC profiles under `src/main/assets/spektra/`. |
| `:lib:libraw` | `libsfraw.so`, patched LibRaw: RAW/DNG to linear ProPhoto RGB. See [lib/libraw/README.md](../lib/libraw/README.md). |
| `:lib:tiffwriter`, `:lib:pngwriter` | 16-bit and float TIFF/PNG writers. |
| `baselineprofile` | Baseline and startup profiles. |

Engine layout (`engine/spektra-core/src/main/cpp/`): `spektra_jni.cpp` contains the engine JNI entry points; `runtime/stages/` holds `filming`, `printing`, `scanning`, `crop_resize` and
`autoexposure`; `model/` the photographic math; `kernels/` the hot numeric primitives; `gpu/`
the Vulkan route.

## Build

JDK 21, NDK r28c (`28.2.13676358`), CMake 3.22.1, build-tools 36.0.0. Exact pins are in
[EXECUTION_INDEX.md](EXECUTION_INDEX.md).

```bash
./gradlew :app:assembleDebug        # debug APK, all three ABIs
./gradlew :app:testDebugUnitTest    # JVM unit tests
./gradlew :app:lint                 # abortOnError, no baseline
bash tools/ci/source_checks.sh       # Python 3.11+, no SDK or signing key
```

Dependency locking is strict. Update affected lockfiles together with a dependency change.
Review their diff and do a clean build; CI does not write or commit locks for you.

## Engine parity

The reference stages covered by the Python spektrafilm fixtures must remain within
**oracle tolerance** (`max_abs <= 1e-4`, `rms <= 1e-5`) and remain byte-identical across worker
counts for the same build. Any change under `engine/spektra-core/src/main/cpp/**` must keep the host parity suite
green:

```bash
bash tools/parity/run_engine_parity.sh                    # the -O2 leg
SPK_PARITY_EXTRA_FLAGS="-O3 -ffast-math -fno-finite-math-only" bash tools/parity/run_engine_parity.sh
```

CI runs both legs. The parity build has no Vulkan, so it says nothing about `gpu/`; run
`SPK_GPU_VALIDATE=1 bash tools/gpu_gates/run_gpu_gates.sh` (lavapipe) for GPU changes, and check that it reports
`engaged=1`. `-fno-finite-math-only` is required: scanning relies on NaN propagation. A new
engine `.cpp` must be added to `CMakeLists.txt` by hand; `bash tools/arm64_check/check_android_link.sh`
catches a missing one. The oracle and golden format are in [tools/parity/](../tools/parity/).

## Export identity contract

"Bit-identical" is not one promise. The accepted levels (issue #126, approved 2026-09-01):

| Level | Status | Promise |
|---|---|---|
| C0 same-build deterministic | Accepted, gated | Same build and device: byte-identical engine samples on repeat runs and at 1/2/4/8 workers |
| C3 decoded-output identity | Accepted, gated | Identical decoded samples and normalized metadata, even if the compressed stream differs |
| C4 container identity | Scoped | Whole-file SHA-256 only where the container can be made clock-deterministic (PNG16, TIFF16 with a fixed clock); JPEG is not C4 |
| C1 historical, C2 portable | Rejected | No promise of identical bytes across releases, compilers, ABIs, CPUs or devices |
| E3 Fast GPU | Tolerance-bounded | Within approved error of the CPU route and deterministic on one device and driver; never parity evidence |

A performance or identity claim must name its level, its build type (never size a lever from a
debug APK) and its workload. Exports above 16 MiP render in overlapping bands, within the parity
tolerance of a whole-frame render; above the whole-frame limit the diffusion filters use a
near/far split gated at `|log10| <= 1e-3`.

## Native boundary and lifetime

- Every native allocation has one owner (`LinearImage`, `SimResult`, LibRaw `LinearResult`,
  `NativeBufferOwner`). A direct `ByteBuffer` is only a view; a `DataLease` keeps the allocation
  alive until the lease closes. Owners close idempotently.
- `SpektraEngine.close()` takes a write lease, so it cannot destroy the handle while a render or
  its cancellation callback is still running.
- All caller geometry is widened before multiplication and checked before allocation; direct
  buffers are checked for position, limit, capacity, alignment and byte order.
- Every JNI entry point catches `std::bad_alloc`, `std::exception` and unknown exceptions; no C++
  exception unwinds into ART.
- Cancellation is polled in LibRaw, every engine stage, the writers and large result copies.
  Render and export generations use monotonic IDs, so a cancelled or superseded result is never
  published.
- R8 cannot see members resolved from JNI by name. `tools/r8_check/check_release_dex.sh` fails a
  release dex that lost one; teach `tools/r8_check/jni_inventory.py` about any new by-name lookup.

## Storage and publication

| Path | Guarantee |
|---|---|
| MediaStore export, API 29+ | The row stays pending while bytes are copied and SHA-256-verified; it is published only after the check. A journal recovers or deletes interrupted exports on the next start. |
| Public Pictures, API 24-28 | Written to a `.part` file, synced, verified, then renamed. |
| SAF document | Flushed, closed, reopened and verified; an app-created document is deleted on failure. |
| Presets, recipes, masks | Versioned JSON through `AtomicFile`; bounded strict UTF-8 reads; a corrupt or newer-version file is quarantined, never overwritten. |
| Source URIs | Only restored while the persisted grant is still valid and readable; otherwise the user is asked to choose the file again and the recipe is kept. |

Edits are a recipe keyed to the source, so the original is never written. The mask format is in
[MASK_JSON_SCHEMA.md](MASK_JSON_SCHEMA.md) and [schema/](schema/).

## RAW decoding

spektrafilm reads RAW through `rawpy`, a binding over LibRaw, so "RAW like spektrafilm" means
LibRaw with the same `postprocess` settings: linear 16-bit, camera white balance, ACES
intermediate, then linear ProPhoto RGB for the engine. LibRaw is pinned (0.22.2) and patched; the
patches and their licence route are in [lib/libraw/README.md](../lib/libraw/README.md) and
[dependencies/LIBRAW.md](dependencies/LIBRAW.md). Large files decode off-heap, with a half-size
and embedded-preview ladder when memory is short. If LibRaw cannot read a DNG, Android's decoder
is used and the app says the result is display-referred.

## Device and instrumentation checks

The minified target and its instrumentation must agree on class and member descriptors. Review
`app/proguard-rules.pro`, the `androidTest` entry points and
[the release-DEX gate](../tools/r8_check/check_release_dex.sh) together after any Kotlin API or
package move. Check synthetic default-argument bridges as well as the direct method. A JVM
class-file check is useful early feedback; only the optimized APK proves the members survived R8.

The wrapper feeds the manual checks and the generated JNI inventory to a
[single-pass verifier](../tools/r8_check/dex_boundary.py). It reads the default plain output
of [Android's dexdump](https://android.googlesource.com/platform/art/+/master/dexdump/dexdump.cc)
from every `classes*.dex`. Overloads are valid when the requested prototype is present, and
an inherited Kotlin facade can cross DEX boundaries. Identical requirements from the two
lists are each checked. Conflicting owners, duplicate class or member definitions, broken
name/type records and truncated output fail rather than borrowing a match from a neighbour.
Only `java.lang.Object` may lack a superclass. Exported native-method checks that can name
only a method still require a method (a field of the same name is not a match).

Run `python3 tools/qa/portable_suite.py --init --pattern test_dex_boundary.py release` for
the small offline fixtures. These model text records, not the shipping DEX. An SDK update
still needs a fresh optimized-APK check with its own build-tools.

### Offline JVM command

With the pinned toolchain and dependencies already cached:

```bash
./gradlew --offline :app:testDebugUnitTest :engine:spektra-core:testDebugUnitTest \
  :lib:libraw:testDebugUnitTest :lib:pngwriter:testDebugUnitTest :lib:tiffwriter:testDebugUnitTest
```

### API 29+ device gate

Use a dedicated, authorized test device with writable MediaStore. To exercise the release
instrumentation locally on Windows PowerShell, provide matching test-signed artifacts:

```powershell
.\tools\android\run_release_device_gate.ps1 `
  -AppApk '<path-to-test-signed-app.apk>' `
  -TestApk '<path-to-matching-androidTest.apk>' `
  -DeviceSerial '<adb-serial>'
```

The [device script](../tools/android/run_release_device_gate.ps1) also supports `-Build` for
a local test-only build. A checkout can contain a public debug fixture; an extracted archive
uses the Android user home's debug keystore. Run `:app:assembleOptimized` first to provision
that test identity when needed. Do not run with local production signing configuration, upload
the evidence directory or uninstall an existing user installation to force a test to pass.

The release workflow runs its [own emulator gate](../tools/ci/release_device_smoke.sh) on the
exact signed candidate. The host JVM, emulator, physical ARM64 render harness and actual editor
measurement serve different purposes. See [the measurement protocol](RELEASE_CHECKLIST.md#measure-a-phone).

## Privacy and updates

The default offline build strips update permissions. Setting `-Pspk.updateChannel=github`
selects the [GitHub release manifest](../app/src/githubRelease/AndroidManifest.xml) for release builds.
The official channel supports manual checks, optional background checks and verified downloads.
Installation still requires Android confirmation. See the [update notes](releases/v1.3.10.md).

The 1.4.7 build no longer includes an AI skin model or inference runtime.
Legacy semantic mask JSON is kept read-only and its adjustment is disabled before any inversion;
geometric masks and film colour remain unchanged. Diagnostic reports remain local unless the user
shares them. Do not assume reports are anonymous. Review the content before publishing a reproducer.

## Release and attribution

Use the [manual release checklist](RELEASE_CHECKLIST.md). Its signing and publication environments
are separate; both are skipped by default. The app's GPLv3 attribution and the LibRaw source
route are documented in [LICENSING.md](LICENSING.md) and [NOTICE.md](../NOTICE.md). Keep
`app/src/main/assets/legal/argentroom/NOTICE.md` and the root notice byte-identical. A notice or
profile change needs fresh asset validation, not just a documentation edit.

## README art

The [darkroom cover](brand/darkroom.svg) is a self-contained vector illustration, not a sample
render. It uses outlined Playfair Display and DM Mono lettering, with no runtime font fetch.
Older artwork under `images/` is historical. Use current Compose captures, label their render
environment and preserve image provenance when replacing screenshots.
