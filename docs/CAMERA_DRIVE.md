# 拍下以后 · From shutter to contact sheet

**先看窗外，再看窗边的人。** 在窗边放一件白色物品，旁边留一片绿叶。
先拍一张不补偿的照片。第二张只改「相机曝光」，第三张复位相机曝光，
再上下滑动调整「胶片曝光」。人脸与白墙的细节，能告诉你这两只旋钮
为什么不能合成一个。

| 想做什么 | 操作 | 确认 |
| --- | --- | --- |
| 保护现场高光 | 在测光菜单中按设备提供的档位调整相机曝光 | 支持曝光补偿的相机才显示。点状态条里的相机 EV 复位。 |
| 改变显影明暗 | 在取景器上下滑，或用读屏操作调整胶片 EV | 这不会改变相机快门或 ISO。点胶片 EV 单独复位。 |
| 保持构图 | 轻点测光；长按保留测光点，再轻点解除 | 对焦失败会提示换点。保留测光点不代表锁住曝光和白平衡。 |
| 稳住手机 | 切换即时、3 秒或 10 秒；按快门或松开音量键 | 再按快门、倒计时提示或返回键取消；切到后台也取消。 |
| 看原片 | 等到显影结束，点左侧缩略图 | 编辑器打开原始影像，沿用成功保存的配方。原片和相册里的显影成片不是同一份。 |

拍下时的暗色双帘只表示相机已经开始拍摄。第二个动作是一格带齿孔的
小照片滑向缩略图：它来自刚拍下的 JPEG，**不是**在屏幕上截的图，
也不代表已经保存到相册。只有显影完成并收到成功回执，才报告已存入相册。
下一张照片、展开胶卷夹或长按查看照片，都会收起前一格，不会在返回取景时重播。
若缩略图来得太慢，收片动画会直接略过，不耽误下一次拍摄。
减少动态效果时跳过两段动画；缩略图无法解码也不会阻止显影。

**请先留好原片。** Android 7–9 若未授予相册写入权限，可以改为仅保留在应用内；
确认后要再按一次快门。重要照片在卸载或清除应用数据前请另行导出。
显影失败时若原片已保留，点缩略图重试；若暂存文件也不可用，不推测它仍可找回。

**方画幅不是换了传感器。** 轻点画幅键，取景器切到居中的正方形构图。1:1 只把居中裁切记入这张底片的配方，打开保留的原片仍能取消裁切。再次点按恢复全幅。应用会记住下次取景的选择；拍下后再切换，不会改变队列中已有的照片。取景时打开胶卷抽屉，底下的画面不重新缩放。

## A folding hood, not a borrowed camera skin

The four chamfered walls sit **outside** the focusing screen. The top edge
carries the latest accepted frame number. The stock drawer moves over the finder, not
the preview layout. The 1:1 setting centres a square view and hides its surroundings.
The 1:1 mark is a print instruction. It does not resample the sensor file,
switch sensor modes or change the optical scale of halation or grain.
Both crop axes use fractions of the longer side. Recalculate after decoding
the selected original: a DNG and its fallback JPEG may differ in aspect.
An old queue entry with no format field remains full frame.

We studied the relation between hood, focusing screen, winding and film
back in the [503CX / 503CXi / 500Classic manual](https://cdn.hasselblad.com/manuals/503CX_-_503CXi_-_500Classic_Manual/1.0.0.0/503CX-503CXi-500Classic.pdf#page=6)
(pp. 6, 11–12, 32), and the short path from framing to shutter in
[Leica 一瞬](https://leica-camera.cn/xiaomi-17-ultra-by-leica-discover).
All shapes, motion, material names and controls are drawn by Argentroom.
No brand asset, physical 6×6 gate, mirrored preview or live film rendering
is implied.

## What the finder promises

- This is a CameraX preview, not a real-time simulation of a stock. Device crop,
  stabilisation, sensor mode and the eventual print can change framing or tone.
  The postview may use a JPEG sidecar even when the developer uses the DNG.
- The sensor control requests a supported exposure-compensation **index**. It
  neither sets a particular shutter speed nor guarantees a measured exposure.
  Film EV is an independent −4…+4 stop edit, accumulated without rounding
  individual drag packets. Coalesced zoom acknowledgements do not discard
  the preceding pinch distance. Do not compare a clipped JPEG to unprocessed
  sensor data as if the same photons were arriving at the print stage.
- A supported rear lens may bind RAW + JPEG. Prefer DNG only for acknowledged
  1× framing and a usable pair. Zoomed framing uses JPEG rather than replacing
  a crop with the full sensor. RAW setup or development failure can fall
  back to JPEG. Front captures use JPEG. Device support is not inferred from
  a model name; no physical device result is implied here.
- A tap, the hardware camera/volume key release and a self-timer use the
  same readiness check: foreground, working stream, open camera, no
  outstanding exposure/zoom change, no current write and fewer than eight
  pending shots visible on the roll. This is **not** continuous high-speed
  burst mode. Take another shot as soon as the first is handed off; there
  is no deliberate wait for a transition to finish.
- Portrait and landscape use the same finder and capture callback. The
  timer is cancelled on pause, loss of readiness or Back. Accessibility
  actions include centre focus, point hold/release and film EV.
  A fixed metering point is not an AE, AWB or lens motor lock.

## Film drawer and queued colour

The first catalog read and JSON parse run off the UI thread. Until the
selected film resolves, the shutter is not armed. The viewfinder does not
depend on that asset read. Once a timer is running or a frame is being
filed, neither the bank nor its look switch can accept a new selection.

The optional [community display look](COMMUNITY_DISPLAY.md) is off by
default and scoped to the camera session. The queued item stores the
selected look ID, not a reference to live UI state. A missing or unknown
ID decodes to off. Only shots exposed with LC enabled are pinned to encoded
sRGB for that development, even if Settings changes before the worker runs.
No sensor, CameraX preview, original file or device default is recoloured.

### 取景时换卷 · A roll within reach

点快门旁的胶卷盒。**收藏**只显示你在编辑器收藏、且本机相机可以用的胶片和独立预设。相纸不会混进来。**最近**依次列出相机中最近装过的最多 12 款；更换胶卷不会让手指下的卡片突然移位，合上抽屉再打开才刷新。没有可用条目时，相应分类不会占用取景器。选择徕卡仿色仍须满足 sRGB 条件，且不会把下次启动的普通胶片改成 LC。

The drawer reads editor favorites but never edits them. Recent loads are
kept separately in camera preferences as local stock or preset IDs, not
photos, locations, or a log of captures. Changing a roll does not rewrite an
earlier capture, an editor recipe or the editor's history of print materials.
A missing stock or a missing base for LC is filtered out, never mapped onto
a different emulsion.

## Which event drives which frame?

| Event | Visible response | What is still unknown |
| --- | --- | --- |
| Accepted user action | Immediate press feedback, optional haptic | Whether a file will exist |
| CameraX [capture started](https://developer.android.com/reference/androidx/camera/core/ImageCapture.OnImageSavedCallback) | A brief split curtain (172 ms) | JPEG/DNG and journal result |
| CameraX process progress, when supplied | Monotone percentage for this capture only | Film development progress |
| Non-empty primary file and durable recipe hand-off | A contact card (680 ms) from the oriented JPEG, if available | Whether the print will publish |
| Active export with matching run ID | Actual development progress if present; otherwise status only | Whether the original will be retained |
| Terminal camera job | Published / private / retained original / failure | No automatic retry of a possibly published job |

The timings are design values, not measured camera or display latency. Some
devices omit progress callbacks. A press never fabricates an exposure start.
[CameraControl](https://developer.android.com/reference/androidx/camera/core/CameraControl)
acknowledgements and per-session sequence numbers prevent stale focus, zoom or
metering responses from painting a newer request. Stale timers never release a
newer lens. A camera callback wait is bounded; a saved JPEG can be used if its
DNG counterpart fails or times out.

The intake lane serializes paired callbacks and file journalling outside the UI.
It opens the JPEG before the worker can move or discard it. EXIF, sampled JPEG
decode and orientation then run independently on a single background lane.
Once the current shot is eligible, it has 1.8 s to acquire the sampled JPEG and
both layout anchors. This is a start deadline, not a cutoff partway through the
680 ms movement. A new shot or opening the film tray or review takes priority.
Neither a late thumbnail nor closing a tray can replay a retired movement.

Only the latest contact holds a small image (384-pixel long edge, no viewfinder
readback); an older completion cannot replace it. Drawing the contact never
captures touch events. A job that has already been handed off may finish after
leaving the camera. Closing the finder does not claim success for a pending
capture. The app cannot promise survival of a process kill before journalling.

## Reproduce before shipping

Use the normal [debug build](../README.md#build-from-source), not a production
install containing your only copy of a photograph.

```sh
./gradlew :app:testDebugUnitTest --tests '*.SpCamera*Test' --tests '*.TranslationKeysTest'
```

Host checks drive state transitions, callback ordering, file/EXIF handling,
touch targets and layout. They do **not** exercise a physical shutter, audio,
haptics, CameraX hardware, thermal behaviour or MediaStore publication.

**Device checklist** (perform before making claims about those features):

1. Deny once, deny permanently, grant from Settings, rotate, background and
   resume. Check both orientations and reduced motion. Try portrait, a short
   landscape window, TalkBack and enlarged system text.
2. Test 1× rear RAW + JPEG if supported, a 2× crop, a front-camera mirror and
   a JPEG-only device. Frame a line of text and a bright window. Compare the
   saved orientation, crop and sidecar with the editor and exported file.
3. Meter two different spots quickly, change lenses mid-request, move one
   exposure stop in device steps and reset. Verify small slow drags also
   change film EV. Cancel a timer with Back and with screen-off.
4. On a fresh test profile, take successive shots while an editor job is
   active. Confirm one shutter per release, no background countdown capture,
   truthful queue/progress, and no success animation on a missing file.
   Check the retained original and recipe after a failed export.
5. Compare press → CameraX start, start → file callback, callback → journal,
   journal → next accepted press and journal → published print **separately**.
   Use the same device, lens, scene, zoom, RAW setting and stock on both builds.
   Count failed and dropped attempts and record the actual capture and render
   dimensions. Never substitute animation duration for measured latency.

## One-thumb lens and a light table

Tap an available focal stop or roll the lens scale sideways. The range comes
from the active camera, not hard-coded lens names. One unit of the drag scale
corresponds to a ratio, not a fixed addition to zoom. A ratchet marks crossings;
continuous events are coalesced once per display frame plus a final drain.
The transient gesture target is not a claim about the lens. The resting
readout follows CameraX. Only settled, acknowledged 1× framing can select RAW.
Existing pinch-to-zoom is independent of the scale's pointer target.

Tap a retained frame for the editor. While development is pending, a tap
opens an existing preview instead; without pixels it reports the pending
job. It never opens the editor automatically when the job finishes. Hold
the frame for an in-place light table if a preview exists. The two tabs show the oriented camera JPEG
thumbnail and the developed thumbnail **for that same exposure**, when
available. These are small previews, not the DNG or full-size proofs. A tab
without pixels stays disabled. Each fits independently: a print may be
square, an original may be uncropped, or RAW framing may differ. There is
no simulated wipe and no extra decode, export or database write. Closing
returns to the same finder. A change of exposure ID, camera session or
foreground state clears review. The shutter, timer, sensor controls and
hardware-trigger path cannot initiate capture behind it.

The status stays with the photo: queued, developing, ready (even when the
print preview is missing), not developed, or kept in the app. If a private
capture fell back to another file or saving the recipe failed, review the
recipe before exporting. **Edit original** opens the retained JPEG or DNG,
never the developed print, and is unavailable while the job is pending.
The action checks the latest shot ID and original URI again at the tap.
An original that could not be retained still uses temporary-file recovery
via the finder thumbnail. Reviewing a frame does not dismiss a failure
notice for a different exposure.

长按最近一张，可在同一页查看显影进度和结果。显影时如果已有预览，轻点也能
查看。显影缩略图缺失不代表显影失败。原片保留后可直接点“编辑原片”，不对已
显影的照片再套一次胶片。

The light table is optional, never an automatic interruption. Reduced
motion removes its lift and crossfade. Test fixtures validate the Compose
interactions with sample pixels and do not substitute for device checks of
focus, exposure latency, thumbnail delivery, haptics or physical lens changes.
