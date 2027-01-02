# Continuous zoom across optical route negotiation / 跨镜头连续变焦

Two source-level problems were identified in the camera gesture paths:
1. A finder pinch invokes `FinderAutoZoom.begin()` on every scale-factor
   callback. Previously every call discarded the one-alternate-route
   budget, so an outstanding same-finger move could re-arm a previously
   exhausted optical bind. `begin()` is now idempotent until that gesture
   ends. A later explicit gesture or shortcut can still try the sensor.
2. The Compose zoom roll keyed its pointer coroutine by current track,
   observed low/high and width. An actual newly bound lens can report a
   narrower (or wider) range and different shortcuts while the finger is
   still down; changing these keys cancelled the recognizer. This also
   reset the accumulated drag intent, potentially leaving a partial zoom.
   Dynamic range/anchors/scale are now current data, not the identity of
   the user's touch. Rebase the accumulated logarithmic target only to
   the new available limits, never back to an asynchronously lagging
   `ZoomState`. Actual commands remain clamped to the current verified
   route. A disabled or removed finder, a different pinned module or RTL
   direction change still cancels input; a canceled gesture cannot commit
   an optical shortcut.

Sources studied:
- [Official Compose pointerInput API](https://developer.android.com/reference/kotlin/androidx/compose/ui/input/pointer/pointerInput.modifier):
  changing keys restarts an active coroutine; `rememberUpdatedState` is
  appropriate for data that must refresh without replacing touch ownership.
- [CameraX CameraControl API](https://developer.android.com/reference/androidx/camera/core/CameraControl):
  zoom requests apply asynchronously and can be superseded. Requested
  targets are not physical-camera confirmation.
- [Google Jetpack Camera App, ZoomControllerImpl at 705b84d](https://github.com/google/jetpack-camera-app/blob/705b84dfb6508ca39fb6a0583e106602c552de91/ui/controller/impl/src/main/java/com/google/jetpackcamera/ui/controller/impl/ZoomControllerImpl.kt)
  and [its request conflation test](https://github.com/google/jetpack-camera-app/blob/705b84dfb6508ca39fb6a0583e106602c552de91/ui/controller/impl/src/test/java/com/google/jetpackcamera/ui/controller/impl/ZoomControllerImplTest.kt):
  use the latest pending absolute target per owner. Argentroom already
  coalesces CameraControl commands; this implementation preserves that
  behavior and corrects the independent UI gesture lifetime in our own
  logarithmic dial. No external implementation code imported.

Focused QA includes multiple pinch moves following a positively exhausted
route, range narrowing and immediate reversal, new range/anchor data
during an actual Compose pointer-down, starting from a displayed pending
target, and a genuine input-disable cancellation. These are JVM and
Robolectric input/route-state tests with illustrative public hardware
records; no Xiaomi or other physical HAL behavior or device frame rate
is claimed. RAW source/geometry checks and one-shutter behavior are
unchanged.
