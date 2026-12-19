# Export a photograph

Open **Export**, choose a format and confirm the size. A gallery save writes a new file under
`Pictures/Argentroom`. **Share** can reuse the last saved result for the same edit. Otherwise
the editor exports first and opens the system share sheet after the save. Closing the share
sheet does not delete that gallery copy.

**Export** opens the settings sheet even while the preview is busy. Tap **Export** there to
start a save. **Share** may still wait for a preview; **Cancel** withdraws the queued share
without interrupting that preview. Once a save starts, use **Cancel export**. The percentage
remains an estimate. The text next to it only changes when the exporter reports a new stage;
a cache hit can skip earlier stages.

A preset loaded after the sheet appears cannot overwrite the settings on screen. Automatically
reusing a preset cannot switch location metadata back on. To include a location, select the
preset explicitly or use the location switch and review any Android permission request. This
does not remove metadata from a file you have already saved. When you change the export
settings (including location), **Share** makes a fresh copy instead of sending the obsolete
file. If you disable location in Settings during a share export, the saved file stays on your
device; tap **Share** again to export without location.

## Which format?

| Goal | Choose | Trade-off |
| :--- | :--- | :--- |
| Send a finished picture | **JPEG** in sRGB | Compact, lossy. Higher quality usually costs more space. |
| A lossless 8-bit image | **PNG** | The default. Fine grain can make the file large. |
| Edit a finished print further | **16-bit PNG** or **16-bit TIFF** | More tonal precision. Uses the full-resolution high-bit-depth path. |
| Keep rendered float values | **32-bit float TIFF** | Large file. Use a viewer that understands floating-point images. |
| Grade the original scene elsewhere | **Scene-linear input (32-bit TIFF)** | Bypasses the film look. Exports decoded linear input in its native primaries without an ICC tag. |
| Try an HDR display | **Ultra HDR (JPEG)** | A JPEG with a gain map. How it appears depends on the viewer and screen. |

The two 32-bit TIFF routes are not interchangeable. If you expected a developed photograph and
got a flat image, make sure you selected the **rendered** TIFF, not the **scene-linear input**.

**Ultra HDR** needs Android 14 or newer and an sRGB base. A normal-looking JPEG in an
SDR viewer is not proof of a missing gain map. Conversely, selecting the format is not proof
that a specific phone preserved it. Argentroom stops if it cannot attach a gain map.
Choose **JPEG** yourself if you want an SDR copy. A flat scene can have a valid neutral
map with no extra brightness.

Ultra HDR rebuilds the JPEG each time instead of trusting a previously encoded file.
It can still reuse the rendered pixels and scene data. To test your phone, run the
[synthetic JPEG/R round trip](../tools/baseline/README.md#check-the-ultra-hdr-file-not-just-the-in-memory-map)
and [check a saved file](../tools/baseline/README.md#check-a-saved-file) separately.

The gain map follows the chosen anti-halation backing. On 800T, **Follow film**
uses a wider reflection than the generic **High** override, which is a different
model. See [gain maps and location-safe sharing](OUTPUT_HANDOFF.md) for the
approximation and repeatable checks.

### What the file keeps

| Finished output | Final size limit, output sharpening and added frame | Original camera tags |
| :--- | :--- | :--- |
| JPEG, Ultra HDR JPEG | Available | Selected EXIF fields. Location is opt-in. |
| PNG (8-bit) | Available | No source EXIF copy |
| PNG (16-bit), rendered TIFF (16-bit or float) | Full decoded size after crop; skips these bitmap steps | No source EXIF copy |
| Scene-linear input TIFF | The decoded input, before film rendering | No source EXIF copy |

The 16-bit writers clamp each colour channel to 0–1. Rendered float TIFF can carry values
outside that range. It still represents the rendered look, not the original sensor signal.
The high-bit-depth rendered files embed the chosen ICC profile; the scene-linear route does not.
See the [output contract](../app/src/main/java/com/argentroom/app/export/OutputDescriptor.kt).

## Size and speed

For formats with size controls, **Full** preserves the source resolution after crop. Other choices
limit the long edge to 4096, 2048, 1024 pixels or a custom number. A limit does not enlarge a small
image. **Custom** accepts a maximum long edge of 256–16,384 pixels. Clearing the field means
**Full**, not 256 pixels. For positive numbers outside the range, check the effective limit
shown under the field before saving. A frame can change the canvas size but fits within the
limit. High-bit-depth formats skip this resize and keep the choice for when you switch back.

This is a limit on the **saved file**, not on the size processed by the film engine. For
example, choosing 4096 pixels for a 6000-pixel photo does not ask the engine to work at
4096. The final resize follows the film simulation. For a single, explicitly resized
Fast JPEG/PNG export from a large JPEG (over 32 Mi pixels), the app can first use a
smaller codec sample from the original. It chooses a sample large enough for the
requested edge after rotation, straighten and crop; it never increases a smaller
file to meet the cap. Film effects still run, but detail, grain and highlight halation
may differ from a full-size render resized at the end. Exact, original-size, RAW,
HDR and archive output retain their full-input path. A cached result may skip rendering.

Fast is the default render route. Choose **Fast** or **Exact** on the export sheet, or use
**Follow export settings** to return to the global preference under **Settings → Export**. Exact
uses a slower reference route; the interactive preview still uses Fast. Scene-linear input has no
film rendering and does not offer this choice. Outside the limited Fast working-size route
above, reducing the final dimensions can save encoding work but doesn't bound the simulation. A cached export and a fresh render are
different measurements.

Large images can be processed in overlapping bands. Available memory, file format, active effects
and the device's thermal state all matter. Leave sufficient space for the output and working files.
If you see an error, note the source dimensions, format, selected look and failure stage before
retrying. **Change settings** reopens the same choices; it does not silently repeat a write.
A missing original or an embedded RAW preview cannot be fixed by choosing another output
format. Restore access to the full image first. A small test export is useful for diagnosis,
not proof of a full-size pass.

## When a single photo takes minutes

Export once, then open **Settings → Diagnostics and error logs → Show breakdown**.
Start with the longest bar. The large number stops at save, not at the end of cleanup.

| Longest step | Try this next |
| :--- | :--- |
| Setup, lookup or decode | Compare with a local copy of the same file. A cloud provider may need to fetch it. |
| Wait for prior work | Let the preview settle before exporting. Note whether an earlier render was reused. |
| Film rendering | Check the route on the export sheet. For comparison, use **Fast** with the same look and full resolution. |
| Colour, HDR or finishing | Keep the film fixed. Compare the optional finishing settings one at a time. |
| Encode and save | Check free storage. For a sharing copy, compare an ordinary JPEG. Keep the original and any archival export. |

A reused **file** is not a fast new render. A reused **render** can still need grading and encoding.
Record the route and the sizes shown with any report. If a save is unconfirmed, check Gallery
before retrying. [How the times are measured](ANDROID_PIPELINE_CHECKS.md#find-a-slow-stage-in-one-export)

**单张照片等了几分钟？** 打开 **设置 → 诊断与错误日志 → 查看分项耗时**，先看最长的一项。
读取慢时，用同一文件的本地副本作对照。胶片渲染慢时，检查「精确导出」是否开启，再用默认快速路线、
原尺寸和同一套参数比较。编码保存慢时，先检查存储空间。缩小导出尺寸不一定会缩短胶片渲染。
记录耗时时请区分「重新渲染」「复用渲染结果」和「复用已编码文件」。

## Colour, frames and metadata

- Use **sRGB** for broad compatibility. A wide-gamut export needs a colour-managed viewer. Check
  both the file's embedded profile and the viewer before judging unexpected shifts.
- The [community LC preset](COMMUNITY_DISPLAY.md) finishes the image in **encoded
  sRGB**. A 16-bit encoded-sRGB file still includes that 8-bit display effect;
  a linear file or a different colour space skips it without erasing the recipe.
  Return to encoded sRGB to apply it again. The app does not force a colour space.
- A film edge is part of the engine's rendering. An additional export frame is a separate feature.
  High-bit-depth and scene-linear files skip the bitmap frame; an active engine edge also prevents
  double framing.
- JPEG can carry camera details. Location is off by default. If you opt into location, Android can
  require separate permission to read it; denial leaves it out. Check metadata before sharing.

## Colour-only interchange

A `.cube` or CLF lookup table can transfer a colour transform to compatible software. Grain,
halation, diffusion, masks and composition depend on location or context, so they cannot travel
in a single 3D LUT. Save an edit recipe for use inside Argentroom or a rendered photograph for a
faithful visual handoff.

[Editing](editing.md) · [How the engine works](how-it-works.md) · [Troubleshooting](faq.md)
