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
| 看原片 | 点左侧缩略图；若原片及配方还未安全入库，可等候或再次点击取消 | 编辑器打开原始影像，沿用成功保存的配方。原片和相册里的显影成片不是同一份。 |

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
- A supported rear lens may bind RAW + JPEG. Use a valid DNG only after
  confirmed physical-camera identity and framing: the fixed full sensor can
  be cropped in the linear domain for settled digital zoom. When an aggregate actually offers RAW
  but the physical field is uncertain, the shutter can still run; compare the
  actual same-shot pixels before applying a digital crop. If this check is
  inconclusive the DNG remains editable, without a speculative crop or
  silently publishing its JPEG companion. A known JPEG-only capture requests
  consent if RAW was preferred. Front captures use JPEG. A separately
  selected experimental Camera2 maximum RAW route requires the actual public
  capabilities, regular Bayer output, same-frame metadata and resource checks;
  ordinary capture remains default. Device support is not inferred from a
  model name; no physical-device maximum pixel count is implied here.
- A tap, the hardware camera/volume key release and a self-timer use the
  same readiness check: foreground, working stream, open camera, no
  outstanding exposure/zoom change, no current write and fewer than eight
  pending shots, including unfinished journals recovered from an earlier
  process. This is **not** continuous high-speed burst mode. Take another shot as soon as the first is handed off; there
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

Only the latest contact holds live image references (384-pixel thumbnail and,
when available, a proof up to 1440 pixels; no viewfinder readback). Older
unfinished journals remain counted, even after recovery of a backlog larger
than the recent-shot history; up to 24 completed receipt entries are kept.
A new shutter or a more authoritative RAW proof can reject a still-running
optional JPEG proof. An allocation that was never published is released
immediately, but a bitmap a view or archive reader may be using is not
recycled. An obsolete optional RAW proof stops at the next sample row.
None of these events cancels the actual queued development or changes its
source, crop, color, or gallery publication. Drawing the contact never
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
readout follows actual Camera2/CameraX optics and confirmed framing. A fixed
sensor's acknowledged digital zoom can develop its real linear RAW crop.
Existing pinch-to-zoom is independent of the scale's pointer target.

Tap the recent frame to review its real saved print in an available system
photo viewer. If no suitable viewer responds, the Camera presents a read-only
preview or the truthful pending state; it never opens the editor automatically.
Hold the frame to deliberately open a light table or original-edit action.
The original proof is identified as the actual decoded RAW view or the same-shot
camera JPEG, not an enlarged tiny thumbnail; the second tab is the developed
print for the same exposure. A tab without pixels stays unavailable. Each
fits its own actual geometry. Closing returns to the same finder; safely
rebind the lens and restore the supported zoom/exposure on return. The
shutter and timer cannot trigger behind a review.

The status stays with the photo: queued, developing, ready (even when the
print preview is missing), not developed, or kept in the app. If a private
capture fell back to another file or saving the recipe failed, review the
recipe before exporting. **Edit original** opens the retained JPEG or DNG,
never the developed print. It may open as soon as the original and recipe
are durable, even before the separate gallery write is finished. A tap can
wait for that handoff; another tap cancels. The action checks the latest
shot ID and original URI again before opening.
An original that could not be retained still uses temporary-file recovery
via the finder thumbnail. Reviewing a frame does not dismiss a failure
notice for a different exposure.

轻点相机左下角最近一张，直接编辑已保留的原片；若尚未安全入库，可等候，重复轻点可取消等待。长按进入原片与成片对照，系统相册中的成片仍是独立文件。显影缩略图缺失不代表显影失败；回到相机时根据实际镜头能力恢复倍率和曝光。编辑以真实保留的 DNG 或 JPEG 为起点，不对已显影的照片再套一次胶片。

The light table is optional, never an automatic interruption. Reduced
motion removes its lift and crossfade. Test fixtures validate the Compose
interactions with sample pixels and do not substitute for device checks of
focus, exposure latency, thumbnail delivery, haptics or physical lens changes.

### Check the actual saved JPEG

The exposure's source label follows the **retained** file, not the RAW preference
or a requested camera mode. For example, a RAW+JPEG session can develop a
JPEG because of zoom or a RAW decode failure. The capture tab identifies a real RAW linear proof when available, or the
companion camera JPEG; a JPEG is never presented as a RAW rendering.

A magnifier and **100%** appear over an eligible print. Tap a point in that
print to inspect the corresponding region of the saved JPEG; the accessibility
action selects its centre. The read uses the same descriptor for a cancellable
digest check and region decode. It only runs on request, rejects mismatched
or inaccessible files and does not expand a thumbnail. The patch is capped
at 1024 pixels per dimension with no subsampling or subsequent enlargement.
It is not a full-image decode, HDR display proof, or lens-resolution estimate.
A second tap or Back returns to the contact sheet. The 100% inspection is
separate from the finder's square **1:1** crop.

成片标签中的 DNG 或 JPEG 是实际用于显影的原片格式，不是“优先 RAW”的开关值。
拍摄缩略图明确区分真实 RAW 线性预览和同快门 JPEG，不把已显影版当作原片。看到放大镜和 **100%** 时，轻点成片中的一个位置，
可按原像素查看该处细节；再点一次或返回即可查看全图。缩略图不能用来判断成片锐度。
若成片被替换、无权读取或无法核对，不会拿放大的缩略图顶替。

## 拍摄前：确定原片来源

后置相机支持 RAW 时，轻点 **RAW / JPG** 标记，选择「优先拍摄 RAW」或「相机 JPEG」。
菜单也保留网格和水平仪。标记表示按当前取景将优先尝试的来源，**不是**成片承诺。
若大字体下显示网格图标，也可通过该按钮打开同一菜单。

- 优先 RAW：只有已确认物理镜头和实际取景的 DNG 才进入 RAW 显影。固定视场可先取完整原生 RAW，再按已确认数字倍率在线性域裁切。未知取景、读取失败或实际镜头不匹配时用同快门已构图 JPEG，保留有效 DNG，不插值冒充像素。
- 实验性的最高原生 RAW：在设备公开真实 Camera2 最大 Bayer RAW、同帧元数据和资源条件支持时才手选。正常 CameraX 捕获仍是默认；设备标称分辨率不等于实际已验证的最高捕获像素。
- 出片预设中的 RAW 场景白平衡只作用于快门后的 RAW 显影。可选择原拍摄时、日光、钨丝灯、自定，或手选兼容 DNG 的室内输入标定实验；已有 JPEG 保留相机白平衡，默认和历史配方不变。
- 相机 JPEG：使用 CameraX 提供的 JPEG 作底片。它已经过设备处理，但不等于厂商自带相机的算法或 HDR。
- 切换原片来源可能重新连接相机。确认构图和曝光后再拍。切换不会改动已拍照片，也不会更换胶片。按住缩略图查看实际显影来源。

## 从成片回到底片

- 想调胶片、曝光、印片或方画幅，轻点相机缩略图或从图库打开「原片库」；长按相机缩略图用于对照。编辑对象是保留的 DNG 或相机 JPEG，配方单独保存在本机。修改、撤销、重做都以原片为起点，不改写原片。
- 原片库支持按 RAW/JPEG 筛选、显示存储占用及复制原始文件并核验 SHA-256。原片不自动删除；卸载或清除应用数据会移除私有原片。复制原片仅复制源文件，不含完整配方或成片关系。
- 从图库、系统选图或分享打开一张本机可核实的显影成片，先看到成片预览。选「编辑原片」会打开对应原片和**当前**配方。如果后来调过参数，不会悄悄覆盖成拍摄时的值。只有明确选「将成片作为新图再处理」，成片才会作为新输入。
- 原片缺失、配方明确被清除或同一成片对应多张原片或多份不明确配方时，不猜测。只在已核实原片和对应版本配方仍存在且未明确重置时恢复。仍可查看成片，也可明确选择重新处理；仅查看或返回不会对它二次显影。
- 从同一系统相册地址打开一张已登记的成片，即使系统隐藏了 GPS、行内容被替换或大小不明，也只会提示查看，不会仅凭相册编号找回底片。
- 这不是可随图带走的 XMP。公开照片里不增加内部标识或配方。本机索引不参与备份。清除数据、换机、较早版本导出的旧照片、从其他地址打开且第三方重编码、系统隐去位置导致字节变化或提供方不报告大小时，可能无法识别，仍按普通导入处理。未明确建立经核实关联的其他批量套用或普通另存照片不在自动关联范围。

### Private print receipts

The local index is restricted to **camera-developed prints**. It contains hashes
and the internal negative name, no pixels. Before publication, the encoder already
has the final byte count and SHA-256 (including published EXIF). Reserve a
binding to the intended retained original, its verified bytes and the frozen
recipe there. Before any public row is committed, its unique stable MediaStore
URI and pending receipt are made durable. An interrupted publication can be
reconciled only when the recorded public row is actually published, its bytes
match the print receipt, and the retained negative still matches. Ambiguous or
changed data permits review but never guessing a different negative. This
intentionally favours missing a link over editing the wrong exposure.

A JPEG from the **RAW / Files** system document picker goes through the same
review as a Photo Picker or gallery open. Only the image-only picker can supply
an image-type fallback when neither name nor MIME type is usable. Cancelling
either picker leaves a pending selection alone.

On an ordinary open, only query the selected URI's size if an index exists. A
matching size permits a cancellable worker to check the stream, then an exact
retained negative, its digest and readable recipe. There is no gallery search or
filename inference. A hash of the exact published MediaStore URI is only
a negative check: redacted bytes, an unknown size or a recycled row that now
points to another valid print must not grant access to any negative. A second check before accepting “Edit original” handles deletion
while the dialog is open. Dismissal, a newer selection or failed verification never
silently converts the print into an editable input. Unrecognised files retain their
ordinary import behaviour; neither a changed public JPEG nor a newly installed copy
of the app is guaranteed to recognise an earlier print.

## Separating the negative, the JPEG and a second film pass

A capture and an edit with matching settings should both read the original,
never a previous print. To check the engineering consequence of a *deliberate*
second film pass, run this offline host control from the repository root.
It uses generated numerical patches, not a real camera, test chart brand,
phone, human face or manufacturer's profile. Prerequisites: C++17, Python
3 with NumPy and FFmpeg with MJPEG support. No personal data is read.

```sh
set -eu
root="$PWD"
out="$(mktemp -d)"
(
  cd engine/spektra-core/src/main/cpp
  c++ -std=c++17 -O2 -DNDEBUG -pthread -I. -I"$root/tools/parity" \
    "$root/tools/quality/photo_pair.cpp" spektra.cpp gpu/*.cpp kernels/*.cpp \
    io/*.cpp model/*.cpp profiles/*.cpp runtime/*.cpp runtime/stages/*.cpp \
    -o "$out/photo_pair"
)
c++ -std=c++17 -O2 tools/quality/camera_fixture.cpp -o "$out/camera_fixture"
python3 tools/qa/portable_suite.py --init --pattern test_camera_control.py quality
for route in fast exact; do
  python3 tools/quality/camera_control.py --probe "$out/photo_pair" \
    --fixture "$out/camera_fixture" --route "$route" --output "$out/$route.json"
done
```

Optionally add `--reference /path/to/ciede2000testdata.txt` to check the colour
metric against the 34 supplementary pairs from
[Sharma, Wu and Dalal](https://hajim.rochester.edu/ece/sites/gsharma/ciede2000/).
The table is not packaged and no download occurs. Without it, the report's
`de_maxerror` is null. The result JSON contains hashes and measurements, not
pictures. Each leg is a new native process with the same 512 × 384 source,
a 32 mm film gate, classic intent, centre-weighted metering, 4 EV halation
headroom and EDR. The grain branch enables grain and glare together; it is
not a test of either in isolation. “Fast” requests accelerated export but
this host build uses the CPU fallback.

- Compare native float output before a +0.50 EV edit and after replaying
  the initial settings. A mismatch is a hard failure. This is not a test
  of editor history persistence; that is a separate Kotlin test.
- Compare the 24 patch centres after only a host JPEG round trip and after
  explicitly feeding that JPEG back through the film engine. A separate
  8-bit no-codec control isolates the second pass from JPEG compression.
- Contrast is the 8-, 4-, 2- and 1-pixel bar response relative to a broad
  grey step. It is neither optical MTF nor evidence for adding sharpness.
  The scanner-unsharp-off control changes one amount only.
- A second-pass difference demonstrates a risk, **not** that a given
  camera applied film twice. FFmpeg, a synthetic low-resolution chart and
  the host CPU do not measure Android's JPEG, RAW, HDR or camera ISP path.

## Camera receipt → single-image editor export (opt-in host proof)

This fixture lives outside all app source sets. It is **not** an APK, a
CameraX sensor test, an Android ABI check or a timing benchmark. It uses
synthetic JPEGs, the app's actual camera development path, real production
Kotlin and Linux JNI, and Robolectric native graphics on API 35. It replaces
MediaStore and supplies the user's edit choice programmatically. The queue,
permission grants, hardware shutter, real process death, DNG, vendor ISP,
gain maps and on-device GPU are out of scope.

An already-built host test environment is required. Use a dedicated,
trusted Linux checkout. Prepare these local inputs; no dependency or
SDK is fetched and no personal photo is opened by the runner:

* `$IN/main/`: current Kotlin/JVM debug classes for the app and engine,
  as class directories, including the app's internal declarations.
  `$BUILD_COMMIT` is the full **local** source revision used for these
  classes and resources. The tool refuses changed tracked input trees;
  the operator is responsible for clean prebuilt outputs, not just a tag.
* Three UTF-8 files of absolute, colon-separated local classpath entries
  in `$IN`: `tools-path` (Kotlin embeddable compiler and dependencies),
  `compile-tests-path` (test compile dependencies, including Android
  stubs and generated R classes) and `test-path` (test runtime, generated
  resources, Robolectric test config and app manifest). Use this checkout's
  versions, Kotlin Compose compiler plugin `$PLUGIN`, JDK 21, JUnit 4.13
  and the already provisioned Robolectric SDK jars in `$ANDROID_JARS`.
  These text files are local inputs, not standard Gradle export filenames.
* Your own trusted, locally built `libspektra.so`. For example, compile
  the production translation units serially, using the JDK's JNI headers,
  without Android-only APIs or mock engine substitutions. Check the file
  hash before reuse. A matching hash is not a substitute for provenance.

```sh
set -eu
tmp="$(mktemp -d)"
(
  cd engine/spektra-core/src/main/cpp
  for src in spektra_jni.cpp spektra.cpp gpu/*.cpp kernels/*.cpp io/*.cpp \
             model/*.cpp profiles/*.cpp runtime/*.cpp runtime/stages/*.cpp; do
    obj="$(printf '%s' "$src" | tr / _)"
    c++ -O2 -fPIC -DNDEBUG -std=c++17 -pthread -I. \
      -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/linux" \
      -c "$src" -o "$tmp/$obj.o"
  done
  c++ -pthread -shared -Wl,-z,defs "$tmp"/*.o -o "$tmp/libspektra.so"
)
sha256sum "$tmp/libspektra.so"
# Supply EXPECTED_SHA256 from your trusted build, not an unknown binary.
python3 tools/quality/camera_reopen.py \
  --inputs "$IN" --compiled-at "$BUILD_COMMIT" --compose-plugin "$PLUGIN" \
  --android-jars "$ANDROID_JARS" --library "$tmp/libspektra.so" \
  --sha256 "$EXPECTED_SHA256" --out "$tmp/receipt"
```

Both Fast with fast noise and Exact without fast noise must complete in
separate JVMs. The generated 384 × 288 chart is processed as a square 800T
print, a rotated Portra 400, mirrored Provia 100F and its same-input LC
variant. The selected print has a real byte-derived receipt. A new editor
session restores the linked negative and persisted recipe. Re-export and
undo must independently yield the original JPEG bytes, not only matching
settings. A +0.5 EV edit must change pixel values. The deliberate second
pass is the explicit **use print as new image** control; it must differ
even without cropping a square twice. `proof.json` appears only after
all checks pass. It compares each route to its own first result, never
requires Fast to equal Exact and contains no virtual-clock performance data.
