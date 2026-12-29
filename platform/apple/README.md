# Argentroom for iPhone and iPad — native development preview

This is the native SwiftUI/UIKit/AVFoundation application, not an Android
compatibility layer. It shares the canonical film resources, LibRaw and C++
spectral renderer with Android. It supports genuine RAW import from Files,
local photo access, private originals, scene-linear non-destructive processing,
on-device JPEG export, and a versioned portable darkroom project. Native
viewfinder format selection and high-resolution export are capability- and
memory-bounded; physical camera validation is still required.

The iPad workspace adapts to portrait, landscape and compact windows, preserving
one editing state. Its contact sheet uses real same-original film renders,
an adjustable visual comparison loupe and explicit application of a selected
film. The print highlight expansion control uses the actual selected paper's
optical table, not display HDR; reversal and unsupported silver paper routes
do not activate it. Earlier native recipes without that field remain off. These are preview prints, not full-resolution final exports.

## Native 1.5 preview
Short iPad windows now select the compact workspace instead of forcing the
full-height iPad inspector. The phone/tablet camera uses one AVFoundation
finder and a responsive settings pane with a persistent shutter in landscape
and short windows. These controls do not modify the sensor request or image
render. The 2.0.0/49 build is separate from the existing 1.4.8 public native
Beta and is not a signed installable app unless actual provisioning and
device checks are complete.

## Build

Use Apple Xcode with the iOS 17 or later SDK, XcodeGen, CMake, Ninja and Python 3.
From repository root, run:

    bash platform/apple/prepare-assets.sh
    bash platform/apple/build-native.sh
    cd platform/apple
    xcodegen generate

Open Argentroom.xcodeproj, select an iPhone/iPad simulator and build the
Argentroom scheme. The native build targets arm64 Apple Silicon simulator and
arm64 device SDKs. A generic device archive built with
CODE_SIGNING_ALLOWED=NO is an **unsigned development artifact**, not a directly
installable app. Use your own authorized provisioning and signing before
installing it on a physical device. Do not put signing credentials in this
repository.

## Evidence and limits

The separate native development branch CI performs actual iPhone/iPad simulator
tests and an unsigned arm64 device archive. Its fixtures are pinned to public
CC0 camera files, downloaded only during tests. Verified sample support is not a
promise of every camera, compression, transfer function or future phone.
These are distinct limits, not sensor resolutions:

- The interactive editor requests a 2 MP / 1,700-pixel-edge RAW proxy
  (contact-sheet proofs request 0.3 MP). Its actual grid may be smaller.
  A deep crop can require a larger uncropped working grid, with the normal
  half-size fallback only on a typed full-decode memory rejection.
- The ordinary export controls offer 3, 6 or 12 MP **scene** pixel ceilings.
  Export independently decodes the original; it does not enlarge the proxy.
  Physical film edges can enlarge the final canvas, which currently has a
  separate 24 million-pixel hard limit.
- LibRaw input admission uses half the process's current available memory,
  bounded to 1,400 MiB (at least 352 MiB). Original sensor geometry can still
  exceed this limit even when the requested output is only 3 MP. It is not
  a promise of successful full-resolution rendering, 24 MP export, or support
  for every 50/60 MP input on a particular iPhone or iPad.
- A previously recorded 24 MP project output ceiling is accepted by project
  storage for compatibility; it is not an offered current standard export
  option. Preserve the original project and choose a supported smaller export
  target if necessary. No ordinary export setting alters the source RAW bytes,
  and the original portable project/source identity is separate from its proxy.
Camera sensor capabilities, memory/thermal limits, frame rate and absolute
film-color accuracy on physical devices remain unverified.

The Android formal release remains the authoritative installable APK. This
preview must not be distributed as a signed iOS release accidentally.


### iPadOS 26 actual window and camera interruption checks

The SwiftUI scene uses the available safe-area window geometry, not the screen
model. Device rotation and the resizable inspector tests cover responsive
layout, not a real system window drag. For a separately installed, permitted
preview on iPadOS 26 with windowing enabled, use the existing CC0 Sony A7 III
Files fixture or your own RAW.

1. Open the RAW with Files, set a visible film, exposure and optional crop,
   and start a before/after comparison. In a large landscape window, record
   the film/recipe and actual image geometry.
2. Without rotating or relaunching the device, use the system bottom-right
   resize handle to reduce the active app below the wide layout threshold,
   then enlarge it again. Check that the single-column film selector works,
   the selected recipe and comparison still refer to the same original,
   no original is overwritten, and the saved inspector width is restored
   when possible. Verify keyboard search independently; do not replace these
   checks with an orientation-only test.
3. Open the actual camera. If AVFoundation permits multitasking camera access,
   the camera may keep working. Otherwise open another foreground window and
   check that the shutter, focus/exposure and format controls are disabled
   during the genuine system interruption, the pause reason is displayed,
   and the existing film/RAW format is not silently replaced. A delivered
   in-flight original must still appear in Originals with matching bytes.
   Close the other window and confirm the shutter becomes available only
   when the session actually resumes. Dismissing the camera must stop it
   and no new shutter or resume is allowed after dismissal.
4. Repeat with a temporary camera conflict or actual OS interruption where
   feasible. A runtime failure requires explicit retry unless a genuine
   media-services reset allows the documented one automatic restart.
   Do not manufacture an interruption or call a no-camera simulator a
   physical camera test.

References: [iPad window geometry and multitasking](https://developer.apple.com/documentation/uikit/multitasking-on-ipad-mac-and-apple-vision-pro),
[AVFoundation multitasking access](https://developer.apple.com/documentation/avfoundation/avcapturesession/ismultitaskingcameraaccessenabled),
[session interruptions](https://developer.apple.com/documentation/avfoundation/avcapturesession/wasinterruptednotification),
and [runtime errors](https://developer.apple.com/documentation/avfoundation/avcapturesession/runtimeerrornotification).
These are device acceptance instructions, not a claim that window dragging,
physical camera interruption, signing, or sideloading has passed.
