# Argentroom architecture

Argentroom is one primary Android app module (`app/`) on top of a native film engine
(`engine/spektra-core`) and three small native libraries (`lib/libraw`, `lib/pngwriter`,
`lib/tiffwriter`). This page is the map: where each concern lives and which way dependencies
point. When you add a file, put it in the package whose one-line job it shares.

## Layers

```
app shell (com.argentroom.app)          MainActivity, AppContainer, AppRoot/AppHost, routes
   |
features   editor  camera  library  settings  diagnostics  update
   |          \       |       /
domain     look (film, print, params, presets, recipes, rebate)   export (encode, files, gain map)
   |                         \                     /
render     render (engine bridge, previews, caches, GPU memory)   source (decode, RAW, access)
   |
ui         ui (theme, widgets, symbols) and silverphase (Silverphase design system, motion)
   |
engine     engine/spektra-core: SpektraEngine (Kotlin JNI facade) -> C++ pipeline -> Vulkan
```

Arrows point down: a feature may use the layers below it, never a sibling feature's screens.
`editor` and `camera` both reach the engine only through `render` and `look`.

## 从哪里开始 · Android developer map

The Android entry points are [the finder](../app/src/main/java/com/argentroom/app/camera/SpCameraScreen.kt) and [the editor](../app/src/main/java/com/argentroom/app/editor/EditorScreen.kt). Directories below them group files by ownership, **not by Kotlin visibility**. Existing package/JVM names stay stable for saved state, instrumentation and shrinker rules.

| When changing… | Start here (relative to `app/src/main/java/com/argentroom/app/`) |
|---|---|
| Lens choices, zoom anchors, switch evidence | `camera/optics/`; CameraX surface/session binding and per-binding observer lifetime in `camera/binding/` (`FinderHardwareInventory` owns cold capability reads; replacing the provider clears old evidence immediately), Camera2 viewport + capture controller in `camera/native/` |
| Shutter, save, or an unprocessed original | `camera/capture/` → `camera/archive/`; development and publication in `camera/development/` |
| A finder button or light meter | `camera/ui/` (`FinderSettingsMenus`, `FinderShutterDock`, `FinderFilmRollBank`, `FinderLensSelector`; `FinderChromePresentation` owns rotation, hints and the accepted-frame display), `camera/metering/` |
| A finder recovery message, RAW/print pixel estimate, or output settings receipt | `camera/ui/FinderRecoveryNotice.kt` chooses one recovery action; `FinderCaptureReadout.kt` and `CameraOutputReceipt.kt` describe the selected capture, not a saved photograph. They do not change sensor or shutter policy. |
| Edit state, undo or reopening a photo | `editor/session/` (`EditorHistoryNavigation` owns undo/redo/timeline gestures across all entry points); screen-owned lifecycle and view models at the editor root. `editor/ui/EditorStageHost.kt` keeps the instrument panel stable without freezing its exposure-meter input at the first preview |
| Film/paper selection or measuring latitude | `editor/materials/`; `editor/metering/EditorExposureMeter.kt` owns changing metering modes and accepting a result only for the active original and edit. |
| Crop, comparison, visual proof, export | `editor/geometry/`, `editor/preview/`, `editor/export/`; layout and tools in `editor/ui/` |
| Film data, recipes or framing | `look/catalog/` finds a stock or paper; `look/color/` controls the photographic tone; `look/parameters/` owns parameter state and limits; `look/frame/` draws a border; `look/presets/` saves or loads a recipe. |
| Output looks wrong versus never arrives | `export/OutputDescriptor.kt` is the public output contract; `export/encode/` is colour, EXIF and HDR; `export/pipeline/` owns the explicit export, cancellation and gallery publication; `export/cache/` is disposable reuse only; `export/ui/` displays real progress; `export/proof/` reads export evidence. |
| Input, preview, GPU or background CPU | `render/input/` normalizes decoded pixels; `render/preview/` publishes the view; `render/engine/` owns the native bridge and memory; `render/cache/` holds reusable results. Manual capture or export must never depend on speculative rendering. |
| Library albums, grid or photo viewing | `library/albums/`, `library/grid/`, `library/viewer/`. Queries, selection persistence and thumbnail ownership belong in `library/data/`. |
| Buttons, animation, optics or film surfaces | `silverphase/design/` defines shared feedback and motion; `controls/` holds rulers and optical controls; `layout/` composes panes; `optics/` draws the dock and loupe; `stock/` and `print/` are film and paper specific. |
| Settings page or update affordance | `settings/SettingsScreen.kt` arranges destinations, `settings/updates/` owns release/install actions, `settings/output/` owns export and development defaults, and `settings/ui/` provides reusable, accessible rows. |
| Regression tests versus a product build | [QA checkout and gates](../qa/README.md); do not put fixtures or workstation scripts in app production sources. |

## Packages

| Package | Job |
|---|---|
| `com.argentroom.app` | App shell only: activity, DI container, navigation routes, launcher shortcuts, the atomic JSON store. |
| `.ui` | App-wide design primitives: theme, widgets, Material Symbols, dropdowns, sliders, adaptive panes. |
| `.silverphase` | The Silverphase v1.2.5 design system and motion port (cards, panels, SpMotion, haptics). |
| `.look` | What a picture looks like: parameter state and groups, film/print catalog and stock previews, Silverphase print pairing (`SilverPrint`), curves, colour grade, white balance, presets, recipes, film rebate and captions. |
| `.render` | Talking to the engine: `EngineHolder`, the image pipeline, display packing, GPU LUT preview, render caches and publication gates, prerender, ROI/zoom, memory budget. |
| `.source` | Getting pixels in: source access and grants, decoding, RAW (LibRaw), MCRAW, shared-file copies, GPS access. |
| `.export` | Getting pixels out: export runtime and foreground service, progress model, transaction and cache, EXIF, Ultra HDR gain map, output colour/CCTF/sharpening, batch and gallery export, CLF/LUT writer. |
| `.editor` | The editor screen and its session: view models, panels, tools, history, overlays, the editor's export glue. |
| `.camera` | CameraX/Camera2 finder, explicit physical routes, capture, development and original archive. |
| `.masks` | Local masks and their compositor. |
| `.library` | Library, albums, phone gallery, viewer, slideshow, versions. |
| `.settings` | Settings, About (with the open-source component list), help, language, welcome. |
| `.diagnostics` | Crash capture, the persistent event log, Android exit history, device/GPU summary, the report export, the narrow in-process observations needed to test the actual minified release (Ticket139*). The large fixed-parameter oracle lives only in `app/src/verification/kotlin` and is shared by host and device tests. |
| `.update` | Release checks, verified APK downloads and installation hand-off; only the direct-release variant enables network updates. |

## Engine

`engine/spektra-core/src/main/cpp` is organised by pipeline stage, mirroring upstream
spektrafilm: `runtime/stages/{filming,printing,scanning}.cpp` drive the stages, `model/`
holds the physical models (couplers, diffusion, grain), `kernels/` the CPU kernels, `gpu/`
the Vulkan compute path (`vulkan_compute.cpp` + `*.comp` shaders) and `runtime/` timing and
memory budget. Every GPU kernel has a CPU fallback with the same numerics; a fallback is logged
with its reason and shows in the stage-timing line in the diagnostics report.

## Rules that keep it clean

1. One file, one job; a file past ~800 lines is a split candidate.
2. Film behaviour follows upstream spektrafilm / Silverphase exactly; app-side additions are
   named as such in the code and never alter the upstream numerics.
3. Diagnostics go through `Diag` (logcat + the persistent event log), never `Log` directly.
4. When moving a class, update its imports, manifest entries, and any references in
   `proguard-rules.pro`. Check the release build for renamed JNI and reflection targets.

Portable test source is versioned outside the product tree; see [QA workflows](../qa/README.md). Product tools and the native source needed to qualify an actual ARM64 APK remain with the product.
