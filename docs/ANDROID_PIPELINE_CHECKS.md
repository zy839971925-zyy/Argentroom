# Android import, rendering and export checks

Use this with the [release checklist](RELEASE_CHECKLIST.md). The commands below are
verification steps, **not** a signed APK, a completed Actions run or a phone timing.
The source review used standalone host compilers, linked resources, JUnit and
Robolectric. It did not accept SDK licenses or run a physical handset.

## Export stage feedback

The stage beside the editor progress bar and in the camera, Library and background
notification is a job-owned event, not a phase inferred from elapsed time or the
percentage. Progress remains a separate estimate; where a route has not reported
a stage, show an indeterminate state instead of guessing. Cancellation records only
a request; it cannot undo an already committed file.

| Route | Expected evidence |
| --- | --- |
| Fresh JPEG/PNG/TIFF | Decode, metadata if gathered, film simulation, output adjustments, encoding, destination write/readback verification, finalization. A fast job may skip *displaying* brief stages. |
| Valid encoded cache hit | Source checks, destination write/readback verification and finalization. Never claims film simulation or re-encoding. |
| Valid floating-point render reuse | No new film simulation. HDR output may still reopen the source for its scene highlight tap. |
| Scene-linear TIFF | Decode and encode, without film simulation or grading. |
| Batch / camera | Only stages reported for the current file and job. A RAW-to-JPEG fallback can re-enter decode without ever borrowing another job's stage. |
| Android 7–9 | Names verification of the gallery file, not MediaStore publication; the latter applies on Android 10 and newer. |

To verify on an Android device, import a large JPEG, adjust an exposure value and
export twice with the same settings. Watch the foreground progress and notification.
Compare a run that used the encoded cache, a camera capture, and a cancel while the
provider is still working. Do not treat 99% or the finalization label as proof that a
photo appeared in the gallery. Success remains tied to the confirmed stored result.

## Daily ARM64 iteration

For a phone-focused development loop, limit the native payload, not the API
floor. These local tasks do not exercise the signed release or prove mobile
performance. Run the native build only when you need a device package.

```sh
./gradlew -Pspk.abis=arm64-v8a :app:testDebugUnitTest \
  --tests '*.SpCamera*Test' --tests '*.FilmicLc*Test' --tests '*.ProfileCurveInspectorTest'
./gradlew -Pspk.abis=arm64-v8a :app:assembleDebug
```

The JVM tests run on the **host**, not on an ARM CPU in Android. ARM64 is
a packaging choice, not an increase to minSdk 24. A 32-bit-only Android
userspace cannot load these libraries. Neither a debug build nor Build's
test-signed, optimized ARM64 artifact is an in-place upgrade for the
published app. Do not uninstall the production app as a workaround.

## Offline ARM64 preflight before signing

**仅检查下一版的未签名包。** 它不能安装，不证明已用正式证书签名，也不验证
覆盖安装或手机速度。不要卸载现有版本。发布仍需走下方完整流程。

Use a clean, credential-free checkout with JDK 21, Android SDK and cached
Gradle dependencies. Run in a **new shell** from the repository root.
This rebuilds the release variant without any signing material, not debug.
It is safe to keep a production installation on your phone: the commands
never contact it. A single worker prevents lint and R8 from competing
for memory on small hosts; the same release tasks still have to pass.

```sh
set -eu
test ! -e keystore.properties
gradle_log="$(mktemp)"
echo "Local log: $gradle_log"
./gradlew --offline --console=plain --max-workers=1 -Pspk.abis=arm64-v8a \
  :app:assembleRelease >"$gradle_log" 2>&1
tail -4 "$gradle_log"
```

Inspect the exact output just built. A release inventory check is not signing or publication approval. The
application ID and version must match Gradle. The native checks examine
each library's architecture and page alignment. The DEX check looks for
classes and members that JNI needs *after* R8 has run.

```sh
set -eu
bt="${ANDROID_HOME:?Set ANDROID_HOME}/build-tools/36.0.0"
apk=app/build/outputs/apk/release/app-release-unsigned.apk
test -s "$apk"
test -s app/build/outputs/mapping/release/mapping.txt
test -s app/build/outputs/native-debug-symbols/release/native-debug-symbols.zip
sha256sum "$apk"
python3 tools/release/check_candidate.py --apk "$apk" --aapt "$bt/aapt2"
"$bt/zipalign" -c -P 16 4 "$apk"
python3 -B tools/quality/arm64_preflight.py --apk "$apk"
python3 - "$apk" <<'PY'
from pathlib import Path
import sys, zipfile

with zipfile.ZipFile(sys.argv[1]) as z:
    for module in ("app", "engine/spektra-core", "lib/libraw"):
        root = Path(module, "src/main/assets")
        sources = [p for p in root.rglob("*") if p.is_file()]
        if not sources:
            sys.exit("No assets in " + module)
        for p in sources:
            if z.read("assets/" + p.relative_to(root).as_posix()) != p.read_bytes():
                sys.exit("Asset mismatch: " + str(p))
        print(module, len(sources), "unchanged assets")
PY
bash tools/r8_check/check_release_dex.sh "$apk" "$bt"
```

**Only have the APK?** For a read-only layout check on a trusted local file,
run just `python3 -B tools/quality/arm64_preflight.py --apk "$apk"` (Python
3.10+; optionally add `--expected-sha256` with an independently recorded
digest of these exact bytes). No Android SDK, credential, installation,
downloads or device connection. The tool prints JSON to stdout, inspects
the ZIP members and checks **every** native ELF, including dependencies.
It expects this project's ordinary single-disk, comment-free ZIP32 APK
with direct-load, uncompressed ARM64 libraries and 16 KiB-aligned file
data. This is intentionally narrower than all valid Android containers.
A 16 KiB ZIP offset and the alignment of each ELF `PT_LOAD` are different
requirements; neither proves a working 16 KiB runtime. See the
[Android page-size guide](https://developer.android.com/guide/practices/page-sizes)
and [zipalign](https://developer.android.com/tools/zipalign).

This host-only result does not replace `aapt2`, `zipalign`, R8/JNI
inspection, asset matching, release identity, licensing or signature checks.
Verify the **final signed file** on a compatible ARM64 device with the
production app still installed: same application ID, higher version code,
matching signing lineage, install as an upgrade without clearing data,
reopen saved recipes and perform actual JNI preview/export. Verify the
runtime page size on the tested device; a 4 KiB run does not qualify 16 KiB.
Do not relabel an x86_64 emulation run as native ARM64, reuse a debug key
or change the production ABI gate on this tool's evidence.

Record the source revision, APK hash, logs, symbols and mapping together.
Signing changes the bytes. Never reuse this hash, swap in this APK for
the signed device gate, or use the test-only ABI switch for publication.

### Which optimization did Gradle use?

`assembleRelease` is a **Gradle variant**. It does not imply CMake
`Release`. Inspect the generated commands from the same build before
reusing host benchmarks. On Linux, without rebuilding or executing any
compilation command:

```sh
db=engine/spektra-core/.cxx/tools/release/arm64-v8a/compile_commands.json
python3 tools/perf_lab/android_compile_profile.py "$db" "$gradle_log"
```

The report matches the Gradle configure/build task names against the NDK
working directory, groups sources by selected arguments in their recorded
order and fingerprints both input files. Keep raw logs and compiler paths
private. Use a fresh successful plain log, not concatenated CI jobs or a
stale build directory. This is evidence of a recipe, not proof by itself
that an arbitrary APK was built with it. Cross-check the stripped library
against the APK entry; keep the unstripped ELF with the same build ID:

```sh
python3 - "$apk" <<'PYLIB'
from pathlib import Path
import sys, zipfile

member = "lib/arm64-v8a/libspektra.so"
folder = Path("app/build/intermediates/stripped_native_libs/release/stripReleaseDebugSymbols/out")
with zipfile.ZipFile(sys.argv[1]) as z:
    if z.read(member) != (folder / member).read_bytes():
        sys.exit("Spektra library differs from the stripped build output")
print("Spektra library matches the local stripped build")
PYLIB
```

In one local unsigned ARM64 preflight (source tree
`7bcb2855dc19907ec7c4d50e86b1702c2757850c`, NDK 28.2.13676358),
Gradle selected **RelWithDebInfo** for Spektra. All 52 C++ units listed
`-O2 -g -DNDEBUG`, not `-ffast-math`; `kernels/unpack_srgb.cpp`
also listed `-fno-fast-math -ffp-contract=off`. The stripped
`libspektra.so` matched the APK entry byte for byte; the pre-strip and
post-strip build IDs matched. This is not a claim about another revision,
other native libraries, device throughput or a signed release.

Keep **both** parity legs. The historical `--shipping` switch on the
film probe and the host `ship` leg mean the standalone CMake `Release`
stress flags (`-O3 -ffast-math -fno-finite-math-only`), not an automatic
read of Android flags. Different floating-point association can change
both pixel values and stage timings. Match the actual optimization for a
second comparison. Even matching `-O2` does not turn a host into an
Android device or a kernel benchmark into an end-to-end export.

## Reproduce from the source root

Use a configured Android build host matching the [release workflow](../.github/workflows/release.yml).
The following tasks do not publish a release. The shipping contract is ARM64 only.
The API 35 guest must load the ARM64 libraries. The [signed candidate smoke test](../tools/ci/release_device_smoke.sh)
installs the authenticated previous release, updates in place, reads back the exact installed APK,
then runs both instrumentation entry points. No sibling x86 build is accepted.
A native-bridge emulator does not measure ARM64 phone performance or camera colour.

```sh
./gradlew -Pspk.abis=arm64-v8a \
  :app:testReleaseUnitTest :engine:spektra-core:testReleaseUnitTest \
  :lib:libraw:testReleaseUnitTest :lib:pngwriter:testReleaseUnitTest \
  :lib:tiffwriter:testReleaseUnitTest :app:lintRelease --stacktrace
./gradlew -Pspk.abis=arm64-v8a \
  :app:assembleReleaseAndroidTest :engine:spektra-core:assembleDebugAndroidTest --stacktrace
```

On JDK 21 the app's **forked host test JVM** opens `java.base/java.io` so Robolectric
can close file descriptors during actual image reads. That option is not an APK, device
or Gradle daemon setting. `SettingsDataStoreTest` uses Robolectric on API 24 and 35 so
AndroidX's SDK-dependent atomic file move is covered on both sides of API 26.
`LibraryPreviewCacheTest`, `SpMaterialBrowserUiTest` and
`FilmPreviewPolicyTest` exercise thumbnail reuse, headroom controls and recipe round trips.

A focused CPU check needs only a C++17 compiler. It covers all 16,777,216 RGB8
triples, odd strides, partial bands, non-opaque input and invalid bounds.
This exercises arithmetic and memory layout, not Android bitmap locking.

```sh
cpp=engine/spektra-core/src/main/cpp
mkdir -p build/android-pipeline
c++ -std=c++17 -O3 -ffast-math -fno-finite-math-only -I"$cpp" \
  "$cpp/tests/test_unpack_srgb.cpp" "$cpp/kernels/unpack_srgb.cpp" \
  -o build/android-pipeline/test_unpack_srgb
build/android-pipeline/test_unpack_srgb
```

The full numerical gate is `tools/parity/run_engine_parity.sh`, not just this test.
For import and publication regressions, see `SourceMetadataTest`, `SourceAccessTest`,
`SharedSourceCopiesTest`, `NativeBitmapIngressTest`, `EncodedBitmapRowsTest`
and `ExportRuntimeCancellationTest`. When testing the UI, also change selection
mid-copy, recreate the Activity, retry after a revoked grant, cancel a cache hit
before publication and cancel immediately after publication. The last case must
report the one saved item, without triggering a second write.

## Check mirrored and rotated imports

Use [DecodeOrientationTest](https://github.com/zy839971925-zyy/Argentroom/blob/c46a07b32623fa7517e3bfe65918f20255049c1d/java/com/argentroom/app/DecodeOrientationTest.kt)
for the eight EXIF orientations, user quarter turns, buffer windows and cancellation.
On a phone, try a mirrored portrait and a rotated panorama with labelled corners. Check
the preview, crop, export and an interrupted retry. EXIF mirroring happens in the
stored pixel grid **before** the turns. Straightening still interpolates separately.
A successful LibRaw decode is already upright.

<details>
<summary>Host check: fewer passes, with a CPU trade-off · 主机对照与取舍</summary>

A host test compared separate orientation passes with the combined pixel move.
The table reports the median of eight paired **old time ÷ new time** ratios per case
and size, four pairs in each execution order. Above 1 means a shorter move.

| EXIF + user turn | Full image copies | 4080 × 3060 | 6000 × 4000 |
| :--- | ---: | ---: | ---: |
| 7 · transverse | 2 → 1 | 1.99 | 1.94 |
| 6 · 90° + another 90° | 2 → 1 | 2.61 | 2.48 |
| 5 · transpose + 90° | 3 → 1 | 3.64 | 3.86 |
| 4 · vertical mirror | 2 → 1 | 3.73 | 3.45 |
| 2 · horizontal mirror | 1 → 1 | 1.22 | 1.23 |

All 64 pairs in the four multi-pass rows were faster. **A single horizontal mirror
used more CPU:** summed process CPU time was 2.14× and 1.51× the previous scalar
loop, respectively, while parallel work reduced elapsed time. The simple 90° and
180° controls ranged from 0.96 to 1.02, not a general speedup. The larger 90° control also used 1.33×
the process CPU time. The larger runs showed timing outliers and order effects,
with up to 8.12% virtual CPU steal. All observations were retained.
Opposite turns can keep an exclusively owned, tightly bounded writable input.
Neither a cancelled-out turn nor an already upright input has a meaningful speed ratio.

This used OpenJDK 21, three virtual CPUs and interleaved RGB float32 test buffers.
Full-output SHA-256 values matched in all 144 pairs across nine cases.
The input hashes were unchanged. Timing included thread startup, joining and owner handoff,
but not backing-store allocation, buffer preparation, hashing, decoding, simulation or
encoding. This measures one operation, **not** an Android speed or battery result.

多次旋转或镜像可以合并成一次像素搬移。单独水平翻转时，测试中虽然更快，但消耗了更多 CPU 时间。
普通的 90°、180° 旋转没有稳定提速。这是主机上单个步骤的对照，不能推算整张照片的手机导出耗时。

</details>

## Check interruption, recovery and the final file

1. **Leave during preparation.** Open the editor and take it off screen before the
   idle delay ends. Only the speculative full-size render should stand down. On
   return, an interrupted attempt waits out the normal delay again. A completed
   pass does not repeat just because the window was hidden. A paused but visible
   split-screen editor still counts as visible.
2. **Leave during an export.** Save the same edit while its background preparation
   is in progress, then leave or recreate the editor. A matching export can finish
   the work it joined. Confirm exactly one published file. An active meter may
   show **99%**; only publication means the save succeeded.
3. **Return to a different photo.** Open the film picker, switch away and choose
   another photo. Verify that only the new selection supplies newly rendered
   tiles. Enable the histogram: a progress label or error must not cover it.
4. **Change format.** Test JPEG and PNG first. On Android 14+, separately
   [check the saved Ultra HDR original](../tools/baseline/README.md#check-a-saved-file).
   A missing gain map before encoding must stop that save. The host cannot prove
   that the phone's codec and EXIF rewrite retain an attached map.

Host controls: `PrerenderVisibilityTest`, `PrerenderFlightTest`, `RenderPayloadCacheTest`,
`StockPreviewLifetimeTest`, `PreviewInstrumentsUiTest`, `RunningExportUiTest`,
`BitmapHandoffTest` and `ExportRuntimeCancellationTest`. These use controlled inputs;
they are not measurements of battery life or handset latency.

## Validate the actual Android bridge

Use a disposable test profile, with the **matching, same-certificate** release app
and release test APK already installed. The ordinary smoke test launches the app,
recreates its Activity and exercises storage. Use API 30+ to require the new path.

```sh
adb -s "$SERIAL" shell am instrument -w \
  com.argentroom.app.test/com.argentroom.app.ReleaseCandidateSmokeInstrumentation
```

Require both `TICKET174_OUTPUT_DESCRIPTOR: PASS` and
`RELEASE_CANDIDATE_INSTRUMENTATION: PASS`. The output contract now compares
all RGB32F bytes of an odd-width 1031×511 opaque sRGB bitmap against Android
`getPixels` on the same pixels with the alpha flag set. The first pass must use
the native reader on API 30+, and the second must not. On API 26–29 both must
use the fallback. A missing JNI symbol cannot pass by silently falling back on
API 30+. This check runs separately from the timing protocol.

The same output-contract probe calls the actual minified compare path through
`linearToDisplayArgb`. It checks the local pre-optimization `Math.pow` expression
at every 8-bit transition and the three neighbouring Float values on each side,
plus clipped, nonfinite and signed-zero inputs. Both ProPhoto and the pre-existing
wide-input viewing fallback are covered. A desktop result does not replace this
device check. The reference frame is not an export or a RAW colour calibration.

## Check source replacement and access changes

A content URI is a locator, not immutable photo data. The editor now probes its
source after the idle debounce and checks it again across decode, EXIF reads and
cache restoration. A different or unreadable previously identified source stops
the affected render before the wrong bytes can enter a reusable entry. The edit
stays open. A source that cannot establish a regular descriptor with stable
stat and length skips reusable caches and idle rendering. The normal decode
is still available if its grant allows it.

- **Ordinary providers:** check a complete SHA-256 and count, bracketed by
  current descriptor stats. An unchanged name, size, timestamp or pair of
  edge samples alone is not enough. Expect extra reads on these routes.
- **Eligible MediaStore rows:** after a full hash, the worker can reuse it
  only with matching row generation, volume and database epoch, device,
  inode, size, timestamps including a subsecond change stamp, and a fresh
  sample of both ends. This relies on MediaStore and filesystem revisions;
  it is not a bytewise reread or a lock on another app. A provider that
  swaps A → B → A between observations cannot be detected in general.
- **Before release:** on disposable photos, change the content behind one URI,
  revoke access and cancel during a read. Verify no cross-photo cache hit or
  partial publication, no lost edit and no new provider access on the UI thread.
  In `export timeline ms`, `identity` adds the initial and repeat probes;
  don't omit it when measuring editor latency. A deliberate retry must
  start with the currently authorized source.

The original-size caption reads bounds only when the phone bar is visible. The editor scopes
both dimensions and **Photo info** to the current photo and access state. Try a same-URI
replacement, revoke access while the sheet is open and grant access to a different image.
The old details must disappear. A provider may finish an already-started read; it must not
replace the next photo’s details.

## Check the compact phone editor

[See the paired layout control](images/darkroom/README.md#small-screen).
At 320 × 600 dp with large type, open More Tools. Drag the panel, show the keyboard,
scroll to the last action and close it. The photo must still fit and its zoom should survive.
Toggle the histogram: it must not move the photo. Try a long folder and close its filmstrip
by **touch**, not just an accessibility action. Repeat with a right-to-left layout; dimensions
are width × height and the current frame stays before the total.

The host tests include `CompactPhoneUiTest`, `PhoneCanvasFitTest` and `SpPixelSizeTest`.
Run them with the release unit tests above. The native-graphics fixture uses synthetic
labels, a small generated image and injected insets. Complete the gesture and permission
checks on an Android phone before publishing.

## Find a slow stage in one export

In **Settings → Diagnostics and error logs**, expand **Show breakdown** after a single-photo
export. The card reports one session result, not an average. The headline uses Android’s
monotonic clock from the editor’s export action to the writer’s confirmed save. Preview cleanup
and work after the save appear separately; Gallery indexing may finish later. Bars are shares of
the time to save. No line is drawn for a stage with no measured millisecond.

- **New render:** check film rendering against decoding, setup, post-processing and writing.
  A long wait for a pre-render is shown separately. The card does not attest to a cold start.
- **Reused render:** previously computed pixels are available, but the app still has to finish
  and encode the picture. The decoded input size can be absent on this path.
- **Reused file:** there is no new film render or encode. The card does not reopen the file to
  discover its dimensions. A scene-linear TIFF is different again: it bypasses film simulation.

Sizes identify the decoded input, film result and writer input when known. A crop, resize or
border can change them. A failed, cancelled or unconfirmed save never substitutes a previous
time. Clearing the event log also clears the card, even during a running export. The card is
not saved or added to the shared report. The existing diagnostic log can still contain its
regular timing lines.

For a release claim use the independent protocol below, not this readout.

`SessionExportTimingTest` checks the monotonic intervals against the diagnostic log.
`SessionExportCardTest` uses synthetic times and dimensions, never a claimed handset
result. `ExportRuntimeCancellationTest` pauses a controlled provider during a real staging
transaction to exercise both sides of the save boundary.

## Verify the 15-second goal, not a cache hit

Use an ARM64 physical test phone. Set `APK` to the exact installed, signed app
artifact. Keep the device cool and allow the protocol to settle between runs.
The benchmark uses synthetic inputs and exercises Gallery publication. It force-stops
the test app between groups and overwrites benchmark scratch files. To check both
looks, formats and sizes in one run, use a new output directory on the host:

```sh
python3 tools/baseline/run_render15.py "$APK" --serial "$SERIAL" --matrix ./phone-check
```

Allow 32 minutes of idle plus export work and cooling. The [full matrix protocol](../tools/baseline/README.md#one-local-report-for-all-40-timed-exports)
explains the strict Android 10+ cold-start thermal check, all 40 measured exports
and the local Markdown/JSON evidence. For shorter single-case diagnostics
with raw logs, run one of these instead:

```sh
python3 tools/baseline/run_render15.py "$APK" --serial "$SERIAL" --look default --format PNG8
python3 tools/baseline/run_render15.py "$APK" --serial "$SERIAL" --look 800t --format PNG8
```

Each invocation measures one cold and four warm **uncached** exports at both
4080×3060 and 6000×4000. Every run must finish in ≤15,000 ms at its original
dimensions. Repeat with `--format JPEG_Q95` before quoting a JPEG result. The
default is the fresh editor (Portra 400 + Supra Endura), not a film switch.
The 800T preset uses Kodak 2383, 4 EV headroom and +0.6 EV halation boost.

In each capture, read `samples[].used_native_bitmap_ingress` together with
`decode_breakdown_ms`. A false value means the Android conversion was used;
it is correct for wide, linear, alpha-capable or gain-map inputs. GPU request
flags do not prove dispatch: correlate the render ID with `stage-timings.log`.
The automated interval is decode through publication, **not** tap latency.
For one real editor observation, export a local diagnostics report and run:

```sh
python3 tools/baseline/check_editor_export.py "$REPORT" --size 6000x4000 --look 800t --format PNG
```

Do not upload personal photos or full diagnostics with public release evidence.
See [NOTICE](../NOTICE.md) for the Android port and film model credits.
