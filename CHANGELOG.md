# Changelog

## Argentroom v2.0.7 (versionCode 56)

- Ordinary telephoto RAW no longer fails solely on a contradictory binning flag when the same physical sensor and full Bayer buffer agree. Zoomed CameraX shots can obtain a durable original receipt without weakening the crop proof.
- Matrix/point film metering can wait, cancel or retry against the correct source. An optional shutter setting records the actual development reading; direct updates and GPU diagnostics are easier to find.
- [中文与 English release notes](docs/releases/v2.0.7.md).

## Argentroom v2.0.6 (versionCode 55)

- Preserve partially discoverable optics, accurate readout, active finder ownership and explicit shutter recovery.
- Reclaim owned interrupted render staging and offer an optional native-hosted animated proof table; keep ordinary native proofing.
- [完整中文更新日志](docs/releases/v2.0.6.md).

## Argentroom v2.0.5 (versionCode 54)

- Route zoom requests by actual lens reach; keep options available when optional camera metadata is unreadable, and ask before substituting JPEG.
- Check the primary RAW stream and same-shutter crop evidence; preserve uncropped DNGs on uncertainty, including after interruption.
- Improve editor metering and film/paper proofing, settings persistence, cache budgets and source organization. [完整中文更新日志](docs/releases/v2.0.5.md).

## Argentroom v2.0.4 (versionCode 53)

- Improve automatic lens selection, native same-sensor camera recovery and crop-resolution guidance for supported higher-resolution RAW choices. Preserve full originals and correct the editor's repeated capture crop in the detail loupe.
- Separate finder controls from shot settings, eliminate unintended camera borders/metadata when film edges are disabled, and share a searchable film-favorites shelf across the camera and editor.
- Make settings searchable by their actual controls. Refine anchored native menus, reduced-motion behavior, large text layouts, diagnostics and update progress.
- Preserve the actual decoded eciRGB v2 SDR gamut on ordinary supported JPEG input without changing RAW or HDR routes; clarify the effective 800T headroom control and offer an explicit restoration of a disabled halo radius.
- Improve mirror freshness checks and verified HTTPS package download fallback. Prevent unconfirmed older release metadata from authorizing cached APK installation during checks or after restart. Reuse private package bytes only after renewed, exact asset verification.
- Generate the historical small-preview regression input deterministically instead of storing the large binary fixture; the existing pixel oracle is unchanged. Android ARM64 stable; physical lens and maximum-RAW compatibility remain hardware-dependent. [完整中文更新日志](docs/releases/v2.0.4.md).

## Argentroom v2.0.3 (versionCode 52)

- Improve ordinary Camera2 RAW geometry compatibility and physical-lens negotiation, with explicit evidence and no automatic JPEG masquerade, plus smoother zoom and safer optical/focus handoff.
- Improve system camera relaunch and explicit DNG import, maximum-RAW validation, verified private metadata copy efficiency, and opt-in night RAW fusion/black calibration.
- Add an opt-in, one-shot local diagnostic for the top edges of exported standard JPEG/8-bit PNG, without changing ordinary exports. Reported device-specific issues still require real hardware verification.
- Android ARM64 stable. [完整中文更新日志](docs/releases/v2.0.3.md).

## Argentroom v2.0.2 (versionCode 51)

- Optional live film finder, physical lens/capture reporting, experimental per-shot RAW calibration, recoverable night originals and print comparison; improved JPEG, optical printing, gallery and export motion.
- [完整中文更新日志](docs/releases/v2.0.2.md).


## Argentroom V2.0 compatibility reissue — v2.0.1 (versionCode 50)

- Ordinary capture is no longer blocked by optional physical-lens proof or experimental session admission. Preserve credible RAW and explicitly identify real same-shot JPEG fallback. Keep strict experimental RAW opt-in, and separate output size from actual sensor readout.
- Restore private ordinary shutter/archived-file compatibility without relaxing no-overwrite source identity.
- Direct verified download, optional release notes and one stable update progress panel.
- Includes all V2.0 changes below. [完整中文更新日志](docs/releases/v2.0.1.md).

## Argentroom v2.0.0 (versionCode 49; withdrawn)

- Rework truthful physical RAW capture, shutter identity, durable originals, same-shot direct editing and comparison. Experimental native/raw burst remains explicitly opt-in.
- Portable source-and-recipe projects and verified batch restore; private original archive filtering and continuity.
- Matrix/point development metering, original gray reference, input color and supported JPEG gainmap handling; preserve physical film data and ordinary source defaults.
- Contributor motion refinements, localized safety controls, device-limited Vulkan and thread scheduling, and lossless row-based uncompressed TIFF16/32f.
- Android ARM64 official package; native Apple and OpenHarmony previews retain their separate build/signing limits.
- [Release notes / 中文说明](docs/releases/v2.0.0.md).

## Argentroom v1.4.9 (versionCode 48)

- Restore genuine DNG selection when Android writes focal metadata in the primary TIFF directory. Keep actual contradictory framing checks; never publish a JPEG on an explicitly requested RAW shutter.
- Highest output attempts a compatible public native maximum RAW readout and reports actual ordinary RAW dimensions when unavailable. Durable high-resolution shutter recovery and truthful capture receipts.
- Portable original + non-destructive recipe packages, individually or in batches, with verified backups and non-overwriting restore; source-safe look synchronization.
- Sharper deep-crop original comparison, real archived-original contacts, source-domain gray-point white balance, and optional exact-area RAW preview.
- Exact ARM64 JPEG orientation ingress optimization; targeted LibRaw ordinary Olympus / Canon CR3 corrections.
- [Release notes / 中文说明](docs/releases/v1.4.9.md).

## Argentroom v1.4.8 (versionCode 47)

- Durable camera-original and print transactions; verified recovery and independent print recipes.
- System camera-print viewer and a directly discoverable original archive with verified file copies.
- Shutter-time RAW white-balance controls and optional, reversible indoor DNG dual-illuminant input calibration; JPEG, historical recipes and film data are unchanged.
- Device-gated experimental regular-Bayer maximum-resolution RAW remosaic support, with exact same-frame metadata and source checks. Normal capture remains the default.
- [Release notes / 中文说明](docs/releases/v1.4.8.md).

## Argentroom v1.4.7 (versionCode 46)

- Reusable camera output recipes, upright composition-preserving film rebates, sharper capture/reopened RAW proofs, verified optical RAW framing and camera JPEG base/HDR choices.
- Local film search in the camera; retire the optional AI skin model and runtime, retaining physical film rendering and legacy recipe data.
- Read-only saved-version receipts and source-key safety; explicit replacement confirmation.
- Lower large-folder aspect publication/layout work and indexed, preference-aware drag selection; persistent hold-to-original through render replacement.
- Stable-default/Beta-opt-in GitHub update discovery, ARM64 defaults and shared film metadata.
- Lossless compact spectral tables; remove an entire native output copy and share immutable, budgeted film/print-density preview buffers. Unique fresh prerender results may transfer directly to export under conservative memory admission.
- [Development notes / 中文说明](docs/releases/v1.4.7.md).

## Argentroom v1.4.6 (versionCode 45)

- Unified Edge in Simple/Pro; honest format-specific framing, named resets and restored cursor.
- Refined native controls and measured camera status; byte-identical single-plane Fast optimization.
- [Release notes / 中文说明](docs/releases/v1.4.6.md).

## Argentroom v1.4.5 (versionCode 44)

- Refined floating frosted gallery and editor docks; immersive window behavior only on the camera route.
- Physical-camera selection and conservative scene-linear RAW zoom crop, editable original retention, explicit real-pixel camera print ceilings.
- Profile-aware software fallback for compatible wide-gamut imported photos; low-resolution film-mark coverage; actual updater transfer speed.
- Includes the source changes of the withdrawn v1.4.4. Independent Camera2 maximum-sensor-mode capture and on-phone validation are still open. See [release notes](docs/releases/v1.4.5.md) and [camera handoff](https://github.com/zy839971925-zyy/Argentroom/blob/e676cb017f88639a4e84a575ba26bddfecd799b3/docs/PRODUCT_145_CAMERA_HANDOFF.md).

## Argentroom v1.4.4 (versionCode 43)

- Start fresh photos and the camera with Fujifilm Velvia 100 direct positive scan when no personal film is set; preserve old recipes/preferences.
- Rework the Library's compact floating MD3 navigation, import and browsing hierarchy; unify native interaction and motion for editor, camera, settings and export state changes.
- Add reusable independent camera output presets with native film edges, leak/fog/halo, actual date/data print options, and per-negative frame continuity.
- Add optional develop metering and explicit shadow-only scene latitude; snapshot shutter-time recipe/export settings, preserve staged originals, and disclose metadata on original sharing.
- Default to one asynchronous official-GitHub check per cold start, preserve opt-out, support current/versioned release notes and bounded official metadata fallbacks; keep signed, same-package user-confirmed ARM64 updates.
- Respect CPU affinity, retain compiled Vulkan pipelines across idle buffer retirement, and refine speculative thermal/headroom checks. Existing film assets and recipes remain unchanged.
- [Release notes / 中文说明](docs/releases/v1.4.4.md) · [Implementation and evidence](https://github.com/zy839971925-zyy/Argentroom/blob/e451baf7e88228addf429b8f8475431132105d35/docs/ULTRA_PRODUCT_REFINEMENT.md)

## Argentroom v1.4.3 (versionCode 42)

- Added Quick JPEG, camera preview tools and separate sensor compensation; refined capture recovery, RAW metering guard and Ultra HDR/fast filter paths.
- [Release notes / 中文说明](docs/releases/v1.4.3.md)

## Argentroom v1.4.2 (versionCode 41)

- **Camera original retention & continuous zoom**:
  - Decoupled develop eligibility from retention (`RETAIN_RAW_ONLY` when JPEG fails/times out with a saved DNG; `retainBackupDng` on RAW decode fallback; crash recovery salvages orphan valid files privately).
  - Extracted `SpCameraSessionPolicy`, preserved zoom ratio across RAW/JPEG format rebinds, and logged bound preview/capture sizes plus saved JPEG dimensions and EXIF orientation for 2× diagnosis.
  - Made the `log2` zoom dial truly continuous (haptic-only detents), prevented rotation animations from interrupting drags, kept shortcut labels honest with a floating live readout pill, added `≈1×` formatting, added `ZoomCommandTracker` timeout invalidation & 1+1 pinch IPC coalescing, and gated shutter release during pinch.
  - Added on-demand sharp lightbox preview decoding (up to 1440 px) after the instant 384 px frame.
  - Fixed initial null `zoomState` blocking 1× RAW confirmation, hid the floating zoom readout when the film strip is open, and smoothed RAW/JPG badge, countdown (`tnum`), and level bar transitions.
- **Selectable startup screen (Gallery / Camera)**:
  - Added `StartScreen` (`LIBRARY` / `CAMERA`) persisted in DataStore, configurable during first-time onboarding (`WelcomeFlow`) and in Settings → Appearance (hidden on camera-less devices; incoming shares/VIEWs and launcher shortcuts keep priority).
- **Export mask layout, UI motion & 120 Hz performance**:
  - Rebuilt `ExportMask` with single-pass `ExportPrintLayout` (Photo → Stage → Progress → Cancel) and stable stage height.
  - Moved develop tray bitmap copy and AGSL `RuntimeShader` compilation off the main thread (`rememberDevelopTray`), switched `ExportProgressPill` to zero-allocation `drawWithCache` with an optical beam front and spring rolling digits.
  - Added `LocalSpReduceMotion`-aware animations to `CameraStatus`, `FlashButton`, `CameraTimerButton`, `LibraryDayHeader` (fixed height), and `ValuePill` (with `tnum` tabular numerals).
- **Qualcomm & MediaTek optimizations**:
  - Enforced per-job `max_concurrent` concurrency cap in `kernels/parallel.{h,cpp}` while keeping 4-chunk dynamic load balancing.
  - Tuned default big-core threshold to `0.72` with EAS `cpu_capacity` fallback and all-big-core flagship detection in `AdaptivePreview`.
  - Added shared `VkPipelineCache`, preferred dedicated async compute queues, and defaulted FFT `radix16` off on ARM Mali/Immortalis (`0x13B5`).
- **Ultra HDR input gainmap reconstruction (API 34+)**:
  - Added `UltraHdrInput.kt` to reconstruct scene-linear ProPhoto RGB from Android `Gainmap` inputs during import and preserve gainmaps on downscale.
- [Release notes / 中文说明](docs/releases/v1.4.2.md)

## Argentroom v1.4.1 (versionCode 40)

- **Menu expansion stutter & overall performance**:
  - Replaced CPU SDF ray-marching and 72-vertex arbitrary polygon clipping in `MenuDrop.kt` with hardware-accelerated rounded-rect morphing and removed per-frame 10-level `BlurEffect` FBO churn in `menuInk`.
  - Removed `IntrinsicSize.Max` double-measure and wired GPU-only `graphicsLayer` popup scale/alpha reveal in `StudioDropdown.kt` (awaiting initial popup layout before starting the spring).
  - Eliminated Frame-2 full recomposition of menu rows and 18 `composed {}` / `MutableInteractionSource` allocations in `SpOverlay.kt` & `SpMorph.kt`.
  - Fast-pathed resting toolbars (`LiquidFusion.kt`), skipped unused `Animatable`/interaction allocation on Material controls (`liquidControl`, `spPressable`), and memoized date formatting & cell bitmaps/shapes in `LibraryGrid.kt`.
- **Material Design default**:
  - Hidden the Liquid Glass and Reduce Transparency options in `SettingsScreen.kt` and defaulted `StudioStyle`, `SettingsUiState`, `StudioChrome`, and `SpektraTheme` to Material Design with the refined palette.
- **First Light onboarding sample (Fujifilm Velvia 50)**:
  - Replaced the night street 800T sample pair with a daylight alpine lake photograph paired with an authentic native `spektrafilm` **Fujifilm Velvia 50** direct E-6 slide render (`guide_harbour.webp`, `guide_harbour_800t.webp`), updating UI labels, frame proof caption, and all 8 localized string sets.
- **GitHub update check reliability**:
  - Increased connect/read timeouts to 12 s, added `Cache-Control: no-cache` & `X-GitHub-Api-Version: 2022-11-28`, added one transient retry, and added a strict same-host/same-repo `/releases/latest` web redirect fallback (`evaluateLatestRedirect`) for unauthenticated API rate limits (403/429).
  - Allowed explicit manual checks in `UpdateController.kt` to cancel a stuck background auto-check instead of silently dropping the tap.
- [Release notes / 中文说明](docs/releases/v1.4.1.md)

## Argentroom v1.4.0 (versionCode 39)

- **Glass capsule state machine & hit-testing overhaul (`GlassCapsuleState.kt`, `SpElasticPages.kt`, `SpGlassDock.kt`, `SpOptionRail.kt`, `SpProcessTabs.kt`).**
  - Fixed the cross-slot bounce defect (tapping Right while Left was selected previously bounced Left because slot scale read `dock.lift() * dock.coverage(index)` while `dock.left()` was still at slot 0, and fixed rails mounted competing pointer recognizers). Per-slot press bounce is now strictly bound to `PageSpring.pressedSlot`, and fixed rails use a single-owner `dockInput` recognizer with keyboard/TalkBack semantics.
  - Removed `selected` from `pointerInput` keys so rapid clicks and mid-flight switches never cancel active gesture coroutines.
  - Fixed hold/drag jitter by replacing the V-shaped `abs(p.x - start.x)` grip cusp with monotonic C1 travel decay (`monotonicGripFactor`), anchoring drag start to the actually painted lens position, deadzoning stationary micro-jitter (`smoothVelocityStrain`), keeping persistent `Animatable`s across releases, and increasing `DockDragOptics` pull/scale/lift precision.
- **Glare-free continuous background refraction (`StudioDockBackdrop.kt`, `StudioDockOpticsPolicy.kt`, `ControlLens.kt`, `SpEditorChrome.kt`).**
  - Removed bright white specular edge highlights and rim strokes on hold across both AGSL shaders and vector fallbacks.
  - Upgraded `STUDIO_DOCK_OPTICS` to a two-surface physical optical shader with 12 dp overscan, micro-diffused frosted outer body, and a moving convex dome lens with continuous Snell-like normal refraction, subtle magnification, and delicate shoulder dispersion.
  - Wrapped the compact phone editor canvas in `StudioDockStack` so `SpProcessTabs` refracts the live editor backdrop when Optical Glass is active.
- **Codex-style export text shimmer restored (`ExportStageUi.kt`, `SpExportStatus.kt`, `SpEditorChrome.kt`, `Theme.kt`).**
  - Fixed the invisible `SrcAtop` sweep (previously `#FFF6DA` over `0.77` alpha `#F2E6DF`) by rendering glyphs at full alpha into an offscreen mask and compositing an angled 18° 9-stop Gaussian highlight band via `BlendMode.SrcIn`, driven by a `withFrameNanos` clock synced solely to the active export `runId` (continuous across stage transitions, stops on cancel or Reduce Motion, zero per-frame allocations).
- **UI & darkroom refinement (`StudioStyle.kt`, `StudioChrome.kt`, `Theme.kt`, `GlassPalette.kt`, `SettingsScreen.kt`, `LibraryFolderAndAlbums.kt`, `LibrarySources.kt`, `EditorSidePanels.kt`).**
  - Restored selectable Optical Glass / Material 3 and Reduce transparency toggle in Settings (reusing existing localized strings), refined neutral darkroom tones (`#101113` canvas, `#F5A64B` tungsten amber), calmed glass hairlines, softened the Library bottom vignette so thumbnails refract naturally, and demoted the darkroom Cancel button so the developing print and stage shimmer lead visual focus.
- **Measured performance optimizations (`LutGpuPreview.kt`, `ExportDevelopTray.kt`, `MenuDrop.kt`).**
  - Replaced per-line `Regex("\\s+")` splitting in `CubeLut.parse` with a zero-allocation ASCII float scanner: measured on Termux ARM64 JVM at **34.91 ms → 8.75 ms (3.99× faster, bit-identical output)** for a 33³ `.cube` LUT; cached GL uniform locations, reused persistent direct `FloatBuffer`, and switched matching-size uploads to `glTexSubImage2D`/`glTexSubImage3D`.
  - Removed `ExportWorkRuntime.progress.collectAsStateWithLifecycle()` from `DevelopTrayImage` composition (now sampled inside `LaunchedEffect` at tray cadence — zero recompositions per progress tick).
  - Reduced `MenuDrop` SDF contour ray-marching from `144×13` (1,872 evals/frame) to `72×9` (648 evals/frame, **2.89× fewer SDF evaluations**).
- [Release notes / 中文说明](docs/releases/v1.4.0.md)

## Argentroom v1.3.10 (versionCode 34)

- Fixed a silent Save tap after editing a gallery photo and restored immediate access to export options.
- Select Fast or Exact in the reorganized export sheet; the stage label follows real worker events alongside the unchanged numeric progress.
- Add flat film label art, sourced film notes, and white shooting-data paper. Preserve the original 34 cards and legacy LC recipes.
- Add continuous 800T headroom adjustment from 0 to 8 EV; keep the 4 EV default and the existing film profiles.
- Make Highlights and Shadows adjustments easier to see and prevent stale display LUTs from covering edited previews.
- Enable opt-in checked updates in the official GitHub APK; Android always confirms installation. Keep editing offline and support in-place upgrade from 1.3.9.
- [Release notes / 中文说明](docs/releases/v1.3.10.md)

## Argentroom v1.3.9 (versionCode 33)

- Develop camera captures from the retained original; restore its editable recipe when reopening, and distinguish a verified print from a new image. Inspect saved JPEG pixels rather than enlarging a small thumbnail.
- Fill missing film artwork, separate the community Leica-style preset, and refine motion, haptics, crop, history and metering controls.
- Correct a bounded 800T highlight-edge discontinuity without a global hue change. Very thin high-contrast lines remain a limitation.
- Ship ARM64 only, preserving package ID, signing lineage and minimum Android 7. Require installation over the verified 1.3.8 APK and run the existing instrumentation on exactly the bytes being released.
- [Release notes / 中文说明](docs/releases/v1.3.9.md)

## Argentroom v1.3.8 (versionCode 32) · release candidate

- Open the editor without a blocking gesture prompt. Simple and Pro share the
  edit, history and rendering path. Hold a navigation capsule and drag
  beyond the switch threshold, or return to the origin to cancel.
- Keep the original 117 presets and 126 material assets. Add eight film and
  four paper profiles, timed processing, traceable Film Lab evidence and
  comparisons that distinguish scan clipping from colour shifts.
- Preserve Classic as a baseline. Compare optional colour paths on the same
  negative; an emulation is not a guarantee of physical colour accuracy.
- Separate sensor exposure from film EV in the camera. Add a cancellable
  timer, folding hood, reversible square framing and a queued-shot contact print.
- Offer an optional 8-bit sRGB community display look from Ying Wang’s
  MIT filmic preset. Disabled by default; not an official Leica profile.
- Reduce the Fast edge discrepancy. Host comparisons are not phone timings.

## Argentroom v1.3.7 (versionCode 31)

- Eligible Fast exports reuse exposure and halation across overlapping bands.
  Keep the CPU path for supported wide bands with expensive GPU transfers.
- Default to Material 3 while preserving explicit choices. Offer wet-print
  development and the original shutter as selectable export animations.
- Expand the film catalogue from 25 to 117 profiles with one preset per film.
  The six original recipes remain available.

## Argentroom v1.3.6 (versionCode 30) · release candidate

- **Release check.** Carries the v1.3.5 candidate unchanged in imaging behavior and defaults.
  Studio chrome colours that were hard-coded in the style picker, press light and rail lens
  now come from `SpektraBrand` / `SpStyle` tokens (or the Material colour scheme), so the
  feature-code colour guard passes without changing any drawn colour value.

## Argentroom v1.3.5 (versionCode 29) · release candidate

- **Controls.** Choose Liquid Glass or Material 3 at setup or later in Settings. Glass refraction
  stays on supported control rails, not the picture. Reduce transparency for solid controls.
- **Access.** Review optional permissions or skip them all. Android 7–9 can retain a camera
  original and recipe in-app without a gallery write. No new manifest permission.
- **Fast export.** Eligible physical-edge renders reuse exposure work and limit repeated scan
  and print work across bands. Fast Noise restarts privately on late device refusal instead of
  mixing samplers. New Fast cache namespace; Exact remains selectable. See the
  [host results and limits](docs/PERF_EDGE_EXPORT.md) before comparing phone performance.

**中文**

- 界面：首启或在设置中切换 Liquid Glass 与 Material 3。局部折射只用于支持的控件，不改变照片。可开启「降低透明度」。
- 权限：可逐项确认或全部跳过。Android 7–9 没有相册写入权限时，可在应用内保留原片与配方。未新增清单权限。
- 导出：部分带片边的 Fast 渲染复用曝光结果，减少分带重复计算。设备中途无法完成 Fast Noise 时，丢弃未发布结果并统一重算。更新 Fast 缓存标识，保留 Exact。

[Release notes / 版本说明](docs/releases/v1.3.5.md)

## Argentroom v1.3.4 (versionCode 28) · release candidate

- **Release check.** Carries the v1.3.3 app changes unchanged, including the restored
  editor tool-cursor preservation. The signed release-candidate smoke now binds the exact
  running export to the pre-launch cursor oracle before Activity recreation, matching the
  ticket #139 Activity path; the v1.3.3 candidate path omitted that binding, so its signed
  smoke stopped at the RUNNING check before the exact run-id comparison could run. The check
  itself is unchanged and still requires the exact run id. No imaging behavior or defaults
  changed.

**中文**

- 发布检查：沿用 v1.3.3 的应用改动不变，包括编辑器工具游标恢复保留。签名候选验收现在会在
  Activity 重建前把确切的运行中导出编号绑定到启动前游标预言机，与 ticket #139 的 Activity
  路径一致；v1.3.3 候选路径缺少这一步，签名验收在运行中检查时停下，未能执行确切编号比对。
  校验本身未放宽，仍要求编号完全一致。没有更改成像行为或默认值。

[Release notes / 版本说明](docs/releases/v1.3.4.md)

## Argentroom v1.3.3 (versionCode 27) · release candidate

- **Editor restore.** Carries the v1.3.2 app changes. A checkpointed Crop/category tool
  selection is now restored as-is: neither the wide layout's crop effect nor the phone
  layout's stage/category sync rewrites it on first composition, so the settle checkpoint
  persists the restored tool cursor instead of its loss. The tool-cursor release check now
  reports the differing fields. No imaging behavior or defaults changed.

**中文**

- 编辑器恢复：沿用 v1.3.2 候选版的应用改动。已保存的裁剪/类别工具选择现在会原样恢复：
  宽窗的裁剪效果和手机布局的阶段/类别同步都不会在首次组合时改写它，定版检查点保存的是
  恢复后的工具游标而不是丢失后的状态；工具游标校验失败时也会报出具体差异字段。
  没有更改成像行为或默认值。

[Release notes / 版本说明](docs/releases/v1.3.3.md)

## Argentroom v1.3.2 (versionCode 26) · release candidate

- **Release checks.** Carries the v1.3.1 app changes unchanged. The signed API 35 smoke test now
  opens the Editor after a Library cold start and waits for the recreated Editor before checking
  the process-owned export handoff. No imaging behavior or defaults changed.

**中文**

- 正式版验收修正：沿用 v1.3.1 候选版的应用改动。签名版 API 35 测试现在会在图库冷启动后
  显式进入编辑器，并等待重建后的编辑器就绪再检查进程级导出交接；没有更改成像行为或默认值。

[Release notes / 版本说明](docs/releases/v1.3.2.md)

## Argentroom v1.3.1 (versionCode 25) · release candidate

- **Film.** Clearer daylight and tungsten feedback and direct scans for slide film.
  Compare 0, 1 and 4 EV of 800T highlight headroom without changing halo strength.
  The 800T profile retains its documented Vision3 base.
- **Library.** Visible thumbnails share in-flight reads and refresh when the source changes.
  Album edit badges use a directory index rather than checking every frame separately.
- **Export.** Fast rendering reduces repeated work, with CPU/GPU fallback checks and a guarded
  sRGB bitmap path. Ultra HDR selects the same highlight percentile with bounded scratch
  storage. Optional sharpening on large images uses a 64 KiB lookup table. JPEG output
  with EXIF skips the checksum of the intermediate file, not the final verification.
  Long exports have clearer feedback and cancellation remains available.
- **Editor.** Opt-in film and paper proofs on your own photo. Compare paired preview details
  at 2× or 4× when space allows. Animations respect reduced-motion settings.
- **Distribution.** Manual unsigned preflight, protected signing and separate publication.
  The planned stable APK adds x86_64 to arm64-v8a so an emulator can verify the exact artifact.
  The test-only ARM64 build remains separate.
- **Measurement.** [Fresh phone renders](docs/RELEASE_CHECKLIST.md#measure-a-phone) and actual
  editor-to-gallery latency are distinct. No desktop timing is a promise about an Android phone.

**中文**

- 日光与钨丝灯平衡增加状态提示，正片直扫更明确。800T 可单独比较 0、1、4 EV 高光余量。
- 图库合并重复的缩略图读取，按来源变化刷新。相册通过目录索引标识已有编辑的照片。
- 快速渲染减少重复计算；对符合条件的 sRGB 位图启用原生转换，保留原有回退路线。
- 手机选片可用自己的照片试胶片和相纸；原图对比支持 2 倍、4 倍并排查看预览细节。
- 减少 Ultra HDR 亮部统计的临时内存占用，并优化可选锐化和带元数据的 JPEG 导出。
- 正式候选改为双 64 位架构，先预检，再经授权签名和发布。测试构建不能当作正式版。
- 手机速度需按无缓存、全分辨率、含编码和写入的流程实测，主机数据不代表手机达标。

[Candidate notes / 候选版说明](docs/releases/v1.3.1.md)

## Argentroom v1.2.0 (versionCode 23) · Fast render route

- **New default: Fast render route.** Previews and exports now run the engine's Fast route
  (`spk_params.fast_render`): the print exposure, print development and scanner integral are fused
  into one 65³ lookup table; halation, in-emulsion scatter and DIR-coupler diffusion blur in 32-bit
  float on a downsampled pyramid; grain draws a moment-matched (same mean and variance) noise per
  channel; the scanner tail runs in 32-bit float. Measured on a host CPU (2 cores, not a phone), a
  12 MP export went from 18.0 s to 2.06 s (≈ 8.7×). Colour difference against the Exact route with
  grain off: CIEDE2000 mean 0.007 / p99 0.055 (Portra 400), mean 0.050 / p99 0.76 (CineStill 800T,
  in halation halos). With grain on, the grain pattern is a different realisation with the same
  strength (noise std ratio 1.00 ± 0.001). See `docs/history/PERF_R6_REPORT.md`.
- **Settings → Export → "Exact export".** Off by default — **for existing users too**: the setting is
  new in 1.2.0, so every install starts on the Fast route. Turning it on makes exports (and the idle
  export pre-render) byte-identical to v1.1.0 again, at the old speed. The editor preview always
  uses the Fast route.
- **Caches:** the render route is part of the engine parameters, so the export cache and the
  render-payload cache never serve a Fast output for an Exact export or the reverse.
- **Engine:** the host A/B knobs `SPK_FAST_LUT_N` / `SPK_FAST_GRAIN_THR` are compiled only into
  host bench builds (`-DSPK_FAST_AB_KNOBS=1`); app builds use fixed values. New host gate
  `test_fast_route`. Exact-route output is unchanged (byte-identical to v1.1.0 on the host bench).
- No film/look parameter defaults changed. GPU (Vulkan) and on-device speedups are not measured yet.

**中文：**
- **新默认：快速渲染路线。** 预览和导出默认使用引擎的快速路线：印放曝光、显影和扫描积分合并为一张 65³ 查找表；
  光晕、乳剂内散射和 DIR 耦合扩散改为 32 位浮点金字塔模糊；颗粒按相同均值与方差生成；扫描尾段为 32 位浮点。
  在主机 CPU（2 核，非手机）上实测 12 MP 导出由 18.0 秒降到 2.06 秒（约 8.7 倍）。关闭颗粒时与精确路线的色差
  CIEDE2000：Portra 400 平均 0.007 / p99 0.055；CineStill 800T 平均 0.050 / p99 0.76（集中在光晕边缘）。
  开启颗粒时颗粒图样不同，但强度相同（噪声标准差比 1.00）。
- **设置 → 导出 →“精确导出（逐字节一致，较慢）”。** 默认关闭，**老用户同样如此**（该设置在 1.2.0 新增，
  所有安装都从快速路线开始）。打开后导出与 v1.1.0 逐字节一致，速度回到旧版。编辑器预览始终使用快速路线。
- **缓存：** 渲染路线属于引擎参数，导出缓存和渲染缓存不会把快速结果用于精确导出，反之亦然。
- 未更改任何胶片/风格参数默认值。GPU（Vulkan）与真机上的加速尚未实测。

## Argentroom v1.1.0 (versionCode 22) — unreleased — performance round R5

> **Application ID is `com.argentroom.app`** (renamed on `main` in a70d7e2). It installs as a separate
> app and cannot upgrade an existing `com.spectrafilm.app` (v1.0.2 and earlier) install. 新的应用 ID
> 无法覆盖升级旧版 `com.spectrafilm.app`，两者会并存；请先从旧版导出需要的内容。

- **Export speed (engine):** large banded exports run the print side, scan and grain only over
  the rows each band keeps (exact, byte-identical output); grain's Mersenne-Twister draws are
  batched (identical stream); the Fast GPU route keeps the filming expose chain on the device
  instead of round-tripping each stage. A/B switches: `SPK_BAND_WINDOW=0`, `SPK_GPU_RESIDENT=0`.
- **Export speed (app):** a confirmed source fingerprint is reused across export and idle
  pre-render instead of re-hashing the whole source; the ungraded film render is kept so a
  re-export that only changes post-engine settings skips decode + simulation; PNG-8 / JPEG
  without source EXIF are hashed while written; ColorGrade runs band-wise.
- **Memory:** pre-render is gated on thermal headroom and battery; GPU context teardown is
  skipped when no GPU memory is held; payload sizes use 64-bit arithmetic.
- **CI:** also installs `platforms;android-36` (library modules compile against 36); `gradlew`
  is executable in git.
- No rendering defaults changed. Performance figures in `docs/history/PERF_R5_REPORT.md` are from a
  host sandbox, not from Android devices.

## Argentroom v1.0.2 (versionCode 21) — 2026-11-17 — first public release

**First public release.** 首个公开正式版。



- **Fixed:** the app closed right after an export finished whenever a film frame or the global
  frame was on, and the photo was reported as not saved. Saving the editor session no longer
  miscounts the frame settings, and a session-save problem can no longer close the app.
- **Halation:** highlight headroom now feathers at its edge, so bright areas bloom smoothly
  instead of showing a step (Argentroom-specific, labelled in the in-app help).
- **Grain:** Silverphase v1.2.5 grain parameters; edits saved with the older, finer grain are
  migrated.
- **Library:** delete photos; a Settings button in the top bar.
- **Diagnostics:** Settings → Diagnostics and error logs exports a full report (device, GPU,
  process exits, event log).
- In-app updates and links now point to this repository.

> Signed with Argentroom's release key. Uninstall any earlier preview/test build first.

Argentroom 1.0.1 previews and C01–C06 test builds were private and signed with the public debug key.
Everything below is the history of the upstream Spektrafilm for Android.

## v1.0.0 (versionCode 15) — 2026-11-10 — full-resolution exports with every effect, Crop and Frame tabs

**Major: first stable release. No breaking change to saved edits.** v0.12.0 below was prepared
but never published on its own; everything listed there ships for the first time in v1.0.0.

### Highlights

- **Full-size exports with every effect on:** very large exports (50 MP and up) now render as
  overlapping bands, so halation, diffusion, highlight boost, crop and the contrast mask all run at
  full resolution without running out of memory (#588-#597, #604, #614, #617). A seam sweep gate
  checks banded renders against the whole frame (#615).
- **Faster big exports on the GPU:** banded and enlarger diffusion, halation, grain sublayers, the
  contrast-mask gain and the print integral run on the GPU, with fewer buffer clears and smaller
  caches (#595, #599, #602, #605-#607, #611, #612, #618-#621).
- **RAW:** Samsung 50 MP LinearRaw DNGs and Lightroom panorama DNGs decode natively at full size;
  RAW exports are refused below the real size, admitted against free memory, and LibRaw frees its
  buffers earlier (#584, #589, #622, #624, #625).
- **Crop is a tab** in the editor instead of a full-screen overlay (#613).
- **Frame tab:** more frame styles, width, colour, fit-to-aspect, captions under the photo and
  editable edge markings (#623, #626).
- **Smoother editing:** the speculative pre-render waits for the preview to settle and for memory,
  sized from the measured render (#628, #629).
- **Library:** album export layout, selection ring and remembered sheet; drag-select fixes (#579-#581).
- **Fixes:** Settings no longer stalls up to 2 s when leaving (#610); export stops re-hashing the
  staged file before every commit (#609); lint is clean (#603).
- **Documentation rewritten for 1.0.** A new README with real phone screens, and six user guides
  in `docs/` (getting started, editing, films and papers, exporting, how it works, FAQ). The
  maintainer contracts are folded into `docs/MAINTAINERS.md`; about 70 research notes, audits and
  plans were removed and stay in git history.
- **Under the hood:** the editor screen split into a state holder and stateless parts (#578, #583),
  and the GPU gates run automatically when native render code changes (#608).

## v0.12.0 (versionCode 14, never published) — 2026-11-08 — a real Library, a new Edit rail, on-device skin masks

**Minor: new screens and features, no breaking change to saved edits.**

### Highlights

- **Library:** Gallery tab with the phone's photos (Android 14 partial access supported), albums
  (create, rename, delete with undo, cover), import and multi-photo share-in into an Imported
  album, justified and square views with day headers, sort/filter/search, drag-select, slideshow,
  and swipe on the photo to move to the next or previous frame (#538-#560).
- **Editor:** tools regrouped into Looks, Edit, Crop and Masks (#519); a sideways Edit rail with
  instrument controls (knobs, faders, level meters, 2D pad, EQ bands) (#529-#543); drag sideways on
  the photo to adjust the last control (#545, #551); free-angle straighten with a ruler (#549);
  quick help (#557) and a three-screen intro (#556).
- **Masks:** a "Skin (AI)" mask from an on-device LiteRT model, in preview, zoom and export
  (#524-#530).
- **Export:** darkroom-tray progress (#520), determinate stage-weighted progress (#498), the saved
  result as a floating toolbar that keeps Share/Open until the next edit (#495, #513), and a lower
  export peak memory (#497).
- **Look and feel:** film-amber colour scheme when Material You is off (#510), a new adaptive
  launcher icon (#523), large-text fixes at 2x font (#516), 48dp touch targets (#482, #521), and
  two-pane Settings and albums on tablets and unfolded foldables (#522, #555).
- **Under the hood:** the editor's state moved into a ViewModel (#452 series), Baseline/Startup
  Profiles (#504, #511), unused resources shrunk from the release APK (#517), shared photos kept
  across restarts (#512), and the release probe reached through one interface (#496).

### Six built-in looks instead of 27

- The Look strip now offers six looks: Portra 400, Gold 200, Ektar 100, CineStill 800T,
  Kodachrome 64 and Tri-X 400 (the first black-and-white look, printed on Multigrade at grade 3).
  They are the films photographers most often buy, name and emulate; `docs/PRESETS.md` lists the
  sources and their limits.
- The other 21 looks are removed. Their films and papers stay in the pickers, and photos already
  edited with a removed look open unchanged, because an edit stores its full settings, not the
  look's name.

### In-app update with "What's new"

- When the app opens (at most once a day) it checks GitHub for a newer release. If there is one, a
  dialog shows that release's notes with **Update**, **Later** and **Skip this version**.
- **Update** downloads the release APK, checks it is a genuine Spektrafilm release (same package,
  newer version, signed with the same key as the installed app) and hands it to Android's installer,
  where the user confirms. A debug or self-built copy, or anything that fails a check, gets "Open
  release page" instead.
- Settings has "Check for updates automatically" (default on); "Check for updates" works as before
  and now opens the same dialog. A copy installed from Google Play is never auto-checked or
  self-updated.
- New permission: `REQUEST_INSTALL_PACKAGES`. See `docs/UPDATER_SECURITY.md` for the security design.

## v0.11.0 (versionCode 13) — 2026-11-06 — sized for your phone, lighter after export, smoother while it runs

**Minor, not patch: new installs now pick their preview size from the device.**

### Auto preview and draft size (#299, #301)

- New installs choose the settle-preview and live-draft sizes from the device's RAM, CPU
  (an NDK sysfs probe of core count and clocks), media performance class and screen, instead
  of a fixed 640 / 384 px. Four tiers: 512/256, 640/384, 896/448, 1024/512.
- The draft size then follows measured draft times: two slow drafts (or one very slow) step it
  down 64 px, three fast ones step it up, and a step-down that buys no speed is reverted and
  becomes the floor for the session.
- Settings has "Auto preview size" and "Auto draft size" toggles. An install that already set a
  manual size keeps it until Auto is switched on.

### GPU memory is freed after every export (#269, #302)

- The GPU kernels' buffers only grew, so one full-resolution export left ~1.2 GB reserved for
  the rest of the session. They are now released after each export and after the export
  pre-render, and rebuilt on the next GPU call. On SM-S948W the app's memory after an export
  went from ~2.6 GB to ~0.3 GB. The first preview after an export costs ~240 ms more.

### Smoother UI during export (#270, #304)

- The GPU compute queue now asks for low system priority (`VK_KHR/EXT_global_priority`) where
  the driver allows it, so the compositor and the UI win the GPU. On SM-S948W, frames over
  16 ms during an export went from 10 to 1. Drivers without the extension behave as before.

### Settings runs on a ViewModel (#272, #303)

- First Modern-Android-Development slice: one `SettingsUiState` from `SettingsViewModel`
  instead of thirteen local mirrors, and the app theme follows the same state. Clamped values
  (e.g. JPEG quality) now show what was actually saved.

### Diagnostics (#300, #305)

- One `stage heap mb` log line per render: live native heap at each stage, the groundwork for
  tiled export. The `stage timings ms` line is no longer cut off on a full export.

### Export keeps GPS from MediaStore photos when asked to (#261)

- "Include location (GPS)" produced exports without GPS for photos picked from the device
  gallery: Android 10+ redacts the location bytes from a MediaStore stream unless the app holds
  `ACCESS_MEDIA_LOCATION` and reads the original-media form of the URI. The app now declares that
  permission, asks for it when the export sheet opens (or the toggle is switched on) for a
  MediaStore photo, and reads the source EXIF through `MediaStore.setRequireOriginal`. Denial is
  not a block: the export proceeds without GPS and says so. Any failure of the original-media read
  falls back to the plain read, so the worst case stays "no GPS", never "no EXIF". Contributed by
  @samueljim (#262).

### Repository cleanup (2026-09-14)

- Removed fifteen superseded planning and research documents, the derivable device evidence, the
  concluded `tools/` experiments, the never-wired LiteRT stub, three dev-box-only host tests, the
  reference filter CSVs the engine never loads, and 159 of the 165 bundled ICC profiles (the app
  opens six). Git history is the archive; `docs/DECISION.md` lists every deleted document. The APK
  loses ~400 KB of assets.
- The seven Settings strings for the GPU toggles removed in v0.10.0 are gone; `.gitignore` now
  covers the editor and tool caches that kept showing up untracked.
- Every current document states the v0.10.0 facts: the Fast GPU route is the default render and
  export, the LibRaw distribution route is LGPL-2.1-only, the parity gate is 44 cases at both flag
  legs, 27 presets ship.
- CI `python-lint` now runs `tools/parity/tests` (the golden-vector provenance gate, never run by
  any job before).
- The vendored copies of the mattpocock agent skills and the `brutalist-re` skill left
  `.claude/skills/`; the two project skills stay and now state the v0.10.0 facts.

## v0.10.0 (versionCode 12) — 2026-09-15 — the GPU is how the app renders, accurate presets, a fixed canvas 🎞️⚡

**Minor, not patch: the default render route changed for every user.**

### The GPU route is the app (#213–#227)

- The three GPU toggles are gone from Settings and the GPU route is now how every render and
  every export happens. It is still gated per device by the same on-device self-check it always
  had, and still falls back to the CPU engine automatically — "GPU" means "GPU where this device
  proves it agrees with the CPU", not "GPU unconditionally".
- **Two consequences, both deliberate.** Grain and viewing glare are drawn with the faster
  generator, so the speckle pattern differs from the CPU engine (same amount and character;
  repeat exports on one device stay identical). A default export is therefore no longer
  byte-identical to the CPU path — it stays inside the Fast GPU tolerance, and the strict exact
  contract now belongs to the CPU engine rather than to what ships by default.
- The diffusion transform is **2.89× faster**: channel pairing (1.40×), a tiled transpose
  (1.77×), radix-16 (1.32×) and a rectangular transform (1.23×), measured cooled and interleaved
  in one binary. Whole-route at 4080 px: defaults 12674.8 → 3420.3 ms, everything on
  23113.8 → 5820.6 ms (**3.97×**).
- The GL preview *surface* is a separate thing and stays off: defaulting it on would ship a
  documented frame hang and a hidden export button.

### Presets corrected against manufacturer datasheets

- `halationAmount` is a multiplier on a per-stock strength baked from each profile's
  `antihalation` tag — not the halation itself. Every VISION3/Verita stock is tagged `strong`
  because it carries rem-jet, yet the cine presets held the largest multipliers in the file.
  All five now sit at 0.9, with the deliberate Portra push/creative looks as the only values
  above 1.0.
- Gold 200 shipped **finer** than Portra 400 while Kodak's own Print Grain Index puts it ~7
  units (nearly 2 JND) grainier at the same 4.4× magnification. Corrected, along with Provia
  100F (RMS 8, equal to Velvia 100 and E100) and the two Superia presets, which described one
  emulsion with two different grain structures.
- **Removed `vision3_500t_halation_glow`.** It advertised a CineStill-style neon glow, but 5219
  carries rem-jet: even a 2.4× multiplier reaches 0.036 red where a genuinely rem-jet-removed
  stock gets 0.30 — an order of magnitude short of the look it promised. A real CineStill 800T
  needs its own profile, not a multiplier on Kodak's.
- Portra 800 +1 no longer claims "more speed": the three Portra 800 profiles share identical
  spectral sensitivity, and the push variants move the speed point ~0.2 log H the other way.
  "Fuji C200" is now "Fujicolor C200" — today's "Fujifilm 200" is rebadged Kodak Gold 200.

### The canvas

- **Fixed a crash class.** Preview frames were recycled the moment a new render landed while the
  Compose draw pass held no lease on them. All six readers now lease for as long as they are
  composed.
- Pinch no longer recomposes the viewer on the main thread while the engine holds every core.
- Double-tap goes to **true 1:1** instead of a hardcoded 2×, which landed on a different real
  magnification for every image and screen.
- The 100 % magnifier is finally 1:1. It promised "no upscale" in its own source comment and was
  upscaling ~1.9–2.5×, blurring the grain it exists to show.
- The export button had been drawing the Presets icon — the same glyph as a chip visible beside
  it — on the one irreversible action in the bar.

### Finding things

- Category chips now carry a dot when that group differs from the neutral defaults, so a
  fourteen-entry row finally says which groups are doing something.
- The film/print picker shows the ISO, balance and character note that `catalog.json` has always
  carried for all 28 stocks and that the picker used to discard.

### Fixed

- **#219** — the editor no longer loses the loaded photo when you open Settings and come back.
  The fix (commit 31584df) has been on main since #139 and was in no tagged release; this is it.

### Attribution

- Reusing this code now requires preserving the attribution notice, under GPLv3 §7(b): this app
  by Akshay Sharma, and the spektrafilm engine by Andrea Volpato, each with a link.

- **Jzazbz and CAM16-UCS output gamut compression** (#201, `9ff0cac`): default-OFF opt-ins gated by
  `test_gamut_out_jzazbz` / `test_gamut_out_cam16ucs`, completing the perceptual output set begun
  in v0.9.0.

## Also in v0.10.0 (landed 2026-08-27 → 2026-09-09; recorded as "Unreleased" at the time)

### The diffusion filter: -40 % on the stage that dominates a real export (#148, #204)

- `camera_diffusion` (Black Pro-Mist and friends) is 57 % of a 12.5 MP export with the
  filter on, and appears in NO bench cell -- no corpus cell enables it -- so every profile
  this project has taken was blind to it. Found by reading logcat on a real export.
- The FFT convolution's `n x n` real plane is gone: rows are produced and consumed one at a
  time from a per-worker temporary. Scratch at n=4096 goes 402.6 -> 268.4 MB. **Bit-identical**,
  verified by digest before and after at three kernel sizes rather than by tolerance --
  identical operations in identical order, only the storage changed. Slightly faster too,
  because the old path zero-filled 134 MB per tile.
- The transform ceiling is raised 4096 -> 8192. At the measured kernel (ks=3059) the usable
  block at 4096 is 1038 px, so a 12.5 MP frame needs 12 tiles; at 8192 it needs one --
  5652 ms against 3956 ms. Both reasons the ceiling was 4096 had expired: "8192 is slower"
  held only for mid-size kernels, and "8192 is 1.5 GB" became 1.07 GB when the plane went.
  Fail-safe by construction: the budget already walks the ceiling down when it cannot
  afford a size.
- The render timings now report `fft=n<N>/ks<KS>/convs<N>/clamped<N>`, so the transform
  actually used is visible. It was not, and that cost a wrong diagnosis: the clamp
  hypothesis predicted the observed 13.5 s to within 2 % and was still the wrong mechanism
  (`clamped0` on the device).
- Measured on device, same image and settings: camera_diffusion **13559 -> 8092 ms (-40.3 %)**,
  export total **25319 -> 18298 ms (-27.7 %)**, no device-health kill.

### A ziggurat normal for the Fast grain sampler (#148, #180)

- The sampler's common path draws two normals per pixel per sublayer (Poisson at lambda
  ~500 and Binomial both take their normal-approximation branch). That normal was a
  Marsaglia polar -- a rejection loop over two uniforms plus a log, a sqrt and a divide per
  PAIR -- and is now a Marsaglia-Tsang ziggurat, which returns on a table lookup and one
  multiply for 98.8 % of draws. Fast generator only; Strict Exact is untouched.
- In isolation at the shipping flags: 4.50 ns -> 2.00 ns per draw, 2.25x. In the sampler at
  one thread: 82.8 -> 56.4 ms, so the Fast-vs-Exact ratio goes 1.51x -> 2.11x.
- On device (SM-S948W, HEAVY 12.5 MP, Fast GPU both arms, thermally gated, 4 paired
  captures, first run of each arm dropped per the Tier A protocol): the **sampler phase
  1072 +/- 34 ms -> 884 +/- 21 ms, -17.5 %**, arms non-overlapping; export simulate
  5774 +/- 105 -> 5664 +/- 137 ms, **-1.9 %**, faster in 10/12 pairs. Including every run
  the sampler reads -10.0 % at +/-140, the outlier being the first export on a freshly
  installed APK.
- New gate `test_normal_generator`, because every other stochastic gate checks a
  distribution built ON TOP of the normal and nothing was gating the generator itself. The
  failure mode is silent: a ziggurat normalised against the wrong power of two produces a
  clean symmetric bell curve with sd 0.50 instead of 1.0 while the mean, the skew and every
  downstream check still pass. It gates moments, kurtosis, a bin-by-bin comparison against
  the normal CDF over +/-4 sigma, tail reachability and same-seed reproducibility, and is
  mutation-tested against exactly that bug.
- The ziggurat tracks the normal CDF better than the shipped mt19937 path: worst bin
  deviation 0.00019 against 0.00041, kurtosis 2.9976 against 3.0025.
- Parity is 44 cases at both flag legs.

### The grain stage was never sampler-bound (#148, #180)

- The grain stage now reports where its time goes — sampler, particle blur, prep,
  accumulate, micro-structure, final and layers, accumulated across every channel and
  sublayer of a render. It is observability; nothing gates on it.
- That measurement overturned the premise the work was planned on. A host profile had put
  94.6 % of the stage in the per-pixel Poisson/Binomial sampler. On the device the sampler
  is 29 %, and 53-55 % was `interp_density_cmy_layers` — 112 M interpolations running on a
  single core, in a file no performance sweep on this branch had opened. Six lines of
  `spk::parallel_for` over disjoint writes.
- Measured on SM-S948W at HEAVY 12.5 MP with Fast GPU on both arms, 4 paired captures
  behind a thermal gate: simulate **7546 +/- 283 ms to 5975 +/- 169 ms, -20.8 %**, faster
  in 16/16 format pairs, total export -18.7 %. Grain 3846 +/- 49 to 2228 +/- 77 ms; the
  layers phase 2101 +/- 36 to 481 +/- 26 ms (4.4x). The engine sample digest is identical
  between the two arms in every format, so the change is byte-identical on device.
- The same decomposition holds across scenes: layers is 54-55 % of the stage and the fix is
  4.4-4.5x on the print, scan and print+halation+DIR cells alike.
- Five of the six serial loops parallelised in the same batch are worth nothing — the
  37.5 M-element preprocess conversion, the auto-exposure gain, the grain density-min
  subtract, the micro-structure multiply and the glare tail are each inside their own
  noise. Only the layers loop moves.
- A cheaper grain and viewing-glare sampler now runs on the Fast GPU export route under
  owner decision #180, gated statistically rather than by sample identity. It is worth
  2.8 %. Strict Exact is untouched.
- `tools/baseline/wait_cool.sh` gates an A/B on the device's live HAL temperature instead
  of sleeping. The first run of this change, behind a fixed 45 s sleep on a saturated
  phone, reported -12.7 % with a +/-1077 ms spread; the tell was the sampler phase, which
  is byte-identical code in both arms, reading 1463 ms against 2542 ms.

### The grain sampler's remaining cost is at the CLEAR end of the film (#180)

- `tests/bench_grain_density.cpp` (a benchmark, not a gate) sweeps the sampler across
  density. There is a step, not a slope: density 0.042 costs 251 ms against 124 ms at
  0.048, and it lands exactly where `fast_binomial_one` switches from CDF inversion to the
  normal approximation at `var = n*p*(1-p) > 10`. The inversion branch evaluates
  `std::pow(1-p, n)` once per pixel.
- So the adversarial density regime is near-clear film, not dense film, and the cost there
  is a transcendental call rather than the RNG. The dense end escapes because rising p
  shrinks `saturation`, which grows the Poisson mean, which lifts `var` back over 10 from
  the other side.
- The #180 sampler is therefore worth least exactly where the sampler costs most:
  1.11-1.14x below the step against 1.45-1.54x above it.

### The GPU-export gate now separates the shader band from the noise realisation (#180)

- `test_gpu_host` asserted that a GPU export is within 1e-4 of the CPU export. Once
  `gpu_export` also selected the cheaper sampler that failed on all 8 route/kernel cases at
  8.6e-4 to 1.0e-2, and `engine-native` was red. It was the gate measuring the approved
  noise realisation, not a shader regression: with the stochastic stages off the same cases
  measure 6.6e-07 to 2.9e-06.
- The 1e-4 numeric band is now taken with grain and glare off, where it still covers every
  GPU kernel on every route; the stochastic configuration is gated on same-device
  determinism instead. Two assertions were added rather than removed — the band now also
  requires that the GPU actually engaged, so it cannot pass vacuously, and the no-GPU
  fallback law moved to the deterministic pair.
- `test_glare_sampler` gained an autocorrelation gate: both generators are checked at the
  horizontal neighbour (lags 1-4) and the vertical one, measuring |r| <= 0.004 against a
  0.02 bound, with a blurred field as a positive control at +0.93. Matching the mean and
  variance is not enough to accept a cheaper generator.
- Parity is 43 cases at both flag legs.

### Fast GPU export now discloses what it changes

- The Settings note claimed the result "is checked against the CPU engine on this device
  and falls back to CPU automatically if it ever drifts". Since #180 that is not true of
  grain and viewing glare, which are re-drawn from a different generator and are not
  checked against CPU at all — so the app was shipping an inaccurate claim, not merely an
  undisclosed change. It now says which stages are checked, that grain and glare will not
  match the default engine, that repeat exports on one device stay identical, and that an
  exactly-matching export means leaving the toggle off.
- The `gpuExport` KDoc carried the same gap, including that the sampler swap happens with
  or without a usable GPU, because the cheaper sampler is a CPU-side win too.

### The Fast GPU export route: halation and coupler diffusion on the device (#206)

- The in-emulsion scatter and back-reflection halation pass now runs on the GPU, adapted
  from spektrafilm-ofx's `SpektraHalation.comp` (pinned `86476af`, GPL-3.0) with this
  engine's own parameters and its own Young-van Vliet IIR. The same pass diffuses the
  DIR-coupler correction, which is the scatter step with amount 1.
- The pass keeps the whole frame resident on the device (four packed f32 planes, 48 B/px,
  refused above 1 GiB with the CPU running instead). An earlier row-sliced design could not
  make the IIR exact: a slice restarts the recursion, the transient needs a 10-sigma halo,
  and the DIR tail's halo never fit the slice budget, so that pass refused at export scale
  and never engaged.
- The shader derives no parameter of its own. Sigmas, the FIR/IIR class, accumulation
  weights, the IIR coefficients and the FIR tap radius are all computed on the host in f64
  and shipped in a table, because f32-derived values each diverged from the oracle:
  rounded coefficients move the poles and change the filter's shape (0.20 of a unit step at
  sigma 256 px), an f32 sigma can cross the class boundary and leave a channel unwritten,
  and the tap radius is a step function that gains a tap at reachable slider values.
  Coefficients and the recursion state are double-float, since Adreno has no fp64.
- A scatter tail weight outside [0, 1] is declined rather than clamped: the CPU blends with
  the raw weight, and clamping on one route only would be an unbounded divergence.
- Gated under lavapipe against the f64 CPU pass at both flag legs: the halation scene
  2.1e-7 / 4.5e-8 on log10(raw), flat field 8e-13 to 1.1e-9 for sigma 12 to 256 px, every
  UI-reachable wide sigma ~2.1e-7, mixed FIR/IIR channels 1.7e-7, the DIR shape at the
  12.5 MP pitch 1.0e-7 to 2.5e-7 in density. Three warm runs byte-identical.
- Measured on SM-S948W at 12.5 MP: the Fast GPU export is **40.2 % faster than the CPU
  route** (8/8 paired captures), halation 600 ms against 2547 ms, and the DIR diffusion
  engages at export scale for the first time (1313 ms on the CPU to 610 ms).
- The Strict Exact CPU route is unchanged and remains the authority. The GPU route stays
  opt-in, tolerance-bounded, same-device deterministic, fails closed to the CPU, and is
  never used as parity evidence.

### Export profiling and single-threaded work removed (#148)

- The spectral scan and print dispatches now report where their time goes: the upload/
  non-finite guard, the device time and the readback are timed separately, with bytes moved
  each way, plus a count of every fenced submit-and-wait across all GPU passes.
- That measurement immediately corrected the plan it was written to size. The whole GPU
  scan path on SM-S948W is 52 ms (guard 21.1, device 18.2, readback 12.6, 285 MB each way),
  not the 250-700 ms two planned slices assumed.
- `dispatch_scan`'s guard and readback, and all six whole-image loops in `crop_and_rescale`
  (which contained no parallel work at all), now split into the engine's deterministic
  chunks. Byte-identical: 42/42 at both flag legs and again pinned to 1 and to 8 workers.
  Measured at -0.7 % on the device, which is inside the noise, and recorded as such rather
  than as a speed-up.
- Host-visible staging prefers `HOST_CACHED` memory; coherent stays required, so no
  synchronisation changes.

### Repository structure

- Added `CONTRIBUTING.md`, `SECURITY.md`, issue templates, a pull request template and
  `CODEOWNERS`, none of which existed.
- README: corrected a stale claim that CI enforces 39 parity cases (42 at the time, 44
  now, at two flag legs) and documented the two render routes and their differing
  contracts.

### Exact RAW decode handoff and release profiling (#158)

- Replaced the decoded `std::vector<float>` plus JNI `malloc`/memcpy pair with one
  move-only, malloc-backed float buffer that is transferred directly into the
  native allocation registry. A 3060x4080 decode no longer creates and copies a
  second 149,817,600-byte output allocation; cancellation, typed OOM handling,
  token/base/capacity release validation, and the existing LibRaw limits remain.
- Added release phase telemetry for input I/O, `open_buffer`, unpack, process,
  processed-image creation, output allocation, uint16-to-float copy, white balance,
  colour conversion, and JNI publication, plus an fd-capable repeated device probe.
- Hardened that probe so exact release/R8 qualification requires a pinned expected
  SHA-256 on every repetition. Explicit self-seeding is labelled exploratory and never
  emits an exactness PASS; RAW argument failures keep the `TICKET158_RAW_RELEASE_R8`
  marker, and content-URI shell permissions are selected safely by Android API level.
- Routed the real JNI release/adopt/publication transition through the injectable
  production ownership seam. ASan/UBSan now proves exact-once cleanup and zero
  outstanding registry entries for cancellation, publication failure/exception,
  post-publication revocation, success, and later close.
- Patched LibRaw 0.22.2 remains serial in shipping builds. The compressed-Fuji
  OpenMP corpus is nondeterministic, and the decoder still leaves `user_qual`
  unchanged; neither exactness contract was traded for a headline speed number.
- On the connected SM-S948W, repeated baseline/final Samsung and MotionCam outputs
  kept their exact full-resolution SHA-256 values. In matched minified release/R8
  runs, JNI publication p50 fell from 34.628 to 0.040 ms (Samsung) and 25.730 to
  0.032 ms (MotionCam). Core decode remained page-fault-sensitive, so this is a
  peak-memory/JNI handoff improvement, not a demosaic or 1-2 second export claim.
- Measured shipping builds add no LibRaw workers: OpenMP is off for all ABIs and
  the final ELF has no OpenMP dependency/symbol. NDK `AImageDecoder` was a
  separately qualified API-30+ non-RAW/fallback experiment, never a silent
  replacement for scene-linear LibRaw or an archival-exact entry point (rejected by
  #198; the module was removed in #240).

### Transactional storage and versioned documents (#170)

- MediaStore export now stages bytes behind an app-owned pending row, verifies
  the closed payload digest, and publishes the final display name exactly once.
  Failed writes are cleaned up; ambiguous provider outcomes are reconciled
  before another export, including after process death. Export work and its
  terminal result are process-owned, so Activity recreation cannot cancel a
  commit or turn a confirmed publication into a duplicate retry.
- Source-picker access now persists durable URI grants, restores them across
  launches, releases replaced grants, and presents a reauthorization state when
  a document moves or permission is revoked. FIFO mutation ordering and durable-
  state reconciliation cover rapid selection, demo-clear, and recreation races.
- Recipe, preset, sidecar, and mask JSON now use bounded/versioned decoding,
  atomic replacement, corruption quarantine, explicit migrations, and stable
   mask schema identifiers. Exact numeric parsing prevents Android `Double`
   rounding from accepting fractional/future versions; classification/quarantine
   and recipe save/read/reset are race-fenced. Unsupported future recipes remain
   untouched. Shared editor/import limits now reject spectral, upscale, film-format,
   grain, and halation values that could otherwise amplify native allocation or
   sampler work, even when the persisted effect is currently disabled. The native
   grain sampler now short-circuits its numerically inevitable probability-underflow
   result without changing RNG order and safely handles invalid/overflowing derived
   counts and Poisson conversion.
- Android 7-9 gallery export now requests and rechecks the max-SDK-28 legacy
  storage permission; denial stops before any public write.
- Added release-targeted storage instrumentation and JVM regressions for
  interrupted writes, orphan pending rows, duplicate names, permission loss,
  process restart, malformed/oversized JSON, and stale autosave fencing.

### Profile-driven scan viewing illuminants (#169)

- Added one exact, fail-closed viewing-illuminant registry. Profile loading now
  resolves `D50` or `K75P` once and shares its spectrum, XYZ normalization, and
  per-output-space adaptation matrices across every scan consumer; unsupported
  or misspelled identifiers are rejected instead of falling back to D50.
- Kodak 2383 and 2393 now use their declared Kinoton 75P illuminant through the
  CPU direct scanner, scanner 3D-LUT/cache, Vulkan linear and fused preview,
  experimental GPU export, viewing glare, and scanner black/white reference
  measurement.
- Added upstream-oracle full-route fixtures for both cinema-print stocks and
  matching LUT17 fixtures, isolated references for all six output spaces, and
  hashed K75P/D50 visual evidence. Direct and LUT modes are now compared with
  their matching pinned upstream modes instead of widening a cross-mode band;
  exact export keeps the intentionally approximate scanner LUT disabled.
- Extended scanner-LUT/cache, GPU-host, output-space, C API/JNI, and black/white-
  correction regressions. The global GPU self-check sees K75P first; malformed
  identifiers return `SPK_ERR_PROFILE_INVALID` with exact detail, and reference
  measurement is viewing-sensitive, finite, active, and repeat-deterministic.
- Golden generation now verifies the actual imported checkout is exactly the
  pinned commit and Git-clean both before and after oracle execution; wrong or
  dirty checkouts fail closed, and manifests record the verified commit/state.
  Profile-load allocation failures are contained as `SPK_ERR_OOM` at the C ABI.

### Oracle-locked CAT02 RAW white balance (#192)

- Replaced the tungsten/custom direct-XYZ approximation with colour-science
  0.4.7's full CAT02 Von Kries transform in linear ACES2065-1. As-shot and
  daylight remain byte-preserving after LibRaw; CAT output is rounded to
  float32 before the separate float32 tint operation.
- Added NumPy-compatible near-reference `allclose` and near-unity-tint
  `isclose` skips, disabled FP contraction for the decoder translation unit,
  and fail closed on non-finite or out-of-product-range temperature/tint while
  preserving the upstream-compatible 1000 K endpoint.
- Added a digest-generated C++ gate for all 56 locked ACES/ProPhoto vectors,
  including HDR/wide-gamut and wrong-cast diagnostic cases. Optimized host and
  Android arm64 runs match bit-for-bit, and fresh production-decoder runs are
  repeat-exact for the recorded Samsung, MotionCam, and third local DNG cohorts.

### RAW white-balance CAT research (#167)

- Pinned the upstream RAW processor/test blobs and the exact Python, NumPy, and
  colour-science environment. Upstream's `method='Von Kries'` resolves to CAT02;
  the current native diagonal-XYZ approximation is not equivalent.
- Added a dependency-free, digest-locked vector harness covering as-shot,
  daylight, tungsten, mixed-light proxy, CCT/tint extremes, neutral/HDR patches,
  and Samsung/MotionCam/Fujifilm camera seeds. The harness independently matched
  colour-science 0.4.7 bit-for-bit at the declared float32 boundaries.
- This was a research-only decision: production pixel math is unchanged and a
  separate implementation/golden task is required.

### Fail-closed exact release candidate (#168)

- Stable-tag releases now bind one unsigned R8 candidate to the exact source SHA,
  version, workflow run/attempt, uploaded artifact database ID/digest, both APK
  hashes, all six Gradle locks, deterministic app/LibRaw SPDX, runtime classpath,
  R8 mapping, full native symbols, fixed gate attestation, and provenance.
- The candidate job reruns `-O2` and shipping-flags engine parity, release JVM
  tests/lint, R8/JNI, legal, and 16 KiB checks. The protected job downloads only
  that artifact ID, signs the exact app/instrumentation pair with no debug-key
  fallback, proves key cleanup and certificate pinning, then verifies installed
  byte identity, release instrumentation, cold launch, and app-fatal logs on API 35.
- GitHub publication uses a stdlib, numeric-ID publisher that requires immutable
  releases and exact remote bytes. It accepts only an already immutable,
  byte-identical rerun and may delete only its own draft—never a published or
  foreign Release. Production still requires the human LibRaw route approval and
  protected Environment credentials/settings; local debug-test-signed device
  evidence is not production-signing evidence.

### Parallelize the serial per-pixel maps: LUT apply + spatial filters (#122)

Three families of serial hot loops now run through `kernels/parallel`'s
deterministic fork-join — same arithmetic per pixel/row/column, chunk
boundaries a pure function of (count, threads), so output stays byte-identical
for any worker count (36-gate suite green; `test_parallel` extended with
dedicated LUT-acceleration and diffusion-filter scenarios, all 7 scenarios
memcmp-identical at 1 vs 8 workers):

- **3D-LUT PCHIP apply** (`kernels/lut3d.cpp`) — the per-pixel interpolation
  and its input normalization are chunked over pixels. Preview force-enables
  both spectral LUTs, so this ran serially on every preview frame of both
  routes.
- **Gaussian / exponential filters** (`kernels/gaussian.cpp` float32,
  `kernels/exponential_filter.cpp` float64) — FIR passes and the IIR
  horizontal sweep chunk over rows; the IIR vertical sweep chunks over columns
  with chunk-local recurrence state (each column runs the exact serial op
  sequence); the per-channel de/re-interleave and the exponential surrogate's
  init/copy/axpy passes chunk over elements. Serves halation, lens blur,
  scanner blur + unsharp, DIR-coupler diffusion, grain's field blurs, glare.
- **Optical diffusion filter + halation maps** (`model/diffusion.cpp`) — the
  direct O(w·h·ks²) convolution and its reflect-pad build chunk over rows; the
  scatter/halation mix and accumulate loops chunk over elements. (The
  convolution algorithm itself is unchanged — no separable rewrite; that would
  touch parity numerics.)

New `parallel_for_weighted(begin, end, unit_work, body)` in
`kernels/parallel.h`: same deterministic chunking, but the serial-below-
min-chunk clamp measures pixel-equivalents of work instead of the bare item
count — a few-thousand-row image no longer collapses to one chunk when each
row carries a full image width of work.

**Measured** (host, 4-core container, 3.1 MP, median of 3; before ≡ 1 worker,
which runs the identical serial code path):

| kernel | 1 worker | 4 workers | speedup |
|---|---:|---:|---:|
| LUT PCHIP apply (17³) | 255.5 ms | 103.2 ms | 2.5× |
| Gaussian f64 IIR σ=6 | 155.3 ms | 52.2 ms | 3.0× |
| Gaussian f64 FIR σ=1.2 | 205.5 ms | 74.5 ms | 2.8× |
| Gaussian f32 IIR σ=6 | 123.5 ms | 39.4 ms | 3.1× |
| Gaussian f32 FIR σ=1.2 | 129.3 ms | 37.3 ms | 3.5× |
| exponential filter (4 px) | 656.4 ms | 251.6 ms | 2.6× |
| halation scatter+3-bounce | 1801.7 ms | 871.4 ms | 2.1× |
| diffusion conv (512×384) | 8704.4 ms | 2226.9 ms | 3.9× |

FNV checksums identical across 1/4/8 workers for every kernel.

Route-level (640×480 preview-class renders, every-render memo miss, 4 workers,
old binary vs new binary — output checksums identical across the two builds):
print route with both spectral LUTs 213.6 → 174.6 ms (**−18%**), scan route
with halation 389.1 → 316.8 ms (**−19%**), scan route with halation + the
Black Pro-Mist diffusion filter at strength 0.8 49.2 s → 13.4 s (**3.66×** —
the direct convolution dominates that config; an algorithmic replacement is a
separate, parity-affecting decision).

### Export fast path, part 2 — retire the full-res float64 intermediates (#121)

A 12 MP export used to allocate and zero-touch ~900 MB of full-resolution
float64 intermediates (`src`, `rgb`, filming `raw`, scanning `lin_rgb`) before
doing useful work — peaking at ~1.1 GB, inside lmkd-kill territory on 4 GB
devices. This is allocation/lifetime work only: float64 stays wherever the
parity contract computes in float64, no arithmetic changed, and every output
is byte-identical (36-gate suite green; `test_simulate_e2e` scenario G now
also gates the direct path vs the materialized path, AE-on and spatial-on
included).

- **Direct float32 filming** on one-shot renders with no-op geometry (export,
  magnifier): filming reads the caller's float32 frame through
  `expose_f32_gain` with the auto-exposure gain folded into each pixel load,
  and AE meters the float32 frame directly (`measure_auto_exposure_ev_f32`) —
  the ~288 MB float64 image never exists. Byte-identical by construction
  (float→double widening is exact; the gain multiply is the same double op in
  the same order). `spk_meter_exposure_ev` drops its full-res float64 scratch
  the same way.
- **Fused per-pixel passes**: `expose` and `scan` fuse their compute and
  encode loops whenever no spatial/pointwise op runs between them (every gate
  mirrors that op's own activation condition), so the ~288 MB `raw` and
  `lin_rgb` planes exist only when an active effect actually needs them — and
  then as uninitialized buffers instead of zero-filled vectors.
- **Free-at-last-use**: the float64 image is released right after `expose`,
  the film density right after `print_expose`; the geometry passthrough moves
  instead of copying; stage float32 buffers allocate only when their path
  runs.

**Measured** (12 MP host render, `VmHWM`): print route **1.10 GB → 0.43 GB
(−61%)**, scan route **0.97 GB → 0.43 GB (−55%)** — render transients over
the process baseline drop ~840 MB → ~140 MB; grain-on print 1.55 → 1.28 GB
(grain's own buffers are a separate, future item). No speed cost — the killed
memsets and fused loops make it slightly faster (cold scan 196.9 → 179.8 ms,
cold print 336.2 → 329.5 ms at 512², 4 threads).

### Export fast path, part 1 — EXPORT_FASTPATH items 1+2 (#120)

Bit-exact speed work; every default render path stays byte-identical (36-gate
parity suite green; kernel outputs verified byte-identical over 12.6 M
randomized lookups).

- **O(1) uniform-axis density lookups** (`kernels/uniform_axis.h`): the
  per-pixel binary searches in the exposure→density interpolation
  (`interp1d_planar3`) and the DIR-coupler interpolation
  (`fast_interp_channel`) are replaced by a load-time uniformity check + an
  O(1) index estimate + a fix-up walk that restores the exact searchsorted
  bracket, so the interpolation runs on identical operands. Every bundled
  profile's log_exposure axis qualifies; anything else (non-uniform,
  descending, repeated knots) keeps the identical binary search. Host,
  4.19 M px, 1 thread: exposure→density 725.5 → 65.6 ms (**11.1×**), DIR
  couplers 637.3 → 70.3 ms (**9.1×**); cold scan route −9.4%, cold print
  route −6.0% (512², 4 threads).
- **`fast_interp_channel` NaN guard**: a NaN query previously read `xa[-1]`
  (undefined behavior); it now propagates NaN like `np_interp_array`.
- **One-shot renders stop paying the memo machinery**
  (`spk_params.disable_buffer_memos`): the film-density/print-density memo
  keys FNV-hash the entire input buffer — pure overhead for an export whose
  key can never be re-used. The app's JNI now sets the flag for every
  non-preview render (export, magnifier crop): no key hashing, no full-size
  result copies held in the engine, and warm preview slots survive untouched.
  Measured −275 ms per one-shot render at 3.1 MP (≈ −1.1 s at 12 MP, linear).
  Preview misses that do memoize now compute the key once instead of twice.
  Gated by the new `test_simulate_e2e` scenario G (pixels byte-identical, all
  six memo counters frozen, warm slots kept).

## v0.9.0 (versionCode 11) — 2026-08-26 — parity fixes, gamut compression, spatial decoupling, fork engine adoption + the speed pass 🔍⚡

Everything landed after the v0.8.0 release (2026-06-09): a codebase-wide review
(`docs/CODE_REVIEW_2026-06-24.md`) and its top-priority fixes, the
upstream-sync opt-in ports (PR #105), the gamut-compression activation + Kotlin hardening
backlog (PR #109), the "exact + fast" pass (2026-07-02): per-effect spatial decoupling,
the print-route spatial/grain enable, engine memoization, and the Oklch/Oklrab perceptual
output-gamut options (PRs #111/#112) — plus the VirtuaTOA fork engine adoption (PR #130,
below). The host parity suite grew 26 → **36 gates**, all green; every
default engine path stays byte-identical to the oracle except the corrections/enables
explicitly listed below.

### Adopted from the VirtuaTOA camera fork (PR #130, 2026-08-26; verified + hardened, issues #118/#125)
- **Parallel load-balanced grain** — fixed 8192-px blocks with per-block SplitMix64 seeds and
  dynamic scheduling: grain-only 12 MP measured 114.8 s → 35.2 s (3.26×) on 4 cores, byte-identical
  for any worker count (proven by `memcmp` at 12 MP and a new multi-block `test_parallel` scenario).
  ⚠ **The grain field differs from ≤ v0.8.0 for identical (image, seed)** — old exports are not
  grain-bit-reproducible; output stays statistically inside the oracle's bands (`test_grain`).
- **Spectral 3D-LUT memo cache** (scanner + enlarger) — preview's per-frame LUT rebuilds are
  memoized behind exact, length-prefixed byte keys; new CI gate `test_lut_cache_e2e` (suite 35 → 36).
- **Debug native builds now compile `-O2`** (previously an unoptimized `-g`-only default).
- **AE-off `.cube` bake fix + `spk_meter_exposure_ev`** — the bake no longer meters the synthetic
  identity lattice; the experimental GPU preview bakes an sRGB-shaped lattice and applies the
  engine-metered exposure gain (exports stay linear/unshaped); shaper path covered by a new
  `test_bake_lut` property case.

### App waves (PRs #90–#103, merged before this cycle)
- **Masking v1** — radial/linear masks plus luminance and color-range masks, 13 local ops
  (including the Class-S spatial ops), draw-on-preview overlay, and eyedroppers.
- **Lightroom-style export sheet** — JPEG/UltraHDR with quality + size options, PNG16, TIFF16,
  TIFF32F, and scene-linear untagged TIFF32F.
- **LUT export** — `.cube` + CLF v3, in 17/33/65 sizes.
- **WB wave** — gray-point eyedropper, film-stock balance/virtual-85, auto-exposure default ON.
- **Preset amount slider.**
- **Onboarding** — help sheets + Basic/Advanced disclosure, slide-mode suggestion.

### Added
- **Spatial-effect decoupling (parity fix).** Every spatial effect (DIR-coupler diffusion,
  camera diffusion filter, camera lens blur, halation/scatter, scanner blur/unsharp) now gates
  on its OWN params (zero = inert), matching the oracle's per-effect self-gating;
  `halation_active` gates only halation/scatter (its UI meaning). Previously one master toggle
  silently killed them all. New gate `test_spatial_decouple_e2e`
  (golden `scan_portra_lensblur_nohalation`, oracle c1d0e44).
- **Print-route film spatial + grain (parity fix; INTENTIONAL look change).** The print route
  now runs the same per-effect-gated filming as the scan route — halation/scatter, DIR spatial
  diffusion, camera diffusion, lens blur, and AgX grain all carry into the print, matching the
  oracle's single FilmingStage (pre-fix divergence ~1.8e-2). New gate `test_print_spatial_e2e`
  (golden `print_portra_spatial`); grain half verified statistically vs the oracle
  (mean_abs 1.468e-2 both). Default prints in the app now show film character (halation
  defaults on); the fit preview is unaffected.
- **Gamut compression, end-to-end (opt-in / default-OFF).** Output: ACES RGC v1.3; input:
  radial-to-locus xy compression baked into the filming tc_lut. Both wired
  engine → JNI → facade → two dropdowns under Simulation → Output, round-tripping in recipes
  (old recipes → OFF, unchanged look). Gates `test_gamut_out_aces` / `test_gamut_in_xy`.
- **Oklch perceptual output-gamut compression (opt-in, default-OFF).** A third output-gamut
  option (`OutputGamutCompress.OKLCH`, C++ `kOklch=3`): perceptual-hue-preserving chroma
  compression at constant Oklch(L, h) — a Reinhard knee on `C / C_max` with `C_max` regenerated
  in-engine by a 64×720 bisection, float64 matrices captured from colour-science. Selectable as
  "Oklch (perceptual, keep hue)" in the Output-gamut-compression dropdown; recipes round-trip by
  ordinal. Default-OFF is strict byte-identical; the active path is bit-exact to the oracle
  (`27bd085`). New gate `test_gamut_out_oklch`. First slice of the perceptual output-gamut work
  (P2 #6); the second slice, **Oklrab** (Oklch indexed by Ottosson's rebased lightness Lr), landed
  in PR #112 with gate `test_gamut_out_oklrab`; `jzazbz`/`cam16ucs` followed in v0.10.0 (#201).
- **Highlight boost trio** (`boost_ev`/`boost_range`/`protect_ev`) ported into `expose`
  (pre-clip highlight reconstruction; gate `test_highlight_boost_e2e`).
- **Print density-curve morph (s023), opt-in / default-OFF.** First feature from the upstream-sync
  plan. Ports `utils/morph_curves.py::apply_print_curves_morph`: when enabled, the print *develop*
  step rebuilds the paper's density table from its parametric `density_curves_model` and morphs it
  by a coupled gamma (global × band(fast/slow by grain speed) × RGB) plus a developer-exhaustion
  Gumbel blend (D(0)-preserving via a brentq offset), instead of interpolating the stored table.
  New `model/morph_curves.{h,cpp}`; `profiles/profile.cpp` now parses `density_curves_model`; wired
  through `spk_params` → JNI → the `PrintCurvesMorphParams` facade. **Default-off is a strict no-op**
  (every print golden byte-identical); the active path is bit-exact vs the oracle (new gate
  `test_print_curves_morph`, `max_abs 0.0`). Editor UI control still to come.

### Fixed
- **RAW input colorspace (default path; changes native RAW/DNG renders).** LibRaw decodes RAW to
  ACES2065-1, but the engine ingests linear ProPhoto RGB and the JNI hardcoded the input tag to
  ProPhoto — so every native RAW/DNG decode ran ACES pixels through the ProPhoto primaries (wrong
  chromaticity on the core editor flow). `raw_decoder.cpp` now converts ACES2065-1 → linear ProPhoto
  RGB with a baked CAT02 matrix as the final decode step — mirroring `raw_file_processor.py`'s
  `colour.RGB_to_RGB(..., output_colorspace="ProPhoto RGB")` — and tags the result "ProPhoto RGB".
  The conversion is verified vs colour-science 0.4.7 (`test_aces_prophoto`, `max_abs 5.96e-08`; the
  libraw module isn't in the host parity suite, so the matrix is the gate). `nativeSimulate` now
  validates the buffer's colorspace tag and throws on anything but ProPhoto instead of silently
  re-interpreting it (the hole that hid this bug). The inert UI "Input color space" selector is
  gated honestly (the engine renders all input as linear ProPhoto). The platform/photo decoder
  already emitted ProPhoto, so only native RAW renders change — a correction onto the oracle.
- **Auto-exposure metering parity (default path).** `small_preview` — the ≤256 px downscale the
  auto-exposure stage meters on — now applies skimage's anti-aliasing gaussian prefilter
  (`sigma = max(0,(in/out−1)/2)` per axis, `mode='mirror'`, `truncate=4.0`) before the order=0
  nearest resample, matching `skimage.transform.rescale`. The prefilter was omitted, so the
  metered EV (a single global gain on every pixel) diverged from the oracle on every >256 px
  import. The shared kernel (`build_gaussian_kernel`) is reused from the crop/resize stage and
  evaluated fused per sampled output pixel, so a full-resolution export does not allocate a second
  `w*h*3` buffer. New gate `test_small_preview_aa` (stage-local skimage golden, 384×200→256×133;
  matches to 5.95e-08).
- **Oversize-crop slice semantics.** `crop_image` now follows NumPy negative-start-from-end slicing
  when `crop_size > 1.0` (a crop larger than the image) instead of clamping the start to 0 and
  reading the whole axis. In-bounds crops are byte-identical (the crop golden is unchanged).
- **`spk_simulate` null guard.** The public C entry point validates `eng`/`in`/`in->data` before
  dereferencing, matching `spk_simulate_preview` / `spk_simulate_tap`.
- **`grain.cpp` dead store removed** (`dmax_frac` was written but never read; `frac` is used
  inline). No behavioural change.
- **np.interp port for the non-monotonic DIR-coupler axis** (`np_interp_array` reproduces
  numpy's order-dependent bracket choice; gate `test_np_interp`, bit-exact over 82 cases).
- **float→half now true round-to-nearest-even** (normal + subnormal, full sticky;
  bit-identical to numpy float16 over 33k inputs).
- **Kotlin/UI robustness batch**: preset/recipe/diagnostics IO off the main thread with
  serialize-on-main (no torn Compose-state snapshots); undo step no longer lost when an edit
  lands in the restore window; recipeKey `remember`; ROI/magnifier dispose-cancel; crop
  constrain anchors the opposite corner; preset-import `optDouble` safety; rotation-buffer
  overflow guard (+`RotationTest`); GPU LUT preview re-arms after GL context loss;
  RawCoilDecoder frees its off-heap buffer; `SpektraEngine` guards simulate/bake against a
  closed engine.
- **Honest disclosures**: DIR-gamma matrix sliders are visibly gated (per-stock engine
  overwrite — no effect); the Glare section notes it applies on the print route only;
  MALLETT2019 stays gated as unimplemented.

### Performance
- **Film-density memo on BOTH routes** (was print-only): single slot per route, keyed by a
  full content+param digest that now folds every deterministic spatial shape param — so
  spatial-ON renders memoize too; bypass only for debug taps + grain. Key-completeness is
  test-enforced per param.
- **Print-density memo**: `print_expose`+`print_develop` memoize on the film-density buffer
  CONTENT + all printing inputs (plus the tc_lut-shaping film params the midgray factor reads
  directly) — an output-only edit (scanner/output space/tone curve/glare) reruns `scan()`
  alone. Works even with grain on (seeded grain is deterministic, so the content hash matches).
- **Serial loop parallelization (S4)**: the DIR-coupler develop loops (pointwise + spatial
  variant), the exposure→density interpolation, and `expose`'s bw-correction/log10 tails now
  run through the deterministic `parallel_for` — byte-identical output for any thread count
  (grain stays serial; the recursive blur filters stay serial).
- **Retained-result grade cache (Kotlin)**: Saturation/Vibrance/Gamut/mask edits re-grade the
  retained pristine engine output — zero native work on grade-only edits, in both the draft
  and settle passes.
- Bench (512×512, deterministic params, `SPK_NUM_THREADS=8` on a 4-core host, median): warm
  print edits that keep the film density (y-shift steady state, output-only) run **153–162 ms
  vs 402 ms cold**; warm scan repeats / output-only edits **144–159 ms vs 243 ms cold** (the
  per-route film memos). S4 takes cold scan **243→211 ms (−13%)**. A tap-based decomposition
  shows the print stages themselves cost only ~5 ms at this size (print_expose was already
  parallel), so the print-density memo's absolute win grows with export resolution and on the
  enlarger-diffusion/enlarger-LUT paths, and it is what keeps grain-ON print edits (film memo
  bypassed) from re-running the print stages.

### CI
- **engine-parity now honors the test exit code.** `build_run` fails on a non-zero test exit
  (`PIPESTATUS[0]`) or empty output, not only on a "FAIL" string — so a missing-asset/setup
  failure or a crash before any print can no longer silently report green. The grep stays
  case-insensitive.
- **Gate count 26 → 34**: + `small_preview_aa`, `print_curves_morph`, `np_interp`,
  `gamut_out_aces`, `gamut_out_oklch`, `gamut_in_xy`, `spatial_decouple_e2e`, `print_spatial_e2e`.
  `test_parallel` runs each thread-count on a fresh engine (the memo would otherwise make
  the 1-vs-8 filming comparison vacuous) and adds the print+grain+halation case.

## v0.7.0 — engine completion: APK-direct assets + enlarger LUT 🎞️

Closes the two long-standing engine remainders, both verified on-device (Galaxy S25 Ultra,
Android 16, arm64) and parity-gated. No change to the bit-exact default/export path.

### Engine
- **Assets read directly from the APK (AAssetManager).** Profiles, the spectral upsampling LUT,
  and neutral print filters are now read straight from the packaged assets via `AAssetManager`,
  so the app no longer extracts the ~17 MB `spektra/` tree to internal storage on first launch
  (faster first run, no duplicate on-device copy). The on-disk path is preserved as a fallback;
  all Android-only code is `#ifdef __ANDROID__`-guarded so the host parity build is unchanged.
- **Enlarger 3D-LUT acceleration wired (`use_enlarger_lut`).** The print-expose spectral integral
  can now be PCHIP-interpolated through a per-channel 3D LUT (the print-side analogue of the
  scanner LUT), mirroring the spektrafilm oracle. Opt-in and **default-off**, so the default and
  export renders stay bit-exact; the new `test_enlarger_lut_e2e` gates it in CI. This was the last
  reserved engine LUT flag.

### Docs / quality
- Preset count corrected to **21** (the "Neutral (Adobe-like)" preset is now documented), AUDIT
  refreshed to current truth, and an on-device v0.7.0 re-validation recorded (full-res export with
  no OOM, presets re-render, rotate→export dimension swap).

## v0.6.x — RAW export out-of-memory fix 🧠

Device-confirmed fix for the OutOfMemoryError on loading/exporting large RAW/DNG files
(reproduced on a real Galaxy S25, Android 16). No change to the bit-exact render/export result.

### Fixed
- **Full-resolution RAW + engine buffers moved off the ART managed heap.** A full-res decoded
  linear float buffer is ~140 MB; on Android `ByteBuffer.allocateDirect` is a non-movable `byte[]`
  on the ~256 MB managed heap, so the full-res RAW input plus the engine's equally-large output
  could not coexist there and OOMed on export. Following Lightroom, those large buffers are now
  allocated natively (`malloc` + `NewDirectByteBuffer`) and reclaimed explicitly via
  `AutoCloseable` (`LinearImage`/`SimResult`), keeping the full-res pixels off the managed heap.
- Supporting work: file-descriptor RAW decode, an opt-in half-size decode + OOM-retry ladder for
  borderline-memory devices, and direct-buffer file fallbacks.

## v0.5.0 — Lightroom-feel editor wave ✨

A usability/feel pass informed by a deep reverse-engineering study of Lightroom mobile, plus
the Android 15 compatibility + full-resolution export fixes.

### Editor
- **Progressive preview** — slider edits now paint a fast coarse pass first, then refine to full
  resolution, so tuning feels immediate instead of waiting one full render per change. The coarse
  source is decoded separately so it never evicts the cached full-res proxy that look-edits reuse.
- **Slider haptics** — a light tactile tick when a slider drag settles.
- **Double-tap to reset a slider** — double-tap any value pill to snap that control back to its
  neutral default (with a haptic), Lightroom-style. Wired across all 50 single-value sliders.
- **Editor coach marks** — a one-time tip overlay (tap-a-category / before-after / 100% inspect /
  pinch-zoom) the first time the editor opens.
- **Sticky adjustment category** — the open adjustment section now survives a trip to Settings/
  About and back, so you return to where you were editing.
- **GPU preview (beta, opt-in)** — Settings → Experimental adds a GPU LUT preview path (renders the
  live preview by GPU-sampling a 3D LUT of the current look). Default OFF; export and the bit-exact
  film core are unaffected; grain/halation and zoom/compare are not on this path yet.

### Research / docs
- `docs/RESEARCH_LENS_BOKEH.md`, `docs/RESEARCH_FILM_CHARACTER.md`, `docs/IMPROVEMENT_BACKLOG.md`,
  `docs/ENGINE_WIRING_PLAN.md` — a reverse-engineering + film-imaging research wave guiding the
  next feature cycle (masking/local adjust, tone curve, color grading, depth-aware bokeh, lens/
  scatter character). Design studies only; no behavior change.

### Fixes
- **16 KB page-size compatibility (Android 15)** — the app now loads on devices with a 16 KB
  memory page size. Two changes were required: (1) the native libraries we build
  (`libspektra`, `libsfraw`, `libsftiff`, `libsfpng`) are now linked with 16 KB-aligned
  `PT_LOAD` segments — the build moved to **NDK r27** (16 KB by default) and each `CMakeLists`
  also pins `-Wl,-z,max-page-size=16384`; and (2) the APK now uses **build-tools 35**, whose
  `zipalign -P 16` page-aligns the (uncompressed) bundled `.so` to 16 KB offsets in the zip —
  without this the already-16 KB-aligned prebuilt libs (`libc++_shared`,
  `libdatastore_shared_counter`, `libandroidx.graphics.path`) still failed to map. A CI guard
  (`Verify 16 KB page compatibility`) asserts both conditions on every build. 32-bit
  `armeabi-v7a` is exempt (16 KB pages are a 64-bit-only feature).
- **Full-resolution export** — exports were silently capped at the 2048 px interactive-preview
  edge, so e.g. a 12 MP photo exported at ~3 MP. The final export render now uses the full
  source resolution (`EXPORT_MAX_EDGE_PX`); the 2048 px cap stays only for the live preview /
  magnifier. (On-device verification: issue #5 report.)

### Performance (M6)
- **Multithreaded full-res render** — the engine's per-pixel hot loops (`expose`
  spectral upsampling, `scan` density→RGB, `print_expose`) now run across all CPU
  cores via a deterministic fork-join helper (`kernels/parallel`). The image range
  is split into contiguous, disjoint pixel chunks whose boundaries depend only on
  (pixel-count, worker-count), so the output is **byte-identical regardless of
  thread count** — the bit-exact parity gate is preserved. Measured ~3.2× faster on
  a 12 MP scan on a 4-core host; larger gains on 6–8 core phones. Stochastic grain
  and the spatial blurs stay serial (grain walks a seeded RNG in pixel order). Worker
  count follows the core count, overridable via the `SPK_NUM_THREADS` env var; small
  previews fall back to serial below an 8192-pixel-per-worker floor.
- New `tests/test_parallel` gate asserts 1-thread vs 8-thread output is byte-identical
  for the scan route, the print route, and the grain+halation branch; the full
  `engine-parity` suite also runs multithreaded in CI.
- **Vector `exp10` SIMD** (`kernels/exp10.h`) replaces the `pow(10,−spectral)` bottleneck in
  the scan/print spectral integrals; lowers to NEON `fmla v.2d` on arm64, byte-identical at the
  float32 output (goldens unchanged).

### Testing & CI
- **First JVM unit tests** (`:app:testDebugUnitTest`) — `EditHistoryTest` covers the undo/redo
  store (push/undo/redo, redo-branch invalidation, cap eviction, clear, rotation), and
  `PresetsRoundTripTest` covers the non-destructive recipe layer (serialize → parse → decode
  preserves the editing state; missing keys keep defaults; re-serialization is idempotent). Both
  run on the plain JVM (no device) and are gated in the `android` CI job.
- **More parity gates** — `test_output_spaces` (all six output color spaces, not just sRGB) and
  `test_lensblur` (camera/scanner lens-blur spatial parity) are now in the `engine-parity` CI job.

## v0.4.0 — usability, performance & undo/redo ✨

Builds directly on the v0.3.0 engine/export foundation with an editor-usability overhaul, a
performance pass that keeps slider edits instant, in-session undo/redo, and the **Spektrafilm**
rebrand (display name only — package `com.spectrafilm.app` and the engine are unchanged).

### Rebrand
- **App display name is now "Spektrafilm"** across the UI, docs, Gradle, CI, and source headers.
  The application ID (`com.spectrafilm.app`), repository, and bit-exact engine are unchanged, so
  the rebrand carries no signing or compatibility impact.

### Editor usability
- **Open-photo button fixed** — the picker reliably opens from the editor.
- **Interactive crop overlay** — drag-to-adjust crop handles drawn over the live preview
  (replaces the previous numeric-only crop).
- **Histogram over preview** — the histogram now overlays the preview canvas for at-a-glance
  exposure/tonal reading while editing.
- **Reordered category bar** + **tooltips** on the category icons for discoverability.
- **Camera & scanner lens-blur controls un-gated** — both are now adjustable from the UI.
- **In-app "How to use" guide** (`HowToUseScreen`) surfaced from both About and the Welcome
  screen.

### Performance
- **Decoded-source proxy cache** (`DecodedSourceCache`) — the decoded RAW/photo proxy is cached
  so look-parameter edits (sliders, presets) re-render without re-decoding the source, keeping
  interaction responsive. Cache invalidates correctly on source change, white-balance, and
  rotation.
- **Opt-in half-size RAW decode** (`lib:libraw`) — a `halfSize` proxy-decode option that caps
  peak memory on large RAW/DNG. Default remains full-resolution; export is unaffected.

### Editing
- **In-session undo/redo with edit history** (`EditHistory.kt`) — top-bar Undo/Redo step through
  your edits, reusing the existing `Presets` JSON snapshots (rotation-aware). Edits are debounced
  so one drag is one undo step; the history clears on source change.

## v0.3.0 — Lightroom-style redesign, new engine stages, export upgrade 🎛️

Lightroom-style UI redesign, new engine stages, and a major export/import upgrade.

### Engine & pipeline
- **Auto-exposure stage (bit-exact, #6)** — all 7 metering patterns (center-weighted, spot,
  matrix, and 4 more) ported and parity-gated (`scan_portra_autoexp` golden). JNI now forwards
  `auto_exposure_method`, making every pattern selectable from the app.
- **Diffusion-filter stage (bit-exact, #6)** — spatial diffusion filters (halation/scatter
  coupling, DIR diffusion) ported and gated (`diffusion_bpm` golden).
- **Print path proven on all film/paper pairs** — native `print_digest` resolves neutral dichroic
  CC values + midgray exposure from `neutral_print_filters.json` (no longer baked for specific
  pairs). Proven end-to-end on a second pair via new `print_ektar` golden; both `print_portra`
  and `print_ektar` parity tests pass. Any profile combination is now valid.
- **Qualified DEFLATE DNG subset (`lib:libraw`)** — `USE_ZLIB` + NDK libz enable
  Compression 8 with `SampleFormat=3` floating-point data. Integer/linear Compression 8 and
  tag `0x80B2` return typed `DEFLATE_DNG` fallback; model-level Expert RAW support is not claimed.
  Adds structured `DecodeStatus` / `RawDecodeException` propagation and the DNG sniffer.

### New native modules
- **`lib:tiffwriter`** (`libsftiff`) — hand-rolled 16-bit baseline TIFF writer with ICC + EXIF;
  wired live into the export pipeline.
- **`lib:pngwriter`** (`libsfpng`) — 16-bit PNG writer with zlib/deflate + iCCP; built and
  host-tested. Not yet wired into the export UI (in progress).

### App features
- **16-bit TIFF export** — live option in the export sheet, backed by `lib:tiffwriter`.
- **Lightroom-style Auto-exposure control** — "Auto" button is opt-in (default OFF); expands
  to a metering-method popup with adaptive above/below anchoring and tap-outside dismiss.
- **Profile-curve browser** — dedicated screen to browse film/paper density curves.
- **Non-destructive recipe/sidecar layer** — edits are stored as a `SpektraParams` sidecar
  keyed to the source; original RAW is untouched; re-renders on open/export.
- **Engine/render status pill** — persistent readout showing decoding / rendering / exporting /
  error / last-render-ms on the preview canvas.
- **Source EXIF copy on export** — camera/lens/exposure/date EXIF from the source image is
  copied into exported JPEGs. **GPS/location is opt-in** (Settings → "Preserve location",
  default OFF/stripped) so shared images don't leak location by default.
- **Google Ultra HDR export** — exports a gain-map JPEG Ultra HDR when the device supports it.

### Major UI redesign (Lightroom-style)
- **Edge-to-edge full screen** — no Scaffold / ModalBottomSheet; root `Column` layout.
- **Pinned preview** (`weight(1f)`, near-black, fit) with a **90° rotate button** applied via
  the single `loadSource()` decode path (preview + export + magnifier all rotate together).
- **Horizontal scrollable bottom category bar** — custom hand-drawn `SpectraIcons` (12
  categories + gear / "?" / rotate), spring overscroll, sliding indicator,
  `navigationBarsPadding` for gesture-safe operation.
- **Inline `AnimatedVisibility` adjustment panel** between the preview and the category bar
  (replaces modal bottom sheets).
- **Back → previous screen**; **double-back-to-exit** with a one-time DataStore-persisted
  hint toast.
- Settings → gear icon, About → "?" icon.

### Quality & CI
- Crop, auto-exposure, diffusion (incl. full-pipeline + matrix-metering), lens-blur,
  `print_ektar`, and LUT-accel parity tests gated in the `engine-parity` CI job.
- `android-emulator` KVM smoke job added but gated to manual `workflow_dispatch` (hosted
  runners have no `/dev/kvm`; needs runner-level fix before it can run automatically).
- `tools/device_smoke_test.sh` — one-command on-device verification for the maintainer.

### Security hardening (from a pre-release review)
- Reject >2 GiB before `ByteBuffer.allocateDirect((jint))` in the RAW-decode and engine-output
  JNI paths (prevents `jint` truncation → heap overflow). Added direct-buffer capacity checks to
  the TIFF/PNG writer JNI and a 32-bit-ABI overflow guard to the PNG writer.
- GPS-on-export is now opt-in (see above).
- **Release note:** the `dist/` APK is **debug-signed** (fallback) — the maintainer must rebuild
  with a real release keystore before publishing. LibRaw decode paths should be fuzzed pre-release.

*Film modeling powered by [spektrafilm](https://github.com/andreavolpato/spektrafilm).*

---

## v0.2.0 — in development 🎛️

Turning the engine into a real, playable tool.

- **Full parameter surface wired through** — every `SpektraParams` field (camera, enlarger,
  scanner, grain, halation, DIR couplers, glare, IO, settings) now reaches the engine; defaults
  stay bit-exact (parity preserved), and edits measurably change the render.
- **RAW/DNG import** via LibRaw (`libsfraw.so`, all ABIs) → linear ProPhoto after an ACES intermediate, plus an sRGB photo
  picker (→ProPhoto) and the synthetic demo image.
- **Full GUI organized exactly like the spektrafilm desktop GUI** — Input · Import Raw ·
  Simulation · Grain · Preflash · Halation · Couplers · Glare · Experimental · Display —
  ImageToolbox-styled collapsible cards + sliders, with a debounced live preview.
- **Presets:** save / apply / delete and **import / export** as JSON, plus **20 built-in
  researched presets** (portrait, landscape, slide/chrome, cinema, low-light, nostalgic).
- **Film/print-stock catalog** — friendly names grouped by category (negative / slide /
  motion-picture / print film / paper) with ISO · balance · era · character.
- **Custom adaptive app icon** (35 mm film frame + spectral strip; Material You monochrome).
- **Export mask** — a full-screen overlay during the full-resolution render → gallery save.
- **Crop / resize geometry stage ported** (bit-exact) — the previously-inert `IOParams` crop
  (`crop`, `crop_center`, `crop_size`) and cubic `upscale_factor` now run up front in both the
  scan and print routes, matching the spektrafilm `_preprocess` step. Defaults are a strict
  no-op (parity preserved); a new `scan_portra_crop` golden gates the non-default path.
  (Downscale `upscale_factor < 1` AA is a documented follow-up.)
- **RAW white-balance UI** — Temperature/Tint sliders + reset-to-as-shot, shown only for
  RAW/DNG sources and wired to the existing LibRaw decoder so changing WB re-decodes the
  preview. Default (as-shot) decode unchanged.

## v0.1.0 — first release 🎞️

The complete **spektrafilm** spectral film-simulation engine, ported to native C++ and running
on Android. Dedicated to the [pixls.us](https://pixls.us) community.

### Engine (native C++ / NDK, bit-exact vs the original)
- Spectral upsampling (Hanatos2025), filming (expose → develop), **DIR couplers**
  (pointwise + spatial diffusion), printing (enlarger + dichroic Y/M/C filters, **all 28
  film/paper profiles** via a native neutral-filter + midgray digest), scanning
  (spectral → XYZ → RGB + unsharp + CCTF).
- **Halation**, in-emulsion scatter, and **film grain** (Poisson-binomial particle model with
  sublayers + micro-structure, statistically matched).
- **6 output color spaces:** sRGB, Adobe RGB, ProPhoto, Rec.2020, ACES2065-1, linear sRGB.
- `spk_simulate` (both routes) exposed through a C API + **JNI bridge**; `libspektra.so` for
  arm64-v8a / armeabi-v7a / x86_64.

### App
- Jetpack Compose UI: film/print profile pickers, scan-vs-print toggle, exposure, live render.
- 28 profiles + spectral LUTs bundled (~17 MB); assets extracted on first run.

### Quality
- Parity-first port: gated stage-by-stage against the live Python engine (golden vectors).
- CI builds `libspektra.so`, runs the engine parity tests, and assembles the APK on every push.

### Known next steps
- On-device RAW/DNG import (LibRaw module scaffolded).
- Non-destructive recipe/preset editing; richer editing UI.

**APK:** see the [GitHub Releases](https://github.com/thetechgeekko/Spektrafilm-android/releases) page (min Android 7.0). *(Historical `dist/`
APKs were removed from the repo — they were stale, 16 KB-page-misaligned and debug-signed.)*
