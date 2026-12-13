# Darkroom captures · 界面实绘

The English and Simplified Chinese overview images are the app's Compose UI, rendered at
390 × 844 mdpi with Android API 35 Robolectric native graphics and sample state.
They show the library, stock chooser, 800T halation panel and comparison control.
They are not photographs of a device or measurements of animation speed.

The comparison uses [Hong Kong night street](https://commons.wikimedia.org/wiki/File:Hong_Kong_night_street.jpg)
by Wilfredo Rodríguez (2013, CC0). The left side uses the JPEG. The right side and selected
film panel use the same 2714 × 2549 native CPU Fast render: CineStill 800T and Kodak Vision
2383, the stock’s 4 EV headroom, centre-weighted metering (+0.553 EV), extended dynamic
range, grain and glare enabled. This is stock selection, not the Night preset. The paired
details show the centre at 4× relative to the fitted previews. No personal library or edit
history was used.

The photo-proof screens use that same CC0 scene. The main view is the full 800T render.
For the cards, the host engine uses a 301 × 283 linear proxy prepared from the source, then
a CPU Fast preview up to 240 px with centre metering, extended range, glare, and the stock’s
paper (a direct scan for slides). Grain is off; only 800T retains active halation at 4 EV.
The Compose capture supplies these native outputs as sample tiles, not a phone JNI run or
benchmark.

Film covers: [Silverphase attribution and terms](../../../app/src/main/assets/legal/silverphase/ARTWORK.md),
including CC BY-SA 4.0 for the covered artwork. See [third-party notices](../../../NOTICE.md)
for licensing details. The [vector banner](../../brand/darkroom.svg) is an illustration, not
a rendering comparison.

这些图片来自 Android 35 主机端的 Compose 实绘，采用示例状态，并非手机截图或流畅度测试。
对比图左侧为上面注明来源的 CC0 原片，右侧为本地 CPU 快速路线的 800T 与 Vision 2383 输出。
光晕面板和对比图右侧使用同一张 2714 × 2549 的渲染结果，保留 800T 的默认 4 EV 高光余量，未套用夜景预设。
下方并排显示画面中心的细节，放大 4 倍是相对于适屏预览而言。
试片界面的主图仍为上述 800T 成片。卡片来自同一张 CC0 原片的 301 × 283 线性缩略图，
由主机原生引擎生成长边 240 像素的快速预览，省略颗粒，仅 800T 保留 4 EV 光晕高光余量。
界面用这些结果作示例，并非在手机上调用引擎录制。
封面横幅是插画，不代表胶片实测结果。

<a id="reference-photos"></a>
## 800T comparison · 高光对比

The [four comparison panels](../../editing.md#compare-highlights-on-this-photo) show **only the
dialog surface** on the same API 35 host, in a 390 × 844 dp English layout and a 320 × 600 dp
Simplified Chinese layout. The inputs are public [CC0 1.0](https://creativecommons.org/publicdomain/zero/1.0/)
photographs, not pictures from an app user.

| Scene | Original JPEG · SHA-256 | Linear RGB proxy → native preview |
| :--- | :--- | :--- |
| [Oia, Santorini](https://commons.wikimedia.org/wiki/File:Oia,_Santorini_%2835375544490%29.jpg) by Joe deSousa (2016) | 5856 × 3909 · `00e369a023adfba29300d4ce9efb196f9365f6bf1bf0495bb0ecd46116109269` | 308 × 205 → 240 × 160 |
| [Hong Kong night street](https://commons.wikimedia.org/wiki/File:Hong_Kong_night_street.jpg) by Wilfredo Rodríguez (2013) | 2714 × 2549 · `c7f8836356b8057f82130dab553f8814fb026ccf1479863c6b7be8089109e281` | 301 × 283 → 240 × 226 |

These are native CPU Fast previews of 800T on Vision 2383. Each set uses the same source,
centre-weighted auto exposure, extended dynamic range, profile halation at strength 1, glare on
and grain off. Only highlight headroom changes (0, 1 or 4 EV). The host supplies the resulting
pixels to the app’s comparison dialog. The previews illustrate differences in highlight
brightness, not halo size at export resolution or handset performance.

对比框来自应用本身。白天和夜间各使用一张上表中的 CC0 原片，先生成线性缩略图，再调用原生引擎试片。
同一组只改变高光余量，保留自动测光和光晕，关闭颗粒。截图里的「当前」是原设置，橙色边框是正在看的小样。

<a id="small-screen"></a>
## More Tools at 320 dp · 窄屏工具面板

| Unconstrained panel · 调整前 | Adaptive panel · 调整后 |
| :---: | :---: |
| <img src="tools-control.png" width="260" alt="Large type leaves no photo above the tools in the control layout"> | <img src="tools-compact.png" width="260" alt="The fitted photo returns and the histogram sits to its right"> |

Same API 35 Compose host and phone shell, 320 × 600 mdpi, English, 1.75× font setting,
reduced motion. The control is the source immediately before this layout change, **not**
a capture of a published APK. The fixture uses the CC0 Oia 4 EV preview above; its file
name, dimension label and menu actions are test data. With Tools open, the available
image height in this case changed from 0 to 84 px. A 240 px test keyboard inset left
52 px. The controls still scroll to the end. These are measurements of a test layout,
not a promise about every screen, font or keyboard.

同一套应用界面，使用大字号和上面的 CC0 白天小样。左图是改动前的对照，右图是自适应布局：
照片重新出现在面板上方，直方图让到旁边。文件名、尺寸标签与菜单操作均为测试数据。
两图来自主机上的 Compose 测试，非真机截图。
