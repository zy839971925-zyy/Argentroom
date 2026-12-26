# Argentroom / darkroom refinement development notes

This development line is based on main
`fca8a86f9ee648bc48c3f09e494e953792422b40` (v1.4.3 / 42), prepared
for v1.4.4 / 43. Existing released APKs, the original signing identity,
and film/paper assets remain unchanged.

**中文摘要：** 本开发分支重做 Material 3 图库底栏和文件导入动线，
增加显影测光选项、简洁模式黑色色阶和显式深暗部恢复，
实现快门时显影/导出设置快照、原片分享隐私确认，改进 CPU 并发、
GPU 大缓冲区回收及后台预渲染热状态管理。现有胶片、原片、旧配方和
正式签名保持原样。Linux 主机、Android 编译与真实手机的性能/画质是
独立验收层，不能互相替代。


## What changes for photographers

- **Light table:** a compact floating Material 3 dock above the photos, with
  Gallery / Albums / Folder as three labelled destinations and a distinct
  camera action in the same shell. The grid reserves the dock's *measured*
  footprint at its scroll end, without doubling the navigation-bar inset.
  The solid, elevated surface keeps labels readable against light and dark
  photos; it is not a separate glass-rendering mode or full-width fixed bar.
  Import lives in the app bar, with the same photo/file/batch/folder tray.
  The selected indicator moves with the existing single-owner tab gesture;
  independent keyboard and accessibility actions remain. Large type may scroll
  long labels and reduced motion snaps the indicator. The camera remains an
  action, never a fourth selected destination. Search now has more width,
  with slideshow in the labelled view/sort menu.
- **Camera:** develop metering is explicitly distinguished from live hardware
  exposure. Balanced and Protect shadows are available in addition to the
  existing methods; Center weighted remains the default. The camera's
  hardware compensation and film compensation are still independent, and
  disabling film AE does not disable film rendering. In a scene that looks
  too dark after development, compare Center weighted, Balanced and Off at
  zero compensation before changing the stock. This is a control, not an
  automatic camera calibration or a promise to match the system camera's JPEG.
- **Deep shadows:** existing Shadows is the regional camera-tone control; its
  gain falls away toward the black endpoint. Simple editing now also exposes
  Blacks, plus an explicit scene-linear shadow-only latitude start where
  compatible with the user's existing latitude settings. The start disables
  the *latent default* highlight compression so the explicit shadow action
  does not also change highlights. Existing active and custom latitude
  settings are not overwritten. This uses the existing stored shadow-room
  and maximum-lift model, not a replacement tone curve. No recorded detail
  can be invented from truly clipped black pixels.
- **Shutter continuity:** new journal version 4 stores an immutable snapshot of
  default film/paper preferences, scanner colour intent and output colour
  space, JPEG quality, frame, Fast/Exact and noise, and GPS preference.
  The same shutter's RAW and JPEG fallback use the same choice; older v2/v3
  records still open. A malformed new snapshot is not public-publishable,
  so the existing recovery code salvages staged original files privately.
  A location authorization may be tightened by the live setting, never
  loosened past the shutter setting. This snapshots settings, not an archive
  of every prior engine binary or film-profile revision.
- **Original sharing:** the Library's original-file share uses unchanged
  file URIs, not the filtered render pipeline. An explicit disclosure tells
  the photographer embedded metadata (including location) may be present;
  cancellation and an Export instead action are available. The normal
  export's privacy option remains unchanged. The app never pretends that an
  unchanged RAW/HEIC original has been sanitized.

## Native memory, performance and energy

The renderer still uses one shared implementation for Snapdragon, Dimensity
and other ARM64 devices. Use actual capabilities, not device-brand guesses.

1. On Linux/Android, the parallel worker budget respects the render owner's
   current CPU affinity mask; the physical pool retains its original capacity
   for later foreground work. Explicit benchmark overrides retain precedence.
   No CPU clocks are forced, and the disabled big-core pin experiment is not
   enabled. A refused priority transition is attempted once per worker and
   policy transition rather than on every grain/filter chunk.
2. Normal GPU retirement releases **all tracked staging, image, work and
   table buffers** after the synchronous GPU work has retired. Compiled
   pipelines and layouts can stay warm. All descriptor contents and static
   table keys are rebuilt when needed. A live resident frame refuses trim.
   Budget failure, explicit OOM recovery or a failed pool reset retain the
   previous full teardown. No memory ceiling is raised and no image is
   silently resized.
3. The speculative pre-render retains the existing memory, battery and
   visibility gates. Thermal forecast queries share a ten-second cache rather
   than forgetting a usable forecast during the three-second memory
   recheck. Current thermal status and memory remain live observations.
   The device is checked again after a provider's full-source hash.

### Reproduce actual local evidence

- `bash tools/ci/source_checks.sh`: 284 portable tests passed, with source,
  asset, profile, dependency, documentation and release identity checks.
- Linux x86-64 GCC O2 + Mesa 25.0.7 lavapipe with Khronos Validation Layer
  1.4.309: pointwise, GPU host, halation, grain, FFT and filming-stage
  contracts passed; validation loaded, no VUID or synchronization errors.
  Both GPU memory domains returned to zero after normal trim. The pointwise
  chain's next render reallocated buffers and uploaded tables, compiled **zero
  pipelines** (initial render: three), and output matched byte for byte.
  The full preview/export route matched before/after trim, and attempted trim
  was refused while a resident frame remained live.
- A separate full host object build with the shipping flags
  -O3 -ffast-math -fno-finite-math-only passed the pointwise and filming-stage
  gates with the same Vulkan validation checks. GCC emitted a warning in the
  existing repeated-vector test loop; the tests completed and no Vulkan
  validation diagnostics were emitted.
- Native `test_parallel`: real affinity narrowed to one CPU, automatic count
  became one and explicit override three was respected; worker-count, grain,
  optical and persistent-pool invariance all passed with zero pixel delta.

These are *host* tests and operation counts. They are not physical Adreno or
Mali latency, energy, or a 6K/<15 s device acceptance result. Android
compilation, Compose journey tests and physical-device validation must be
reported against their exact later commit/evidence, not inferred from these
host passes.

### Next physical-device matrix

Use the existing `tools/baseline/run_render15.py` as the unchanged cool-device
acceptance check. Extend it with a separately labelled repeated-export
experiment (4,080×3,060 and 6,000×4,000; default and 800T; fixed final
dimensions, settings, source and installed APK hash; 15–20 consecutive
exports without forced cooldown, reporting every attempt). Record actual
executed Vulkan/CPU stage, task-to-Gallery time including preparation,
memory high-water/release, thermal state, and whole-device energy only if
supported by instrument. Match screen brightness, refresh rate, battery
state and idle baseline; use repeat measurements rather than an unverified
single number. Do not lower Exact precision or alter photo output to meet a
timer.

- [Android Dynamic Performance Framework](https://developer.android.com/games/optimize/adpf)
- [Android Thermal API](https://developer.android.com/games/optimize/adpf/thermal)
- [Qualcomm Snapdragon Profiler / shader and memory analysis](https://www.qualcomm.com/developer/software/snapdragon-profiler)
- [Arm Mali Offline Compiler](https://developer.arm.com/Tools%20and%20Software/Mali%20Offline%20Compiler)
- [Vulkan memory budget](https://docs.vulkan.org/refpages/latest/refpages/source/VK_EXT_memory_budget.html)
- [Perfetto power counters](https://perfetto.dev/docs/data-sources/battery-counters)

Keep unverified candidates (GPU-only 800T headroom, vendor workgroup
variants, dynamic Vulkan memory extension budget, ADPF performance hints,
NPU or reduced-precision render planes) experimental or research-only. In
particular, the current host CPU node that returns high-light headroom to a
resident film plane must preserve the full-frame maxima, global band phase
and feathered signed halo; simply reducing precision or moving it to a
different approximation is not acceptable.

## Colour and upstream boundary

Checked the actual upstream Git refs on 2026-12-26:

- `andreavolpato/spektrafilm` main:
  [3bb2c2d2801ff68b92019cf1dbcbb133d60832bc](https://github.com/andreavolpato/spektrafilm/commit/3bb2c2d2801ff68b92019cf1dbcbb133d60832bc) —
  unchanged relative to the locally reviewed pin.
- dev `6cd00c8d4f30b5b550f50f4bbd3753c9f2a48507`, experimental
  `28bf883e1672e884307edc75852549376e13644e`: track-only refs, not
  an accepted new production oracle.

See [upstream parity](UPSTREAM_PARITY.md), [Film Lab](FILM_LAB.md) and
[per-stock audit](FILM_RELEASE_AUDIT_140.md) for the independent distinction
between algorithms, asset provenance, Fast/Exact consistency and actual
film measurements. The full release ledger already covers 125 capture
stocks and 13 print materials; a stock being numerically close to the
oracle does not prove a photograph matches physical film. No stock colour,
grain fit, C-41 kinetics, paper profile, CineStill 800T or community
LC Standard look was changed merely because a newer or more attractive
formula is possible. The 800T profile is derived from Vision3 500T, not
independent spectral data. A model can be improved with licensed public
spectral and characteristic-curve measurements and held-out reflectance
sets, but cannot be labelled physically certified without sufficient
independent evidence. Retain Classic, existing recipes and calibrated
defaults; test any new model as a separate, reversible Film Lab proposal.

## Visual research principles

Native Compose implementation only; no React runtime or imported component
code. The six surveyed UI-resource families are movement references, not
a request to port web effects or resurrect Liquid Glass:

- [React Bits](https://reactbits.dev/) — expressive but bounded text/state transitions.
- [Aceternity UI](https://ui.aceternity.com/) — visually clear hierarchy.
- [Motion Primitives](https://motion-primitives.com/) — moving active
  indicators and native layout continuity.
- [Cult UI](https://cult-ui.com/) — concise touch-first microinteraction.
- [Animate UI](https://animate-ui.com/) — modal disclosure and controlled state motion.
- [Libraries.dev](https://libraries.dev/) — curated discovery rather than an
  implementation dependency.

Apple's [tab bar guidance](https://developer.apple.com/design/human-interface-guidelines/tab-bars)
and [WWDC25 tab views](https://developer.apple.com/videos/play/wwdc2025/323/)
inform the floating, persistent, content-first placement, readable restrained
icons, and separation between destinations and actions. We intentionally retain
Material 3's opaque colour roles and accessible hit areas, not iOS optical
effects or its scroll-to-minimize behavior. The dock uses a single moving
shape/ink transition, not animated thumbnails, global shaders, screenshots
or continuously running shimmer.
At 120 Hz a frame has only about 8.33 ms; verify on a real phone rather than
assuming native Compose code attains that rate. The new Android host
regression cases cover compact navigation, target separation, tabs,
shutter snapshot, malformed recovery and thermal cadence; compilation and
successful execution are separate from authoring a test.

## Update channel and motion follow-up

- The marked official GitHub distribution checks in the background once per
  cold controller lifetime, rather than once per day or on every resume.
  Explicit prior opt-out is retained; auto-download is still opt-in and
  constrained to a validated unmetered network. Offline and Play channels do
  not gain permissions. A current release can be opened to read notes.
- The primary official REST response reports the release body and asset SHA.
  The inspected v1.4.3 JSON contains both Chinese and English notes, one APK
  (47,713,343 bytes) and SHA-256
  `876ef898140a230f90fe41ec8a5fe25cf223543234c0024ec38ff1e8259337ae`.
  Current GitHub Atom output contains matching rendered Chinese/English body;
  its official expanded-assets fragment repeats the same SHA in that APK's
  row. The bounded fallback uses only the canonical stable tag, exact matching
  body and digest, and a confirmed exact HTTPS asset length. It never trusts
  a third-party mirror or executes HTML. The notes cache cannot choose another
  version or download. A validated private APK is rehashed and reverified
  before user-confirmed Android installation. On the development host, an
  actual canonical APK HEAD returned 302 to the allowlisted GitHub asset host,
  then 200 with the same exact 47,713,343-byte length; the website latest route
  also experienced a timeout. Reachability without VPN is not guaranteed on
  networks that restrict GitHub.
- The updater/parser/controller/download-policy/signature-fact unit suite was
  compiled with Kotlin 2.4.21 and executed on the Linux JVM: 43 tests passed.
  The test harness stubs only unused Android-context boundaries and the
  controller fake backend; this is not an Android package manager or install test.
- The floating home dock is preserved. Reuse the native state/gesture owners:
  shared MD3 buttons and row feedback, responsive photo grid/menu actions,
  spring shutter return, value-pill contact and a pressure-responsive track,
  transitions for discrete settings/update labels and export success/control
  states, a one-shot update notice entrance. Live slider values and percent
  counters are not artificially delayed or used to animate every text update;
  export progress comes from genuine worker events. Reduced motion disables
  spatial movement in the new controls. No web runtime, full-scene sampling,
  perpetual idle animation or new camera/renderer IO dependency.
- README adds four owner-provided REDMI K80 Ultra photographs captured in
  Argentroom. Public WebP copies preserve composition and apparent colour,
  with 1440px maximum dimension and no inherited personal metadata.

## Camera output preset

The camera's new film-edge button opens a draft-only configuration; the
finder stays live and no render or sensor rebind runs while adjusting it.
Apply persists the camera's independent settings, or restore the existing
app export defaults. The native ten-format rebate library is used (not a
fake filter overlay or sensor-ratio switch). Border fog, leaks, halation
strength and 800T headroom are real existing renderer controls. Native
date/data/both modes respect the supported gate geometry; wide panoramic
rebates lack the native date back, while no rebate can use the existing
white EXIF proof footer and independent in-frame date. Metadata is read
from the real same-shot source; missing fields are not invented.

Every admitted shutter uses an immutable, versioned output preset and one
frame seed. The same values survive queued RAW/JPEG fallback and recovery.
The native film edge and halation remain editable in the original recipe;
the per-negative post-render frame default is included in the recipe
payload, kept when switching sources, ignored when pasting a look, and
overridden by an explicit editor frame choice. The old snapshot schema
still decodes, and a malformed new snapshot fails closed to private recovery.
Camera preset persistence, per-shutter differentiation, date-mode support,
recipe round-trip and prior-snapshot compatibility have focused regression
cases; a focused Kotlin JVM harness compiled the actual CameraOutputPreset and CameraShotSettings sources with inert UI state boundaries and passed ten-format two-shutter round trips, field mapping, footer, unsupported wide-date and v1 snapshot checks. The full Android recipe, preference UI and real camera verification are separate.

New photographs and the initial camera roll now select the actual
`fujifilm_velvia_100` profile when no personal preference is set. The
upstream catalogue identifies it as a positive material; its starting
output is direct positive scan. User-chosen defaults, saved camera film,
old confirmed recipes, other stock curves, and the legacy serialized
ParamsState baseline are not rewritten. The old preset decoder still
defaults missing legacy scan flags to the former print behavior.
