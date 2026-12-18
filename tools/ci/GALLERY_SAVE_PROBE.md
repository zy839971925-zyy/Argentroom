# First save after an edit, on the signed release

This is a **black-box Android UI probe**, separate from JVM/Robolectric tests and from the default release instrumentation. It is not a physical-device test. It exercises the same installed APK after the 1.3.9 → 1.3.10 in-place upgrade. Do **not** use a phone or personal images. Use a clean, English API 35 ARM64-capable emulator with the stock Photo Picker, one connected emulator serial and no indexed public images. Do not clear an existing guest to make it eligible.

After the usual release checks have installed the officially signed app and its matching gate APK (and before other tests that create gallery rows), run from the repository root:

```sh
python3 tools/ci/gallery_save_probe.py \
  --apk signed/app-release.apk --gate-apk signed/app-release-gate-androidTest.apk \
  --apksigner "$ANDROID_HOME/build-tools/36.0.0/apksigner" \
  --evidence build/device-smoke/gallery-save
```

Python 3.11+, Android platform-tools and Build Tools are needed; no Internet, signing material, Pillow or third-party test dependency. The script **does not install or sign any APK**. It checks both public signing fingerprints and the SHA-256 of both installed files before opening the app. Preserve both the instrumentation transcript and JSON report with the candidate SHA. Discard the fresh emulator afterwards. Do not reuse a run's output directory.

A unique shell-owned input is indexed in the real MediaStore. From the Library the probe opens the actual Android single-photo picker and selects that one input. If the system's thumbnail accessibility action is unavailable or not accepted, the probe permits at most one ordinary touch on that still-unselected thumbnail, after a grace period and two fresh matching, unobstructed node/window snapshots. It never repeats a selection acknowledged by the picker and never uses touch fallback for Save or Export. In the editor it witnesses the real Composition heading and scroll pane (using the tab's ordinary Android accessibility click if necessary, not the capsule's timed drag gesture). It turns the non-square frame clockwise and immediately presses Save once using ordinary touchscreen input on two freshly matching snapshots of each exact visible control, selects JPEG explicitly in the newly opened form (the app may default to PNG), verifies the shown output format on that same surface, and confirms exactly once. It does not reopen the photo, drive a test bridge, inject a picker result, or call export directly. A successful run requires **a non-placeholder technical stage actually observed on screen**, one new final JPEG owned by this app in Pictures/Argentroom, the JPEG signature, the correct decoded raster dimensions and ordering of all four tonal quadrants after rotation, the exact original URI row, and unchanged original bytes. No permission is granted. Quick intermediate stages may finish between snapshots; only observed names are reported. A 1 MP fixture is not a 4K timing or image-quality benchmark. A pass is not proof the preview happened to be busy on that device, all progress stages were visible, or every phone/stock is fixed.

A failed journey also records counts of the new public output by ownership/format and of the app's pending outputs where Android exposes that count. Local `Spektra: export-journey` entries name real stages and bounded failure categories; they contain no source text, URI, or path. Neither breadcrumbs nor counts can replace the positive on-screen, pixel and original checks.

A failure at any stage snapshots Android's allowlisted dialog/window signals, main-activity flags and numeric app exit history **before** finishing the activity. If Android's first-use full-screen lesson appeared, the fixture waits only before Composition for that exact window to withdraw and for the same app window to hold focus for 1.25 seconds. It never waits for the preview after rotating. A separate temporary diagnostic job may opt into one bounded crop of a still-focused system dialog on the validated disposable Google emulator; the normal release probe does not enable the image option. The crop is retained only on failure, never as passing evidence. On the disposable guest, `gallery_platform_signals.py` can additionally reduce the Android event log, native-bridge log, window manager state, target exit history and DropBox index to fixed categories. Do not send raw input to artifacts, request DropBox body text, or treat an unclassified or missing signal as evidence that the app is healthy. A window can disappear by the time shell capture runs; an exit without the same new PID/timing may be the normal old version update. The probe never acknowledges startup warnings, process errors, ANRs, or unknown system windows.

To exercise the safety checks and positive/negative fixture/pixel oracles *without* claiming an Android run:
```sh
python3 -m unittest discover -v -s tools/ci/tests -p 'test_gallery_save_probe.py'
```
