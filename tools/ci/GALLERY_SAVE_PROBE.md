# First save after an edit, on the signed release

This is a **black-box Android UI probe**, separate from JVM/Robolectric tests and from the default release instrumentation. It is not a physical-device test. It exercises the same installed APK after the 1.3.10 → 1.3.11 in-place upgrade. Do **not** use a phone or personal images. Use a clean, English API 35 ARM64-capable emulator with the stock Photo Picker, one connected emulator serial and no indexed public images. Do not clear an existing guest to make it eligible.

After the usual release checks have installed the officially signed app and its matching gate APK (and before other tests that create gallery rows), run from the repository root:

```sh
python3 tools/ci/gallery_save_probe.py \
  --apk signed/app-release.apk --gate-apk signed/app-release-gate-androidTest.apk \
  --apksigner "$ANDROID_HOME/build-tools/36.0.0/apksigner" \
  --evidence build/device-smoke/gallery-save
```

Python 3.11+, Android platform-tools and Build Tools are needed; no Internet, signing material, Pillow or third-party test dependency. The script **does not install or sign any APK**. It checks both public signing fingerprints and the SHA-256 of both installed files before opening the app. Preserve both the instrumentation transcript and JSON report with the candidate SHA. Discard the fresh emulator afterwards. Do not reuse a run's output directory.

A unique shell-owned input is indexed in the real MediaStore. From the Library the probe opens the actual Android single-photo picker and selects that one input. The only thumbnail input is one ordinary short touch. Consecutive fresh snapshots must agree on the live active picker window, unique unselected photo, clickable owner, geometry, and a point inside the picker region without an overlapping higher window. Any unsafe sample resets that hold; stale opening-animation coordinates do not count. It never precedes that touch with a semantic click or retries it. No new input fallback is used for Save or Export. In the editor it witnesses the actual Composition heading and scroll pane with a visible enabled Rotate control inside the same fresh foreground application window. It does not infer an open pane from the capsule's selected state or acceptance of its single Android accessibility action. It turns the non-square frame clockwise and immediately presses Save once using ordinary touchscreen input on two freshly matching snapshots of each exact visible control, selects JPEG explicitly in the newly opened form (the app may default to PNG), verifies the shown output format on that same surface, and confirms exactly once. It does not reopen the photo, drive a test bridge, inject a picker result, or call export directly. A successful run requires **a non-placeholder technical stage actually observed on screen**, one new final JPEG owned by this app in Pictures/Argentroom, the JPEG signature, the correct decoded raster dimensions and ordering of all four tonal quadrants after rotation, the exact original URI row, and unchanged original bytes. No permission is granted. Quick intermediate stages may finish between snapshots; only observed names are reported. A 1 MP fixture is not a 4K timing or image-quality benchmark. A pass is not proof the preview happened to be busy on that device, all progress stages were visible, or every phone/stock is fixed.

A failed journey also records counts of the new public output by ownership/format and of the app's pending outputs where Android exposes that count. Local `Spektra: export-journey` entries name real stages and bounded failure categories; they contain no source text, URI, or path. When presentation fails after a real JPEG was written, the separate diagnostic also records verified JPEG magic/dimensions/rotation and rechecks the source row and source SHA-256; that report is explicitly not a pass. Live Android window snapshots distinguish a recognized visible stage from the waiting placeholder, an unlabelled or occluded stage, or an absent node. Neither breadcrumbs nor counts can replace the positive on-screen, pixel and original checks.

A failure at any stage snapshots Android's allowlisted dialog/window signals, main-activity flags and numeric app exit history **before** finishing the activity. If Android's first-use full-screen lesson appears, even after the Composition pane has already been witnessed, the fixture requires that exact window to withdraw and the same app window to hold focus for 1.25 seconds before the physical Rotate. It never pauses for the lesson or the preview between Rotate and first Save. A separate temporary diagnostic job may opt into one bounded crop of a still-focused system dialog on the validated disposable Google emulator; the normal release probe does not enable the image option. The crop is retained only on failure, never as passing evidence. On the disposable guest, `gallery_platform_signals.py` can additionally reduce the Android event log, native-bridge log, window manager state, target exit history and DropBox index to fixed categories. Do not send raw input to artifacts, request DropBox body text, or treat an unclassified or missing signal as evidence that the app is healthy. A window can disappear by the time shell capture runs; an exit without the same new PID/timing may be the normal old version update. The probe never acknowledges startup warnings, process errors, ANRs, or unknown system windows.

The formal signed device smoke first runs `gallery_guest_readiness.py` in read-only mode before installing or upgrading. A boot-time Launcher ANR cannot become an app test or a pass; its readiness receipt and boot evidence are retained. The temporary Google API 35 diagnostic rehearsal can also run it. It proves stable Launcher input focus before installing anything, and proven 1.3.10 MainActivity focus before upgrading. It is read-only by default. An incomplete provisioning flag or unavailable current-user, media or package read is resampled within the existing startup deadline and reported as a fixed code. An unexpected user, existing gallery row or incompatible installation is an immediate refusal, never a readiness success. The explicit `--repair-known-setup-anr` option is confined to the blank, provisioned, verified Google emulator before any app/gate install; it may stop exactly one SDK Setup process only if the current Android-owned ANR window and a recent event for the same still-running PID agree twice. It does not change settings, dismiss dialogs, or treat an unknown foreground as ready. If readiness fails, its JSON evidence is not a gallery or signature pass.

To exercise the safety checks and positive/negative fixture/pixel oracles *without* claiming an Android run:
```sh
python3 -m unittest discover -v -s tools/ci/tests -p 'test_gallery_save_probe.py'
```


## 50 MP sampled Fast codec check (v1.3.11)

Use a disposable API 35 guest with the exact candidate and matching gate APK already installed.
This supplements the Gallery tap journey: it drives the installed app's Android JPEG decoder,
800T + physical film edge, native budget and MediaStore writer at two working sizes without
UI timing dependencies. The signed-device smoke runs it on the same guest after the usual
instrumentation. The JVM planner test covers the size selection. This native probe does not
claim that it selected the sizes through the navigation tabs. Do not run on a phone.

Generate the synthetic `argentroom-test-50mp.jpg` with `python3 tools/ci/sampled_sdr_fixture.py`
(Python standard library only) (6144 × 8192, SHA-256
`14857f76a8e85ae4e5753c15664473a33d4b307af60f8646cbd2203ddf932b40`) in the host cwd,
and use the exact installed candidate APK's SHA-256:

```sh
p=com.argentroom.app
runner="$p.test/$p.ReleaseCandidateSmokeInstrumentation"
adb shell am instrument -w -r -e ticket177_phase prepare "$runner"
adb push argentroom-test-50mp.jpg "/sdcard/Android/data/$p/files/argentroom-test-50mp.jpg"
adb shell am instrument -w -r -e ticket177_phase sampled-sdr \
  -e ticket177_expect_app_sha256 "$(sha256sum signed/app-release.apk | cut -d' ' -f1)" "$runner"
```

The `SAMPLED_SDR_50MP: PASS` line means the installed decoder produced 768×1024 and
1536×2048 working inputs, each 800T render actually included the border, each selected-size
JPEG went through the official MediaStore writer and decoded afterward, and the original
digest stayed the same. The probe removes its two synthetic output rows after checking them.
Memory readings are process high-water marks, not true phone or per-export peak guarantees.
