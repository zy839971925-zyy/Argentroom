# Export benchmark harness (#177)

## 15 s full-render phone check (not the cache SLO)

Use a **physical arm64 phone**, API 29+ for the thermal check. Build
`:app:assembleRelease :app:assembleReleaseAndroidTest` from the same revision.
The test targets `testBuildType = "release"`, not `debug`, `optimized` or the
Baseline Profile plugin's `benchmarkRelease`. Align and sign both APKs with the
same test certificate; install on a compatible test device. Never uninstall a
user's app or clear its data to get around a signature mismatch. The command
below assumes that pair is already installed. Supply the exact signed **app**
APK; the harness verifies the installed APK hash and rejects a debuggable target.

```bash
# From the repo root, with bash, python3, sha256sum and adb on PATH:
python3 tools/baseline/run_render15.py /path/to/signed-app.apk --serial SERIAL
python3 tools/baseline/run_render15.py /path/to/signed-app.apk --serial SERIAL --look 800t
```

Use a test session with no edits in progress. The runner force-stops the selected
app per size, pushes generated PNGs into its test directory, overwrites previous
on-device bench evidence and publishes, reads back and deletes its own test
exports. Evidence goes to a new `build/render15-*/` on the host. The test uses
a synthetic exposure ramp, chroma bands and fine checker, not the user's photo.
Default means the fresh editor (Portra 400 + Supra Endura), **not** the Portra
preset. `800t` applies the built-in Night preset (CineStill 800T + Kodak 2383).
Output is full-resolution PNG8. Add `--format JPEG_Q95` for a separate JPEG run.

- One first render in a fresh process plus four warm renders at **each** of
  4080×3060 and 6000×4000. Every sample bypasses the encoded cache and calls
  the engine directly. The harness waits 60 s between samples and checks
  thermal status before each one. Expect at least eight minutes per command.
- The time limit is **15,000 ms for every sample**, including the first.
  A single miss fails the run even if the warm median passes. Smoke captures,
  missing or repeated native render IDs, thermal misses, wrong dimensions,
  disabled required effects, unexpected profiles, digest drift and failed
  publication checks do not count as a pass.
- `total_ms` covers the benchmark's decode → simulate → grade → encode →
  MediaStore publication. Engine setup, source hashing, digest verification,
  UI scheduling and background pre-render coordination are outside it.
  For real editor latency, also inspect `export timeline ms` in the app logs:
  use `success=true route=RENDER`, `joined=false`, the expected `render=WxH` and
  `toGallery`; do not substitute an encoded hit or a joined render.
- The app's runtime mapper requests Fast render, Fast noise and GPU export.
  Requests do **not** guarantee a GPU dispatch. Match native `fast_film` and
  `gpu_film` lines to each `render_id` in `stage-timings.log`; incomplete logs
  leave the backend unknown. This check never gates the #179 cache-hit SLO.

### One local report for all 40 timed exports

On a dedicated, idle Android 10+ ARM64 test phone with the matching app and test
APK already installed, opt in with a **new directory** under an existing parent:

```bash
python3 tools/baseline/run_render15.py /path/to/signed-app.apk --matrix ./phone-check
```

Select a phone with `--serial` if necessary. Do not add `--look` or `--format`.
The command does not install APKs, clear app data or disable device power
management. As in single-case mode it **force-stops the test app** per group,
overwrites benchmark scratch files under the app's external files directory,
and briefly publishes synthetic test rows in Gallery. Back up earlier benchmark
evidence and finish active edits first. Do not use a personal photo library.

**Budget time, not just CPU.** There are 32 minutes of mandatory idle alone.
Allow about an hour for a cool, responsive phone; the run can take much longer.
Each sample waits up to five minutes for thermal status NONE and checks again
just before starting the timer. A hot or unverified start stops the run instead
of dropping a sample. Keep the phone connected, otherwise idle, and in the same
power and cooling conditions. There is a one-hour host timeout per group.
If interrupted, check the test phone before starting a new run. Do not merge
partial runs or keep only the fastest attempt.

The fixed order interleaves looks, formats and dimensions. Each row gets its
own fresh app process, one first render and four warm uncached renders. Cold
means the process's first render after engine setup, not a cold OS or empty
filesystem cache. The cancellation and Gallery reopen checks are separate
lifecycle probes, outside the 40 timed exports.

| Exit | Result | Read this as |
| ---: | --- | --- |
| 0 | `PASS` | All 40 verified full renders, each ≤15,000 ms. |
| 1 | `OVER_BUDGET` | All groups completed. At least one measured run exceeded the limit. |
| 2 | `INCOMPLETE` | A group was blocked, interrupted or invalid. This is not a timing result for the whole matrix. |

A time miss does not stop later groups. A stale APK, wrong source or route,
cache hit, incomplete work, mismatched repeat digests, inconsistent stage
totals, failed lifecycle probe or changed phone build cannot earn a pass.
Repeat checks are **within a group**: they do not assert that Fast and Exact,
or different drivers, produce identical pixels.

`report.md` compares cold, worst warm, worst total and worst simulate time;
the maxima can come from different samples. `report.json` retains the APK and
synthetic source hashes, model/API, profiles, per-run phases, decode route,
thermal readings and optional native film dispatch counts. Null GPU counters
mean missing or ambiguous attribution, not proof of CPU execution. A GPU
request is not a dispatch. The timer excludes evidence collection, prep,
idle, cooling and UI work. This is neither a #179 cache result nor proof that
every photo or device meets the target.

The host writes summaries after each group and keeps raw captures only in
temporary directories. Reports exclude the adb serial, full build fingerprint,
local filenames, media URIs, raw logs and traces. Review before sharing. Record
the exact phone build and power conditions separately in private lab notes.
The phone can still retain the latest benchmark scratch files. For local
inspection of raw evidence, use the single-case commands above.

### Normal editor export, without root or ADB

Use a current app build containing the editor timeline and the expanded
`export look` fields. In a fresh app session, import a test photo and export
it at full size, with no crop, rescale, border or frame. Use the fresh editor
or select the built-in CineStill 800T preset. Keep Fast render and Fast noise
enabled. Wait for completion, then use **Settings → Diagnostics → Share
diagnostics report** (设置 → 诊断与错误日志 → 分享诊断报告). Save the text file
locally. The report can include other sessions and device/crash details;
**do not post the full report**. No app-data clearing is needed.

```bash
python3 tools/baseline/check_editor_export.py report.txt --size 4080x3060
python3 tools/baseline/check_editor_export.py report.txt --size 6000x4000 --look 800t
```

Substitute the expected **render** dimensions, including portrait orientation.
Use `--format JPEG` instead of the default PNG, or `--run 3` to choose a run
within the latest recorded app process. Otherwise the last run is checked.
Only the event-log section is used; logcat can repeat the same observation.
Exit 0 means this one uncached command-to-Gallery interval is at most 15,000 ms,
1 means over budget, and 2 means unusable evidence (including cached or joined
renders). The checker is local-only. It emits fixed labels and numeric fields,
never log lines, device identity, paths, file names, timestamps or PID.

This is neither device attestation nor a complete acceptance matrix. The look
check covers logged profile and parameter values, not all settings or the
identity of the tapped preset. GPU requested is **not** actual dispatch. Check
the saved file's final pixel size separately; the event log states the engine
dimensions, not the decoded export dimensions. Test both source sizes on the
same phone, separately recording the build, effects, output format, phone
temperature and whether this was the first render. Reusing the same photo and
edit can serve a cached file; a hit is not fresh-render timing evidence.

## Check the Ultra HDR file, not just the in-memory map

On a physical Android 14+ test phone with the same matching **release** app
and instrumentation APK pair described above, run this optional check separately
from the 15 s matrix. Finish any open edits first: instrumentation restarts the
target process. It uses a synthetic 256 × 192 scene and a temporary app-cache
JPEG, not a personal image or a Gallery item. It does not install anything.

```bash
APP=/path/to/signed-app.apk
SHA=$(sha256sum "$APP" | cut -d' ' -f1)
adb -s SERIAL shell am instrument -w -r \
  -e ticket177_phase hdr-codec -e ticket177_expect_app_sha256 "$SHA" \
  com.argentroom.app.test/com.argentroom.app.ReleaseCandidateSmokeInstrumentation
```

Look for **both** `HDR_CODEC: PASS` with the matching SHA-256 and
`INSTRUMENTATION_CODE: -1`. ADB returning zero alone is not a pass. The check
requires a non-debuggable standalone app with the exact installed hash. It checks
the gain map in memory, reopens the JPEG after encoding, then checks again after
the production EXIF writer runs. Each check verifies spatial contrast and HDR
metadata, not just the file extension. A failed `before EXIF` check points to
the encode/decode path; a failure only `after EXIF` isolates the metadata step.
Neither a successful host bitmap test nor a descriptor check proves JPEG/R
support on a device. This is not a display calibration, a universal compatibility
test or a performance measurement.

See [Android’s Ultra HDR display guide](https://developer.android.com/media/grow/ultra-hdr/display)
and [Gainmap API](https://developer.android.com/reference/android/graphics/Gainmap).

### Check a saved file

On the same physical Android 14+ phone, choose a small, non-private picture with
bright and dark areas. Outside timed runs, export it twice from the editor, first as
**Ultra HDR (JPEG)** and then as ordinary **JPEG**. Use the same sRGB settings and
leave location off. Confirm both saves finished. Do not substitute a screenshot,
a sharing app’s recompressed attachment, an old cache file or a Gallery thumbnail.

Use an independent Android 14+ test viewer. Select the **two saved originals**
explicitly via the system picker. In a background task with those read grants,
this Kotlin check decodes the provider streams, not the editor’s in-memory preview:

```kotlin
fun carriesMap(resolver: android.content.ContentResolver, uri: android.net.Uri): Boolean {
    val base = requireNotNull(resolver.openInputStream(uri)).use {
        requireNotNull(android.graphics.BitmapFactory.decodeStream(it))
    }
    return try {
        base.hasGainmap() && base.gainmap != null
    } finally {
        base.recycle()
    }
}
check(carriesMap(resolver, ultraHdrUri))
check(!carriesMap(resolver, ordinaryJpegUri))
```

Both assertions must pass. If an original cannot be read or the two controls
cannot be distinguished, record **unverified**, not a pass. If a readable HDR
original has no map, investigate the codec, EXIF rewrite and provider path before
claiming support. A neutral map is valid: this checks presence, not peak brightness.
Record only the build digest, OS, device model and results, never URIs or photos.
The viewer is not part of the release app and this check is not a benchmark.

## Measuring the encoder vs measuring the cache

Two different questions, and using the wrong capture for either produces a number
that looks fine and means nothing.

**The SLO** is a claim about the cache-hit path (#126/#179), so it needs the cache
ON and enough runs to gate: `bash tools/baseline/run_bench.sh <apk> 11 BASE`. The
first run of each cell/format renders and the rest are served, which is the point.

**An encoder measurement** needs every sample to encode:

```bash
SPK_BENCH_BYPASS_CACHE=1 bash tools/baseline/run_bench.sh <apk> 5 "BASE,HEAVY"
```

**A same-process scheduler A/B (#182)** flips the engine's persistent render
worker pool per capture, so alternating captures share one thermal envelope:

```bash
SPK_BENCH_BYPASS_CACHE=1 SPK_BENCH_PARALLEL_POOL=0 SPK_BENCH_OUT=build/ab/off bash tools/baseline/run_bench.sh <apk> 2 BASE
SPK_BENCH_BYPASS_CACHE=1 SPK_BENCH_PARALLEL_POOL=1 SPK_BENCH_OUT=build/ab/on  bash tools/baseline/run_bench.sh <apk> 2 BASE
```

`SPK_BENCH_PARALLEL_POOL` is -1 (engine default, which is the pool), 0 (a
std::thread fork-join per map) or 1 (the pool); `SPK_BENCH_CHUNKS_PER_WORKER`
(default 0 = the engine default of 4) splits each pooled map finer. The instrumentation stream records the mode and the worker count
(`TICKET182_PARALLEL_POOL: ...`). Digests must be identical across modes: the pool
changes only which thread runs a chunk.

**An unpinned stress source (#204)**: `SPK_BENCH_SOURCE=<image> SPK_BENCH_CORPUS=<corpus.json>`
runs any image (a 50 MP HEIC from the camera roll, say) through the same export path.
The corpus you pass must carry that file's own `sha256`/`bytes`/`width`/`height` and
`STRESS*` cell ids, so every sample, file name and report line says what it is; the
report is rendered against that corpus and never gated, and its digests are not identity
evidence. Without the override the pinned corpus and its regenerated source are used.
Known limit: the digest step buffers the whole container on the ART heap, so 16-bit
formats above ~25 MP will OOM the test process (measure JPEG_Q95 there).

**The Fast GPU export route (#148)**: `SPK_BENCH_GPU_EXPORT=1` sets the `gpuExport`
bit for every measured export (the Settings toggle is gone since 294d3dc: the GPU route is the
app's default, and this variable only selects the route for the bench) (stream line
`TICKET148_GPU_EXPORT: enabled=...`, `gpu_export` in the capture protocol and per
sample). Its digests are tolerance-bounded Fast GPU output: they must be one per
format across captures (same-device determinism) and they are NOT Strict Exact
identity evidence. The default (0) is the exact CPU control. Both
`SPK_BENCH_FAST_RENDER` and `SPK_BENCH_FAST_NOISE` default to the value of
`SPK_BENCH_GPU_EXPORT`. Override those two explicitly for a route A/B; fast noise
requires a GPU request. Every bypassed capture skips the legacy cache SLO.

Each sample's `memory.art` block (#465) holds the export's ART heap use: `start_used_kb`
(after a forced GC, so the previous sample's digest garbage is gone), `peak_used_kb` (sampled
every 20 ms until the encode ends, before the harness's own digest step) and `gc_delta` (GC
count and time, blocking GCs included). `environment` records `large_heap`, `art_max_kb` and
`memory_class_mb`, so a manifest A/B can be read straight from the two captures.

Each sample's `memory` block also carries `minor_faults_decode` /
`minor_faults_total` (first-touch counting, #178), the `engine_budget` snapshot
(`spk.memory_budget.v1`: limit, total/domain/stage high-water marks since the
budget was configured -- process peaks, not per-sample deltas, #176), and
`decode_breakdown_ms` (`bitmap_decode`, `get_pixels`, `convert`, #198) sits next
to `phases_ms`.

Use at least `gate_runs` runs. Below that the capture is a smoke run, and the
harness applies the protocol idle and the per-sample thermal wait **only when it is
gating** -- so a smoke capture has no cool-down and drifts as the device heats.
Five back-to-back smoke captures measured ~40% slower from the third one onward,
across formats that share no code. The report prints a warning on both a bypassed
capture and a smoke one; heed them.

## Export benchmark and digest gate (#177)

Automated counterpart to the wizard above: one command records the whole evidence bundle
for the pinned corpus against the *exact* installed release candidate, and the host
reporter decides everything statistical.

Pass the APK **that was installed**, not the one Gradle emitted: an unsigned
`app-release-unsigned.apk` is zipaligned and signed before `adb install`, so its bytes —
and its SHA-256 — differ from the installed artifact, and the harness fails closed with
`stale APK: installed <a> != pinned <b>`. That check is doing its job; hand it the signed
file.

```bash
# device attached, release candidate already installed (app + test APK)
bash tools/baseline/run_bench.sh <the signed apk you installed> 11
# smoke (2 runs, reports but is refused as a baseline)
bash tools/baseline/run_bench.sh <app.apk> 2 BASE
# unplugged gate over Wi-Fi adb: run detached on-device and poll, so a dropped
# stream cannot kill an hours-long capture (doze is disabled for the run)
SPK_BENCH_DETACH=1 bash tools/baseline/run_bench.sh <app.apk> 11
# #119 preview latency (640 px slider settle, print vs film-scan route); run AFTER
# run_bench.sh — the bench phase clears the on-device evidence directory
bash tools/baseline/run_preview.sh <app.apk> 15
```

- **Corpus** — `tools/baseline/corpus.json` pins the source bytes, dimensions, preset,
  effects, formats and the container-identity policy per format; the source image itself is
  regenerated byte-for-byte by `tools/baseline/corpus/make_source.py` (`--check` verifies the
  pin), so no multi-megabyte blob lives in git.
- **Capture** — `ticket177_phase=bench` drives the shipping export path (decode → engine →
  grade → encoder → MediaStore publication) and writes `spk.bench_capture.v1`: three digests
  per run (engine samples, decoded samples + normalized metadata, complete container), phase
  times, peak PSS, thermal/battery/cpuset, device and APK fingerprints, and the cold/warm
  state. It refuses to run against an APK whose SHA-256 is not the one passed in, and against
  a debuggable build.
- **Report** — `tools/baseline/bench_report.py` computes p50/p95 and a 95% confidence
  interval, checks C0/C3 (and C4 where the corpus gates it), reconciles phases against the
  total, and under `--gate` also enforces the Tier A device, the unplugged/thermal/battery
  protocol and the SLO. A capture marked `smoke` is **refused** as a baseline.
- **CI** — the [`source` job](../../.github/workflows/ci.yml) runs the corpus check, the reporter tests and a
  device-free gate over the committed fixture capture. The device leg is explicit: without a
  device `run_bench.sh` exits 2 rather than reporting nothing.

The contract these gates enforce is
[the export identity and timing contract](../../docs/BIT_IDENTICAL_EXPORT_ROADMAP.md#the-approved-export-contract-issue-126).
Canonical owner-device numbers stay with
[#119](https://github.com/thetechgeekko/Spektrafilm-android/issues/119); this harness only
produces the evidence they are read from.
