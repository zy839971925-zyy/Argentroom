# Updating from 1.3.7 without surrendering the darkroom

**不要卸载旧版或清除数据。** 若提示签名不一致，保留现有安装，先核对下载来源和证书。
导出重要成片，另存需要长期保留的原片和配方。等当前相机队列和导出结束再升级。
**不能**用调试包、独立包名或其他密钥签出的同名包替代正式更新。

## What can be checked without a phone

The [previous published build](https://github.com/zy839971925-zyy/Argentroom/releases/tag/v1.3.7)
is Android package `com.argentroom.app`, versionCode 31. The proposed
update is the **same package**, versionCode 32, again arm64-v8a and x86_64.
The [release checklist](RELEASE_CHECKLIST.md#protected-environments)
defines the production certificate. Check the actual final APK certificate,
not just the source identity. The unsigned R8 build is **not an installer**.

After checking both downloads against the corresponding official checksum
lists, run the following in a 1.3.8 checkout. The first check compares the
shipping 1.3.7 file with the source tree. The second compares the two APKs.

```sh
python3 tools/quality/upgrade_assets.py Argentroom-v1.3.7.apk
python3 tools/quality/upgrade_assets.py Argentroom-v1.3.7.apk --candidate Argentroom-v1.3.8.apk
```

The first check preserved all 126 existing spectral files byte for byte.
The 117 recipes and 126 stock records compare equal by ID and parsed JSON.
There are eight more recipes and twelve more materials. This does **not**
establish identical pixels: processing and edge support can change.

- No Room schema, new database or change of settings datastore file.
  Two optional settings record the chosen editor surface and default
  colour path. Previously used editors start in Pro unless explicitly
  changed. The default colour path applies to *new* edits.
- Old full recipes do not acquire a community display look or an
  experimental colour path. The optional display look belongs to the
  edit, not the spectral material. Confirm on a previously saved recipe,
  not just a freshly imported image.
- A stored camera job without a square-mask flag keeps its full frame.
  A new masked job rechecks the aspect of its actual decoded file.
  The original is not rewritten.

## Same-device acceptance, still required

Use a **test device/profile and non-private inputs**. Install a verified
1.3.7 production APK. Make one old edit with white balance and a crop,
add a user preset, keep a camera original and note a non-default app
setting. Take reference screenshots and a checksum of the input. Leave
no work in flight. Install only the verified production update in place
(`adb install -r`), never with downgrade, test-key or data-reset options.

1. Confirm the same application and the higher version. Reopen the old
   preset and sidecar, compare white balance, crop and stock IDs, then
   export. Account for intentional algorithm changes separately.
2. Confirm existing settings and access to the retained camera original.
   Check the old file checksum and that the original is still uncropped.
3. Switch Simple → Pro → Simple, undo and redo; check the same edit.
   Try the LC display switch and turn it off, reopen and compare.
4. Take one square and one full-frame photo. Confirm independent recipes,
   including JPEG fallback. Run the [finder checks](CAMERA_DRIVE.md) and
   [phone timing protocol](FILM_LAB_VALIDATION.md) separately.

A host test, two manifest dumps or an emulator clean install alone do not
prove any of these on-device results.
