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
[Huawei's actual API version compatibility](https://developer.huawei.com/consumer/en/doc/harmonyos-releases/app-compatibility-upgrade/)
maps the older 5/6 SDK names; do not confuse the installed public 26 Beta SDK
or a lower package minimum with a phone proven to run this application.
CameraKit's extended lens enumeration/full output query is API 23+, and the
public DNG profile / additional physical lens properties are API 24+; these
are optional, with legacy ordinary profiles/JPEG and true RAW file import
remaining independent. This branch investigates an explicit public-only
lower-minimum build without changing the canonical Huawei deployment target.

    ARGENTROOM_PUBLIC_COMPAT_MIN=12 OHOS_PUBLIC_WORK=/verified/public/sdk/work bash platform/harmony/build-public-hap.sh

This explicitly labeled API12 minimum *OpenHarmony* engineering probe
leaves the canonical three Huawei project profiles unchanged, checks the
actual package manifest's minimum and target values, and writes a separate
`*-min12-PROBE-UNSIGNED.hap`. It is not device-verified, not HarmonyOS 5/6
or NEXT installation proof, not a signed distribution artifact. Official
[DevEco CLT api-compat](https://developer.huawei.com/consumer/en/doc/harmonyos-guides/ide-command-line-apicompat/)
and real authorized lower-API phone/tablet are still necessary before a
canonical compatibility-floor change. The Linux engineering probe was actually built with the verified
public 26.0.0.38 Beta SDK: the generated HAP advertises minAPIVersion 12
and targetAPIVersion 26, contains genuine AArch64 entry/C++ libraries and
ArkTS bytecode. After explicit guards on the API24 properties, the ArkTS
compiler reported no remaining minimum-12 availability warnings in this
build. Existing deprecation and general warnings remain; this is not
runtime, C ABI, camera/HAL, or Huawei device validation.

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
has one ARM64 ABI filter and no signing configuration. The current canonical project explicitly sets both minimum compatible and
target SDK to 26.0.0. On Huawei that is HarmonyOS 7, not the earlier
HarmonyOS 5/6 API versions. The present public HAP similarly advertises
minAPIVersion 26. Earlier-device compatibility requires a separately
verified lower deployment target and real supported-API/device tests. An unsigned HAP is a build artifact; actual HarmonyOS side-load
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

### Camera creative presets

The real library camera menu has an independent **拍摄显影预设** page:
catalog stock, film exposure, ten actual frame formats/off, fog, and light
leak. Apply atomically updates the next-shot preference; Cancel/back leaves
it untouched. Neither this preference nor the captured creative intent
copies a prior editor's RAW calibration, scene crop/rotation, paper
adjustments, or history. Device AE and the preview are not modified.

Both the system camera picker and the opt-in native CameraKit shutter
freeze a copy of the creative intent before the asynchronous operation.
Each completed source receipt contains its exact original SHA and optional
frozen creative intent. A changed draft cannot mutate a receipt. Opening a
source restores its own intent after the actual decoded source and
rendered candidate succeed. Old receipts remain at the previous default;
bad optional creative data is explicitly unresolved, not a reason to
delete a verified original. A native request which returns a mismatching
actual format only retains the file, with explicit review from the archive;
it does not automatically develop a JPEG as a requested DNG.

Host evidence:
- `node platform/harmony/host-camera-develop-policy-check.mjs`: 6,875
  actual catalog/format/EV combinations, malformed/unsupported states and
  clean input-only/default recipe semantics.
- Prior host-capture-vault-check.mjs additionally verifies real original
  RAW/JPEG bytes and independent receipt SHA; per-shutter snapshot
  immutability, conflicting reuse rejection, independent preset atomic
  write/interruption, optional malformed record recovery, and no original
  modification. Host file/crypto shim is explicit, not Huawei hardware.
- The existing camera lifecycle and policy tests also verify same-shutter
  preset ownership with the simulated camera boundary and the actual
  format gate (30 request/container/RAW combinations).
- host-camera-develop-native-check.mjs, using a real Linux N-API bridge
  built from the shared native engine, compares restored and explicit
  recipes in the actual LibRaw/film/edge path. Public iPhone XS and Google
  Pixel XL RAW tests preserve actual sensor reference and original SHA;
  632x474 -> 696x514 and 474x632 -> 514x696 framed output remain oriented.
  The prior compiled bridge is a host witness, not this HAP's ABI or a
  device-rendering measurement.

An actual independent local public API26 Beta HAP was compiled with the
already hash-verified public SDK and Hvigor 6.26.20, including current
ArkTS, shared C++ and ARM64 native bridge (2m21.802s, 34 executed tasks).
The artifact was 34,724,108 bytes, SHA256
38533fbfd89ce159f73def66e2d4770eea8fdfef4179e3d615f1bf8b33b9ad12,
com.argentroom.app 2.0.0/49, default/tablet, actual ARM64 ELF
5,073,080 bytes, ABC 470,152 bytes. ZIP CRC, all 159 canonical asset SHA
and the BSD-2-Clause xxHash notice checked. No credentials/signing were
used. It is **not** evidence of installing or starting on actual Huawei
HarmonyOS NEXT, or of physical CameraKit RAW delivery.

### Interrupted camera capture recovery

A native camera delivery can establish complete buffer SHA and length
before source writing. The vault records those values and the same
creative intent in a synchronized private pending witness. A system
CameraPicker has only its unique private target ID and requested creative
intent before delivery; its incomplete prior state cannot prove a
first-delivery hash. Explicit reopening of a nonempty target verifies the
actual current bytes and labels **picker-target** recovery, as distinguished
from **delivered-sha** recovery. The latter must match the actual full
previously delivered SHA and size before promotion. Neither path silently
replaces a conflicting expected identity, chooses a different recipe,
or deletes/rewrites a nonempty camera source. Only an unused empty
system-picker placeholder's own pending record can be retired.

Actual production vault host test with the public 10,290,665 B iPhone XS
DNG and 1,662,106 B Google HDR+ JPEG now includes:
- full native source + preset retained across final-receipt interruption,
  same-size source mutation (reject), wrong length, tampered/conflicting
  pending witness (reject), actual system-picker-target-only recovery,
  and exact empty-placeholder cancellation;
- one actual separate host process exit(77) at final receipt rename,
  followed by fresh-process recovery using only the durable original
  and pending witness. Source SHA and original bytes preserved.

The updated actual public API26 Beta HAP built locally in 23.649s
(incremental from the preceding verified build: 28 executed, 5 up-to-date),
34,731,848 B SHA256
e43b76e8aa3f9a52d79517571ff60dca786a0bb57542732a5163c78b103cde32.
Current Ark bytecode 477,892 B; the native ARM64 library, 159 asset SHAs,
bundle/version, deviceTypes, CRC and BSD-2-Clause notice reverified.
The actual native library is byte-identical to the preceding candidate.
No physical CameraKit or Huawei NEXT installation claim. Host process
interruption is not a device power-loss or flash durability benchmark.
