# Argentroom Harmony / 2.0.0 (49) native development preview

The native Stage model, ArkTS/ArkUI application and N-API C++ library target
ARM64. There is no Android APK, browser or WebView layer. Native file/photo
selection, private original SHA preservation, real LibRaw scene-linear
development, SDR decoding, album-save authorization, adaptive editing layout,
contact sheet and capability-gated CameraKit viewfinder share one optical
engine. Camera access requires explicit user action; original camera data is
sealed before development. Independent Fast/Exact export controls use actual
pixel ceilings and operation stages. Paper highlight expansion queries actual
bundled physical tables, not display HDR; explicit imported Android flags
are preserved, and earlier native projects without the field keep their appearance.

**Build evidence:** the OpenHarmony public API 26 Beta SDK can compile the
native ArkTS/ArkUI and ARM64 C++ preview HAP through the independent CI workflow.
The HAP is unsigned; it is not a directly installable Huawei HarmonyOS NEXT
package. Linux host tests exercise real RAW and SDR, cancellation, original
digest, cache parity and physical film rebates, plus camera-policy simulations.
They do not prove a physical device's camera, Image Kit or GPU behavior.
The proprietary Huawei SDK has not been obtained; no proprietary compatibility,
signed install or device-start claim is made.

## Native build (official CLI)
Follow [Huawei command-line build guidance](https://developer.huawei.com/consumer/en/doc/doccenter-deveco-studio/ide-command-line-building-app/).
Get the matching official Linux Command Line Tools with embedded HarmonyOS
SDK, agreeing to the developer terms through the authorized download center.
The documentation's SDK setup requires lawful access to the Huawei developer
download. Do not download unofficial SDK mirrors or place credentials in this repo.

    HARMONY_CLT_ROOT=/path/to/official/command-line-tools bash platform/harmony/build-hap.sh

The canonical DevEco project explicitly declares `phone` and `tablet` with
`runtimeOS: HarmonyOS`. The public OpenHarmony engineering wrapper uses the
documented separate `OpenHarmony` runtime and `default,tablet` device types
(API 26 Beta), temporarily preparing only those profile files and restoring
them after its build. Do not claim the public HAP is a proprietary NEXT
package. The official CLI verifies the actual installed HarmonyOS NDK is
present and the produced module is truly HarmonyOS; it has not yet been
executed with a proprietary SDK in this environment. See
[device types](https://developer.huawei.com/consumer/cn/doc/harmonyos-guides/module-configuration-file/)
and [separate OpenHarmony project configuration](https://developer.huawei.com/consumer/en/doc/harmonyos-guides/ide-create-new-project/).

The darkroom reflows from the measured window, with one/two/three panels,
compact landscape side tabs, scrollable project details (receipts and original
actions), and explicit expand controls. The camera retains exactly one real
XComponent and moves settings into a scrollable pane; the shutter remains
visible. Host geometry and policy assertions and SDK compilation are not
device-rendered or physical camera proof. Test portrait, landscape, split
and floating windows with the same public RAW, independent original hash and
recipe, and observe hardware session/orientation on a genuinely authorized
phone and tablet.

The generated resource tree is ignored by Git; prepare-assets.py copies the
canonical optical assets/art/licenses with a per-file SHA manifest. The build
has one ARM64 ABI filter and no signing configuration. The provisional model
is API 26 compile / API 12 compatible and requires actual SDK/hardware
verification. An unsigned HAP is a build artifact; actual HarmonyOS side-load
requires appropriate developer signing/provisioning or an authorized distribution
process. The user's "HAPK" request is treated as a native HAP preview, not a
store upload. No unsupported file extension, fake signer or unsigned installable claim.

## Host N-API test
Compile shared portable CMake static libraries with AR_ENABLE_RAW=ON then
compile native_bridge.cpp with the official Node version-matched N-API header
as a local addon. See host-native-check.mjs. This exercises the same C++
callbacks/promise/cancel and image/RAW data path on Linux, not ArkTS/API/hardware.

### Colour / geometry boundary

The current source explicitly declares RGBA input order at PixelMap creation
(the documented default is BGRA), tags the actual encoded coordinates, and
rejects a returned pixel layout or geometry that differs. For a system-
reported standard JPEG sRGB, Display P3 or Adobe RGB (1998) colourspace, the
native bridge linearizes the correct transfer function and converts to ROMM
without an intervening sRGB clip. Unrecognized JPEG colourspaces use the real
OS SDR conversion; other SDR formats keep their established path. See the
official [Image Kit PixelMap API](https://developer.huawei.com/consumer/en/doc/harmonyos-references/arkts-apis-image-pixelmap/)
and [InitializationOptions](https://developer.huawei.com/consumer/en/doc/harmonyos-references/arkts-apis-image-i/),
and [CSS Color 4](https://www.w3.org/TR/css-color-4/) for the standard primary
and transfer-function definitions. This is not a general arbitrary-ICC or
HDR-output promise.

The actual portable C++ test compared two wide encodings with independent
double-primary / float-ingress rendering: Display P3 differed by one 8-bit
code in 1 of 49,152 output bytes, Adobe RGB by zero; the existing sRGB path
was byte-identical through both entry points. Linux N-API repeated the true
three-color render and rejected an unsupported encoding. An actual licensed
Sony ARW rendered through physical 645 with unchanged linear reference and
original digest. These tests do not run Image Kit or prove its actual ICC
handling on a device.

JPEG EXIF orientation is applied to the pixel grid before film development,
not merely to an Image widget; the metadata mapping host test passes all
eight numeric and named orientations and default cases. The exact same
code runs through real asynchronous PixelMap transforms when compiled with
the official SDK. The actual SDK's orientation behavior must still be
checked on rotated JPEG fixtures.

Image Kit supports embedded previews of certain camera RAWs from API 22
([official decoder guide](https://developer.huawei.com/consumer/cn/doc/harmonyOS-guides/image-decoding/)).
The app admits only recognizable raster file signatures to the SDR path;
a known raw filename or ambiguous container instead uses genuine LibRaw,
without automatically falling back to an embedded thumbnail. Actual host
header tests passed six licensed camera files, each with the real name,
opaque URI and misleading .jpg name. Ordinary TIFF/unknown containers may
need an explicit future identification route; they are never silently
converted to a mislabeled RAW preview.

### Opt-in native camera experiment (API 26)

The camera menu offers the existing system CameraPicker and a separate
native CameraKit viewfinder. The latter asks for camera permission only on
explicit entry, enumerates built-in devices (not unopenable constituent
IDs or remote cameras), and displays only available JPEG and DNG profile
requests. A JPEG profile is the default where possible. Higher resolution
is an explicit request for the largest bounded advertised profile. An
unsupported stream combination fails visibly and never triggers a second
exposure or invents pixels. A DNG request is not a promise of sensor RAW:
the public `Photo.main` component supplies the producer's actual encoded
bytes, which are sealed in the original vault before opening the darkroom.
The system-only `Photo.raw` property is deliberately not used. File magic
and actual LibRaw decoding decide the processing route; unexpected JPEG
is identified as JPEG, and an unsupported TIFF/RAW container stays in the
originals library even if developing fails.

The native preview is the actual surface stream, not a mock image or a
real-time spectral preview. The request profile and its dimensions are
shown independently of what a capture returns. The preview stream uses
only bounded SDR surface configurations, fits the real stream aspect to
the viewport and adapts to provider-reported rotation. Camera resources
are serialized through one session; duplicate or unsolicited callbacks
are released; a verified acquired buffer is not released until durable
retention completes. Back/background cancels an unreceived shutter while
preserving bytes that were already acquired. A timed-out session does not
accept a second shutter. No location metadata is added, no remote camera
or network permission is requested. Digital post-crop, RAW maximum-mode
hardware limits, lens selection and physical-camera behavior require
actual device validation before being advertised as supported.

Primary API references: [CameraManager](https://developer.huawei.com/consumer/en/doc/harmonyos-references/arkts-apis-camera-cameramanager/),
[PhotoOutput](https://developer.huawei.com/consumer/en/doc/harmonyos-references/arkts-apis-camera-photooutput/),
[rotation adaptation](https://developer.huawei.com/consumer/en/doc/harmonyos-guides/camera-rotation-angle-adaptation/),
[CameraFormat](https://developer.huawei.com/consumer/en/doc/harmonyos-references/arkts-apis-camera-e/)
and the [OpenHarmony public interface declarations](https://github.com/openharmony/interface_sdk-js).
The policy and the production controller run host tests with synthetic
profiles and simulated CameraKit callbacks, ground-truth byte digests and
actual state/lifecycle assertions. They are not a physical camera test.
An unsigned public OpenHarmony API 26 HAP is not a signed HarmonyOS NEXT
device package; actual Huawei hardware remains untested.


### Native contact proof workspace

“试片” opens a non-destructive contact sheet from the current source.
Choose 1–6 actual available films; the same crop, source RAW white balance,
scene exposure, tonal controls and quality mode are used on every tile.
Print paper is retained when compatible with that film, otherwise the
existing compatible default is selected. The proof label names the film
and paper; physical borders are intentionally excluded from the proof.
The current film is only changed on explicit “应用” confirmation, using the
normal film selection path. Back/cancel leaves the current recipe intact.
Small proof pixels are generated by the actual common spectral renderer,
not preset thumbnails. The bound is 300,000 source/650,000 output pixels
per tile (at most six), no auxiliary reference/histogram, no saved files.
RAW proofs reuse the actual source/crop/WB decode cache; managed SDR ingress
is decoded once. Rendering is serialized and invalidated on cancel or
source/recipe change; an obsolete unpublished PixelMap is released.
The host N-API test exercises five actual distinct renders of a CC0 iPhone
DNG and five synthetic Display-P3 ingress renders, output ownership and
cancellation. This is not a physical screen/GPU accuracy validation.
The optional native host test takes an actual N-API addon and the licensed
DNG path: `node platform/harmony/host-contact-native-check.mjs <addon> <dng>`.

### Real hardware AE compensation

The optional native CameraKit viewfinder exposes a capture-exposure slider
only when a configured running physical/session input reports an actual
finite valid `getExposureBiasRange()` and `getExposureValue()` under ordinary
continuous AE. The range's first two elements are the provider minimum and
maximum; the UI request step is not advertised as hardware precision.
Click/release sends a clamped public `setExposureBias()` request and reads
back the provider's effective (hardware-quantized) value, not the requested
number. Duplicate Click+End callbacks do not write twice. A session-generation
check prevents old controls from changing a new device, a closing session,
or an in-flight shutter. Unavailable/invalid hardware and errors are explicit;
there is no simulated exposure or global film-exposure change. No claim of
sensor frame convergence or actual physical-camera performance is made.

Primary references: [CameraKit AutoExposure](https://developer.huawei.com/consumer/en/doc/harmonyos-references/arkts-apis-camera-autoexposure/),
[AutoExposureQuery](https://developer.huawei.com/consumer/en/doc/harmonyos-references/arkts-apis-camera-autoexposurequery/),
[OpenHarmony native public interface implementation](https://github.com/openharmony/multimedia_camera_framework/blob/master/frameworks/native/camera/base/src/session/capture_session.cpp)
and [ArkUI slider modes](https://developer.huawei.com/consumer/en/doc/harmonyos-references/ts-basic-components-slider/).
Host tests exercise real production controller logic through simulated
provider boundaries (valid/invalid ranges, round-to-hardware readback,
no duplicate request, stale lens/session, shutter rejection, failure).
Actual Huawei sensor behavior still requires a legally signed device build.
