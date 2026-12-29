# Public Camera2 shutter evidence

A small, standalone Android 12+ **research instrument**, not part of the product APK. It has no internet permission and no exported activity. It opens only devices in `CameraManager.cameraIdList` and child IDs explicitly listed by their parent; it does not guess hidden IDs, use camera-package allowlists, or call vendor interfaces.

The inventory lists real, public routes, actual optical focal lengths in millimetres, sensor diagonal, and candidate stream dimensions. **An advertised item is not the same as a configured session.** The shutter opens one parent, attaches a real SurfaceView and explicitly requested Bayer RAW or JPEG; on a child route, both output configurations must name that child. A missing same-frame child result fails the diagnostic rather than substituting the logical calibration.

A finite preview callback is necessary; AF, AE or AWB convergence is not an ordinary shutter gate. RAW and JPEG are **independent, explicitly chosen** transactions. For RAW the instrument reads the actual plane's pixel and row strides without assuming packed rows or a padded final row, then hashes its complete mosaic in canonical little-endian order. Android writes the original using a new DngCreator with the same frame and sensor's calibration. Outside the device, an independent TIFF reader and LibRaw must both return every one of the same samples, and LibRaw must produce a nonuniform RGB image. For JPEG it checks the delivered codec, dimensions and actual Android decode. None of this proves that a particular phone board/ROM publishes its telephoto or that film rendering on that device is correct.

## Reproduce on an SDK virtual camera

The branch's **Native Camera2 sensor to DNG evidence** workflow builds this test application with stock SDK tools and a disposable identity, opens an API 35 virtual camera and runs the full checks. It logs numeric receipts only. No captured file is uploaded. For a developer-controlled device running Android 12+ with permission enabled:

```sh
adb shell am instrument -w -e inventory true com.argentroom.tools.opticprobe/.Probe
# Substitute ONLY a parent and child actually present in that device's own inventory:
adb shell am instrument -w -e camera PARENT -e physical CHILD -e format raw com.argentroom.tools.opticprobe/.Probe
# A direct public camera omits -e physical. JPEG is optional and explicit:
adb shell am instrument -w -e camera PARENT -e format jpeg com.argentroom.tools.opticprobe/.Probe
```

These shutter commands really capture a new photo into the disposable app's private cache, so use a test chart. Do not collect or upload personal images. The command line is for development; end users should not need ADB. Uninstall the disposable instrument to delete its cache.
