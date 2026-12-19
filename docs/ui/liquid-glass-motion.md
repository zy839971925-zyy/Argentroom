# Liquid Glass: a shared elastic surface

**Use it:** Settings → Interface style → Liquid Glass. Material Design is still
the default; existing Glass users keep the same setting. There is no extra mode
or change to stored recipes. Reduce motion and Reduce transparency stay separate.

## What to look at

| Try | Expected behavior |
|---|---|
| Camera tool bank, portrait and landscape | Press an icon beside another one. The two glass bodies briefly join across the narrow gap. The icon and its target do not slide. A gap between groups does not join. Long-press and camera shutter behavior remain separate. |
| Camera → editor; save, menu, undo, history and compare | Distinct actions retain their labels, click targets, enabled states and existing long presses. A real finger tap can finish its small crest on release. Cancelling retreats without dispatching a click or producing a second crest. |
| Library and process navigation | Only the lens stretches, not the tab text or hit area. Hold and pull to another page, then release; the destination is committed on release. Ordinary taps, large-text scrolling, keyboard/TalkBack and right-to-left order remain available. |
| Film browser and presets | Film tools have the same shared surface; selectable swatches show a separate selection tint, independent of press. Focus uses a visible rim without changing which material is selected. |
| Export | Fast/Exact, confirm and the preset/menu action remain separate, labelled controls. The glass does not block opening the panel; confirmation still uses the prior export timing fix. Output format, resolution, original file and progress are not handled by glass. |
| Settings | A switch deforms as it travels without adding a second accessible control. Switching to Material restores the native Material branch. |
| Reduce motion / Reduce transparency | No moving fusion when motion is reduced; static press/focus cues remain. Reducing transparency uses solid dark backing and stronger edges without turning off the press geometry. |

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
  Argentroom listens to existing, identity-matched PressInteractions. It
  does not listen for a second tap or change the normal click/long-click
  and selection recognizers. Geometry is independent of dispatch. Pickers
  and docks retain the app's release-based PageSpring.
* [Local optical rim](https://github.com/chen08209/prism_ui/blob/56c7cded544e94a50071433107fa3757db9b00b3/lib/liquid_glass.dart):
  Prism keeps lenses local, with directional shoulder, edge and touch
  response. Argentroom has one bounded display-list sample in its existing
  hardware-eligible navigation lens, a flat interior for legibility and
  opposed cool/warm edge light. Button banks use a single composed **vector
  glass** surface; this is not live camera/bitmap refraction. The film and
  camera buffers never feed it. Edge paths are cached by layout; only the
  current lift and selection are read in paint. No ticker is active at rest.
* [Sheet surface and transitions](https://github.com/chen08209/prism_ui/blob/56c7cded544e94a50071433107fa3757db9b00b3/lib/open_container.dart):
  The shell, clip and opacity act as one object. Argentroom maintains the
  existing interruptible origin/velocity contract, with one continuous-corner
  glass path for clipping and rim; the Material round-rect branch is unchanged.

## Evidence and gates

* Pure Kotlin LiquidFusionGeometryTest: reach, cross-axis rejection,
  continuous narrowing, left/right symmetry, density, narrow/wide and vertical
  geometries, invalid/overshooting inputs. ARGB pixels are checked separately;
  math alone does not establish a visual effect.
* LiquidToolbarUiTest: Android API 35 / Compose / native graphics. Press a
  real 48dp target, inspect gap pixels before/after, assert target is still
  48dp and action is delivered once. Covers cancel, disable, style changes,
  reduced motion, and opaque vertical fallback.
* StudioLensPolicyTest remains authoritative for older devices, high contrast,
  bounded layer size, RTL and low-memory fallback.
* Before publication, check the table above on a physical Android device in
  both visual styles. Minimum matrix: portrait and landscape camera, gallery
  first import, edit/rotate and first Save at the user's chosen resolution,
  TalkBack or keyboard navigation, font size 200%, Reduce motion, and Reduce
  transparency. For optics, observe a hardware-eligible Android 13+ device;
  software/host rendering is not proof of AGSL or device frame rate.
