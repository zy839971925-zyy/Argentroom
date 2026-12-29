# Native physical optics (Android, opt-in preview)

Argentroom's normal CameraX camera retains its existing controls, capture and
compatibility behavior. The lens menu offers a separate **Native physical
optics** workbench on API 28+. The photographer chooses a rear sensor and RAW
or JPEG. This is a real live Camera2 session, not a shutter-only camera swap.

## Why use this separate path?

CameraX 1.6.2 filters its inventory, and its ordinary RAW+JPEG file writer does
not establish the exact child characteristics plus physical capture result
needed for a calibrated child DNG. A CameraManager logical device can expose
physical children unavailable as independently opened CameraDevices. Reading
a sensor's characteristics is not the same as being allowed to open it; an
advertised stream size is not proof that an actual two-output session is
accepted.

The native catalog directly uses CameraManager.getCameraIdList() and
CameraCharacteristics.getPhysicalCameraIds(). A direct listed ID may be
opened. A non-listed child may only use a public parent and pinned preview and
still OutputConfigurations. Aliases group only by identical Android sensor ID,
not marketing model, equivalent focal length or position. No Xiaomi or other
manufacturer-specific IDs are guessed.

A bounded negotiation tries a few alternative preview/still sizes and direct /
pinned routes for the **same sensor and chosen format**. Unknown or rejected
RAW stays RAW intent; choosing JPEG is a separate user action. Native RAW is
ordinary RAW_SENSOR16 with a regular 2x2 Bayer CFA, not packed RAW10/12, opaque
RAW, maximum pixel mode, CROPPED_RAW or a claim of a 50 MP mode.

## Session and original ownership

* CameraX and Camera2 have mutually exclusive owners. A live CameraX bind and
  pending CameraState.CLOSED callbacks are fenced before opening native
  Camera2. CameraDevice.onClosed plus completed image/writer ownership are
  required before restarting CameraX or opening the next native device.
* Both preview and still output are explicitly pinned to the same requested
  physical child, when using a public parent. The first preview result allows
  a normal native shutter independently of AF/AE convergence. An unavailable
  preview child result is shown honestly, not fabricated.
* A native RAW still owns only its actual RAW_SENSOR Image and same-request
  TotalCaptureResult. API 28-30's physicalCameraResults and API 31+'s
  physicalCameraTotalResults are distinguished. A child result from the same
  parent frame and exact positive Image timestamp is mandatory for calibration.
  Unrelated logical timestamp, guessed lens, stale image or wrong geometry
  cannot authorize a DNG. DngCreator receives that child's characteristics.
* The native RAW writer validates actual row/pixel stride bounds (last row
  padding need not exist), fresh TIFF Bayer structure, and a bounded sparse
  sample comparison between the true Image buffer and serialized TIFF mosaic.
  AOSP's direct writer rejects non-contiguous per-pixel stride and assumes
  full padded rowStride × height capacity (including the final row), which
  is stronger than Image.Plane's public contract. Valid RAW_SENSOR16 layouts
  outside that subset go through DngCreator.writeInputStream with a bounded
  tightly packed row stream, no image-sized intermediate allocation. Normal
  contiguous buffers retain the direct path. Ambiguous normal/UHR dimensions
  and actual grouped or cropped RAW results are not mislabelled as ordinary
  full-sensor Bayer.
  This detects a class of writer/stride/layout corruption; it cannot establish
  that a vendor HAL delivered a good image in the first place. Complete bytes
  are sealed with SHA-256, then atomically linked into the existing private
  source and developing journal. Incomplete/unverified bytes remain in the
  existing explicit recovery catalog, without a public developed print.
* Native JPEG is one explicit single-format capture. Preserve actual encoded
  bytes and EXIF, verify decoded bounds and a sampled decode, stage/seal using
  the existing FreshPairStage single-file transport. Recovery requires a
  matching native JPEG shutter receipt; it never grants an automatic print
  merely from bytes present on disk. The normal camera and native RAW retain
  their independent source identities and film recipes.
* Reconnect once after a real session loss, on the same optics and format;
  reconnect is never an automatic second exposure. The user may manually retry
  the same route or return to ordinary CameraX. No requested sensor/format is
  silently replaced.
* The normal film recipe, output preset / print ceiling, private archive,
  original editor and camera thumbnail are reused. Returning from the editor
  restores the chosen native module and format as a session-only bookmark.

## Limits of the current workbench

This first native mode intentionally retains the actual native focal field
without digital zoom, preview LUT, maximum-resolution mode, multi-frame
fusion, region AF or manual sensor AE overrides. It is rear-only; CameraX
keeps the full regular camera including the front sensor. If the actual
supported preview and still aspect ratios differ, the app displays a warning
and retains the whole still source. An ordinary capture cannot become unable to
shoot because an optional external diagnostic or native experimental tuple
is unavailable. The normal readout candidate limit (120 MP) and writer size
limits are explicit implementation bounds, not phone sensor specifications.

No virtual Android device proves compatibility with Xiaomi 14, 17 Pro, 12
Pro or 18 Pro physical child HALs. The reported 18 Pro screenshot's regular
colored stripes/blocks require correlation with the same capture DNG and
actual plane layout; a valid preview or raw capability advertisement alone
cannot identify the exact failing stage. Through each anonymous capture trace,
compare request, preview and actual same-frame proof, raw writer, LibRaw
decode, develop and final encode. The image, file path, location and device
serial are not logged.

## Official API contracts

- [CameraCharacteristics physical-camera inventory](https://developer.android.com/reference/android/hardware/camera2/CameraCharacteristics#getPhysicalCameraIds())
- [Camera2 multi-camera public outputs](https://developer.android.com/media/camera/camera2/multi-camera)
- [OutputConfiguration.setPhysicalCameraId](https://developer.android.com/reference/android/hardware/camera2/params/OutputConfiguration#setPhysicalCameraId(java.lang.String))
- [TotalCaptureResult child frame results and API boundaries](https://developer.android.com/reference/android/hardware/camera2/TotalCaptureResult)
- [CameraDevice close resource fence](https://developer.android.com/reference/android/hardware/camera2/CameraDevice#close())
- [Android DngCreator.writeImage](https://developer.android.com/reference/android/hardware/camera2/DngCreator#writeImage(java.io.OutputStream,android.media.Image))
- [Camera preview sensor and display orientation](https://developer.android.com/media/camera/camera2/camera-preview)
- [RAW_SENSOR image plane](https://developer.android.com/reference/android/media/Image)
- [AOSP DngCreator JNI source (direct/stream buffer contract and max-mode dimension classification)](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/core/jni/android_hardware_camera2_DngCreator.cpp)

### Android private filesystem publication

A real Android 15 untrusted-app run rejected `link(2)` on the native shutter
receipt (SELinux, app-data file). This is a real app-path failure, not a mobile
sensor capability. Android 15 AOSP's public
[app_neverallows rules](https://android.googlesource.com/platform/system/sepolicy/+/refs/heads/android15-release/private/app_neverallows.te)
explicitly prohibit hard links for the untrusted-app domains. The native optic route uses the existing exclusive private
capture-stem claim and shared lock, publishes only fixed adjacent receipt and
staging names with atomic rename, checks actual inode/size, and fsyncs the
file and relevant directories. A completed encoding is not acknowledged if
publication is unconfirmed; its proof and bytes remain recoverable privately.
No external path, replacement of occupied targets, hard-link permission,
root, or SELinux policy change is required. The separate historical experimental
maximum RAW/fresh-pair paths retain their prior behavior.

The ordinary manual lens format dialog can cancel its pending JPEG-consent
request and open the same lens's native-RAW workbench. This is a connection,
not an automatic exposure. If that physical candidate is missing, the picker
shows real available candidates and requires the photographer's choice.
The normal finder remains independently available. Per-capture anonymous
trace records distinguish admission, physical frame matching, RAW layout,
DNG structure/sample reconciliation, and private publication. Recoverable
errors show an ordinary-language action; technical identifiers remain in
the separate connection-details dialog and diagnostic report.

### Older single-frame experimental paths

A source audit found that the existing maximum RAW, independent full-sensor
RAW, and same-frame CameraX RAW pair all reserve their own private capture
stem, yet previously invoked the same denied strict hard-link admission
before the camera request. Their sealed stage and final original also used
hard links. The Android-safe claimed writer is now shared only for these
specific valid still plans and their exact stage names. Existing serialized
receipts, source digests and RAW-only publication policy are unchanged.
Malformed/unrecognized, historical unclaimed or separate burst group
transactions are not granted this ownership. Multi-frame night capture's
separate group journal/derivative names still require independent work and
genuine validation; this change does not qualify that experimental pipeline.

### Real owner and return to the ordinary finder

The real Android 15 emulator produced ordinary RAW, direct native RAW, then
direct native JPEG and its exact editor. After returning to CameraX, the
first ordinary dual-stream request delivered only the JPEG; the RAW callback
timed out despite the successful new session. The same trace also exposed
old preview buffer abandonment before the native device completed its close.
Keep the actual preview surface attached to its owning session until close.
Navigation may wait briefly, but only the real device/writer fence releases
camera ownership. A delivered JPEG companion on a regular RAW request is
clearly indicated as JPEG; the ordinary same-lens reconnect requests no
exposure. Device/HAL-specific RAW callback failures still require genuine
verification. Real AVD acceptance requires actual RAW on return or after
one explicit reconnect and a new photographer-initiated shutter.

### Actual CameraX 1.6.2 double-save callback defect

The failed ordinary return shot on Android 15 logged two actual non-null
CaptureNode images and two ProcessingNode disk integrations but only one
final result (JPEG). The closed native CameraDevice was already released
before the regular device opened. The observed missing RAW callback is
therefore not evidence of missing sensor data.

Google Maven's released camera-core 1.5.3 and 1.6.2 source jars both condition
the per-format disk result callback on both output-format completion flags.
The flags are an explicitly non-thread-safe HashMap. The first processed
format can lose its result callback outright. The real 1.7.0 stable source
removes this gate and delivers each completed file's own callback. The
[AOSP upstream diff](https://android.googlesource.com/platform/frameworks/support/+/401a24e1727b2c18a7650db613c1796ebf43f256%5E2..401a24e1727b2c18a7650db613c1796ebf43f256/)
documents the change. Google Maven's metadata lists 1.7.0 as the newest
stable line; 1.8.0-alpha01 is not chosen.

Verified official source SHA-256:
- 1.5.3: `477f524f76a08526505dd3e80a97134cefc5fff1b96c0308dea86f4d71325b70`
- 1.6.2: `9803a0c47248a567c99dbc1b95e07afb8ccc5a7e097ce3f76dd126be3a53ee44`
- 1.7.0: `6197f193cf2378e78b0b44868ded0d0ff6f6189ac19773da1e7fa52667aca248`

Every direct 1.7.0 camera AAR verified from Google Maven declares minSdk24,
minCompileSdk36 and minimum AGP8.9.1. Argentroom minSdk24/compileSdk37/AGP9.5
therefore satisfies these artifact requirements. Transitive camera-core,
common, pipe, lifecycle and video resolution is verified in the runtime
configuration. The version change does not make CameraX's independent
cached DNG calibration writer or hidden vendor physical lenses qualified;
the native same-frame adapter independently covers those boundaries.
Accept this upgrade only on real repeated ordinary RAW/JPEG results and
actual Camera2→CameraX return. No missing companion is inferred from
length, another exposure, or an unverified staging pathname.

The first upgrade qualification correctly stopped at the pre-existing
strict `app/gradle.lockfile`, which still required 1.6.2. The lock update
is limited to the seven existing CameraX/feature-combination components
and new `camera-common` (an official compile-scope dependency of
camera-core). Their exact official 1.7.0 POMs and existing transitive
dependencies were checked. No unrelated lock is relaxed or regenerated;
the actual Gradle strict-lock build must resolve the new graph.

The first lifecycle revision's AVD successfully retained the native surface
until the device closed (no old abandoned-buffer evidence), but RAW→JPEG at
the same preview dimensions stopped waiting for a new SurfaceHolder
notification. Keep a preview buffer keyed by its genuine size across
format changes; after the real owner releases, a valid same-size surface
can serve the next physical connection. Only genuinely changed dimensions
need a different SurfaceView, and readiness checks the real holder frame
in creation/change/already-valid cases. This is a separate AVD regression,
not evidence that changing CameraX alone fixes the native finder.
