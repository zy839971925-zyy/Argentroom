# Liquid Glass: a shared elastic surface

**Use it:** Settings → Interface style → Liquid Glass (default) or Material 3.
Reduce motion and Reduce transparency remain independent controls.

## Decoupled capsule interaction & optics in 1.4.0

* **Strict ownership:** `GlassCapsuleState.kt` separates `selectedSlot`,
  `pressedSlot`, `hoveredSlot`, `isDragging`, and `dragLeftPx`. Fixed rails
  own pointer events exclusively via `dockInput` (never keyed on `selected`),
  while child slots provide keyboard focus and accessibility actions only.
  Per-slot press scale reads `pressedSlot` exclusively — never animated lens
  coverage — so tapping Right while Left is selected can never bounce Left.
* **Jitter-free tracking:** Entering horizontal drag anchors smoothly to the
  actually painted lens edge with monotonic C1 travel decay
  (`monotonicGripFactor`), eliminating the old V-shaped reversal cusp.
  Stationary micro-jitter is suppressed by `smoothVelocityStrain`, and
  persistent `Animatable`s survive rapid taps and mid-flight interruptions.
* **Glare-free continuous background refraction:** All bright white specular
  edge highlights and rim strokes on hold were removed in both AGSL shaders
  (`STUDIO_DOCK_OPTICS`, `CONTROL_OPTICS`) and vector fallbacks. The moving
  inner dome uses continuous spherical-cap refraction, subtle magnification,
  and delicate shoulder dispersion over the live `StudioDockStack` scene
  (enabled for both the floating Library dock and `SpProcessTabs`).

## Navigation in 1.3.13

The dock accepts a horizontal drag from touch down. The lens follows a
floating-point position while the destination index controls haptics and the
single selection on release. At a divider both neighbours share the tint.
The lens position follows touch directly. Its shape responds to speed and
braking, independently of the spring that moves the shell. A release in
motion can project by up to one more item on multi-page rails. Stopping
before release and switching between Simple and Pro both use the indicated
item. A scrolling rail reserves off-lens swipes for scrolling. A stationary hold still arms vertical access to hidden items.

Library and Settings follow the chosen appearance. The editor and camera
keep the entire workspace dark, including their menus and navigation.
Both materials share press, continuous drag, release and menu geometry.
In the Library, import sits beside the tabs. Only the narrow shoulder
transmits appreciable thumbnail detail. The label area has a dense backing.
The workspace switch shows both labels where they fit, preserving the compact
action for narrow windows. The two desks share the recipe and keep separate
per-stage inspector scroll positions for the current phone session.

## Matching the reference app

[FlClash](https://github.com/concord-net/FlClash/tree/75e06dad8d33cb9967868e1c9e45e313b7fc7b99)
pins Prism UI at 56c7cde. Its [proxies view](https://github.com/concord-net/FlClash/blob/75e06dad8d33cb9967868e1c9e45e313b7fc7b99/lib/views/proxies/proxies.dart)
passes items to the [overflow button](https://github.com/concord-net/FlClash/blob/75e06dad8d33cb9967868e1c9e45e313b7fc7b99/lib/ui/scaffold/scaffold_actions.dart).
The [home page](https://github.com/concord-net/FlClash/blob/75e06dad8d33cb9967868e1c9e45e313b7fc7b99/lib/pages/home.dart)
selects NavigationDock for the floating bar.

* [Popup motion](https://github.com/chen08209/prism_ui/blob/56c7cded544e94a50071433107fa3757db9b00b3/lib/popup.dart)
  informed the single contour, delayed corner transition and content reveal.
  In Compose, MenuDrop traces a short-lived smooth union from the button to
  the menu. The source toolbar and popup share progress. Blur applies only
  to the menu items on Android 12+ with transparency enabled.
* [Floating bar](https://github.com/chen08209/prism_ui/blob/56c7cded544e94a50071433107fa3757db9b00b3/lib/navigation_dock.dart)
  informed the independent lift, braking and travel behavior. The vector lens
  and the live Library shader share horizontal and vertical scale.

## What to look at

| Try | Expected behavior |
|---|---|
| Camera tool bank, portrait and landscape | Press an icon beside another one. The two glass bodies briefly join across the narrow gap. The icon and its target do not slide. A gap between groups does not join. Long-press and camera shutter behavior remain separate. |
| Camera → editor; save, menu, undo, history and compare | Distinct actions retain their labels, click targets, enabled states and existing long presses. A real finger tap can finish its small crest on release. Cancelling retreats without dispatching a click or producing a second crest. |
| Library and process navigation | The roomy Liquid Glass Library floats its navigation above the photo grid. Scroll visible photos underneath it and then hold and pull between pages. The lens and highlights follow, but the tab text and touch areas stay put. Releasing commits the destination. Selection mode and short windows use their own toolbar or the inline rail; the FAB stays clear. |
| Film browser and presets | Film tools have the same shared surface; selectable swatches show a separate selection tint, independent of press. Focus uses a visible rim without changing which material is selected. |
| Export | Fast/Exact, confirm and the preset/menu action remain separate, labelled controls. The glass does not block opening the panel; confirmation still uses the prior export timing fix. Output format, resolution, original file and progress are not handled by glass. |
| Settings | A switch deforms as it travels without adding a second accessible control. Material keeps the gesture and uses flat colour. |
| Reduce motion / Reduce transparency | No moving fusion when motion is reduced; static press/focus cues remain. Reducing transparency uses a solid backing in the chosen theme and stronger edges without turning off the press geometry. |

## Reference audit and native implementation

Reference: [Prism UI at 56c7cde](https://github.com/chen08209/prism_ui/tree/56c7cded544e94a50071433107fa3757db9b00b3).
The reviewed snapshot is GPLv3; its NOTICE separately identifies Apache-2.0,
MIT and BSD-3-Clause adaptations. No Prism source file, shader, glyph, texture
or runtime dependency is redistributed here. The native implementation reuses
Argentroom's own Compose UI and optical-rail infrastructure.

* [Shared outlines](https://github.com/chen08209/prism_ui/blob/56c7cded544e94a50071433107fa3757db9b00b3/lib/goo.dart):
  Prism registers known panes, changes the reach as they swell and paints a
  single outline around the result. Argentroom uses capped, cubic bridges from
  real target positions (including a transposed camera toolbar); unions
  contours before stroking. The shared path is only paint, not input.
* [Elastic press and dock](https://github.com/chen08209/prism_ui/blob/56c7cded544e94a50071433107fa3757db9b00b3/lib/navigation_dock.dart):
  Prism separates target identity from its moving skin and allows quick taps
  to reach a crest before settling. See also [crowded-dock target
  identity](https://github.com/chen08209/prism_ui/commit/4304610).
  Ordinary controls listen to existing, identity-matched PressInteractions.
  Glass page rails use one pointer owner, with separate keyboard and
  accessibility actions. PageSpring keeps selection release-based.
* [Shared backdrop capture](https://github.com/chen08209/prism_ui/blob/56c7cded544e94a50071433107fa3757db9b00b3/lib/liquid_glass_capture.dart):
  The Library captures a sibling Compose display list **before** drawing a
  dock. Only the clipped dock rectangle plus its optical shoulder becomes a
  filter target (at most 336 Ki pixels, about 1.31 MiB for one RGBA8 target).
  No screenshot, bitmap readback, full-window filter or camera frame copy.
  Drag position and tension bend the lookup; the background keeps scrolling
  while foreground labels are drawn once and never sampled. The selected
  capsule remains a separate vector lens. The editor rail, inline selectors,
  switches and numerical tracks can refract their own content in a local
  layer capped at 400,000 pixels per control. They never sample a preview,
  camera surface or photo. Material uses the same shapes with solid fills.
  Older APIs, software Canvas,
  oversized layers, low RAM, high contrast and reduced motion select the
  fallback. Selection bars and compact Library layouts do not capture.
  One pixel target bound is not a claim about total GPU memory or phone FPS.
* [Segmented control](https://github.com/chen08209/prism_ui/blob/56c7cded544e94a50071433107fa3757db9b00b3/lib/segmented_control.dart):
  Labels, selection geometry and actual targets are independent. The
  renderer sizes the aperture relative to the visible scroll viewport and
  maps resting focus in reading order (including RTL). Pull moves only paint.
* [Sheet surface and transitions](https://github.com/chen08209/prism_ui/blob/56c7cded544e94a50071433107fa3757db9b00b3/lib/open_container.dart):
  The shell, clip and opacity act as one object. Argentroom maintains the
  existing interruptible origin/velocity contract, with one continuous-corner
  glass path for clipping and rim; the Material round-rect branch is unchanged.

## Earlier validation and suggested device checks

The results below describe the 1.3.11 baseline. The 1.3.12 changes have
only been reviewed statically. They have no device timing or build results.

* Pure Kotlin LiquidFusionGeometryTest: reach, cross-axis rejection,
  continuous narrowing, left/right symmetry, density, narrow/wide and vertical
  geometries, invalid/overshooting inputs. ARGB pixels are checked separately;
  math alone does not establish a visual effect.
* LiquidToolbarUiTest: Android API 35 / Compose / native graphics. Press a
  real 48dp target, inspect gap pixels before/after, assert target is still
  48dp and action is delivered once. Covers cancel, disable, style changes,
  reduced motion, and opaque vertical fallback. Its editor case uses
  SpEditorTopBar's actual Save and overflow targets, checks pixels during a
  real press, checks unchanged nonoverlapping bounds, and dispatches the
  overflow through its accessibility action. The real Library tabs are also
  checked at 200% font scale in RTL with motion and transparency reduced.
* Secondary actions in quick help, the guide, legal notices, slideshow and
  the magnifier take the same Glass action skin while keeping their existing
  Material buttons, labels and callbacks.
* EditorColdSaveReadinessUiTest runs the actual editor-to-export-sheet entry
  in each style: Save is immediate, confirmation waits for preview, and only
  one export command is dispatched.
* StudioLensPolicyTest covers bounded dock layers, contact quantization and
  the older-device, high-contrast and low-memory policy.
* Draft validation compiled the whole ARM64 and Debug apps. The production
  optics shader displaced known colored pixel boundaries and left pixels
  outside the aperture transparent on the Android 35 emulator's hardware
  renderer. This is not a physical-device frame-rate measurement or proof
  of a complete Live Gallery and first-save journey.
* Before publication, check the table above on a physical Android device in
  both visual styles. Minimum matrix: portrait and landscape camera, gallery
  first import, edit/rotate and first Save at the user's chosen resolution,
  TalkBack or keyboard navigation, font size 200%, Reduce motion, and Reduce
  transparency. For optics, observe a hardware-eligible Android 13+ device;
  software/host rendering is not proof of AGSL or device frame rate.
