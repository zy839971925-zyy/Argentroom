![Argentroom · 日光、蓝调时刻与钨丝灯](docs/brand/darkroom.svg)

<h1 align="center">Argentroom</h1>

<p align="center">
  <strong>一间装进口袋的 Android 暗房</strong><br>
  保留一张底片，试印不同的光。
</p>

<p align="center">
  <a href="https://github.com/zy839971925-zyy/Argentroom/releases/latest"><strong>下载正式版 APK</strong></a>　·　
  <a href="docs/getting-started.md">入门</a>　·　
  <a href="#成像原理">成像原理</a>　·　
  <a href="#从源码构建">构建</a>　·　
  <a href="README.md">English</a>
</p>

<p align="center">
  <img src="docs/images/darkroom/zh-gallery.png" width="24%" alt="图库">
  <img src="docs/images/darkroom/zh-stocks.png" width="24%" alt="胶片选择">
  <img src="docs/images/darkroom/zh-film.png" width="24%" alt="800T 光晕">
  <img src="docs/images/darkroom/zh-compare.png" width="24%" alt="原图对比与 4 倍预览细节">
</p>

<p align="center"><sub>图库　／　选片　／　800T 光晕　／　局部对比　·　<a href="docs/images/darkroom/README.md">早期版本 Compose 样例与图片来源</a></sub></p>

在 Argentroom 里，同一张照片可以有许多种印法。你可以用 800T 冲印傍晚的街景，观察灯牌边缘的红晕，也可以选一卷黑白片，靠相纸的反差把人影从暮色里分出来。原片与编辑配方分开保存，随时可以从头试印。

[**125** 款胶片配置 · **13** 种印放介质](docs/films-and-papers.md)　／　[**125** 组起始配方](docs/PRESETS.md)　／　[版本记录](https://github.com/zy839971925-zyy/Argentroom/releases)

## 第一张试印

从 [GitHub Releases](https://github.com/zy839971925-zyy/Argentroom/releases/latest) 的 **Assets** 下载正式 APK。需 **Android 7.0（API 24）或更高版本、ARM64 系统**。首次打开可以跳过授权，用系统照片选择器只打开一张照片。

1. **取景或导入。** 选一张熟悉的照片，或在应用里轻点测光后拍摄。支持的 RAW / DNG 可通过 LibRaw 解码。取景器显示拍摄画面，冲印在按下快门后进行。
2. **挑一卷片。** 点胶片列表里星标旁的图片按钮，把包装换成这张照片的试片。小样省略颗粒，最后到大图里检查纹理。选片可能连带更换默认相纸，做对照时记得把纸调回同一款。
3. **看一处细节。** 拖动「对比原图」的分界线。有足够空间时，用 2× 或 4× 局部预览看发丝、树影或灯牌边缘。先用简洁模式定明暗与构图，再切到专业模式调曲线和蒙版，编辑会保留。
4. **留一张成片。** 导出新文件。以后在图库中打开能识别来源的相机成片，选择「编辑原片」，就能从保留的底片重新冲印，避免把颗粒和反差叠加两次。

[拍摄与底片](docs/CAMERA_DRIVE.md) · [编辑与历史记录](docs/editing.md) · [试片说明](docs/films-and-papers.md#try-your-own-frame) · [常见问题](docs/faq.md)

> **本地处理与更新**  
> 照片处理无需账号或网络。默认离线构建移除更新相关权限。官方 GitHub 发行包可联网检查更新，可选每日检查和提前下载，安装由 Android 确认。升级需要签名一致且版本代码更高。测试包可能使用不同签名，卸载前请备份原片与作品，应用私有数据会被删除。[更新说明](docs/releases/v1.3.10.md)

## 看光线选片

| 画面 | 胶片与印材 | 只改一项，观察哪里发生变化 |
| :--- | :--- | :--- |
| 窗边人像 | Portra 400 · Portra Endura | 固定底片，换到 Supra Endura。看脸颊过渡到窗光的位置，再看白墙。 |
| 午后硬光 | Tri-X 400 · Multigrade | 从 2 号反差调到 3 号。看阴影里的织物还能分出多少层次。 |
| 夜色里的灯牌 | CineStill 800T · Vision 2383 | 开关光晕，盯着亮字外侧的暗墙。白天可以看玻璃上的太阳反光。 |

<details>
<summary><strong>展开接触印样 · 同一个场景，25 款胶片</strong></summary>

![25 款胶片对同一合成场景的渲染](docs/images/film-contact.png)

对照 **12 · 800T** 和 **24 · Vision3 500T**。两者都用 Vision 2383 印放。先看太阳外缘，再看远离太阳的天空。这张[合成测试图](docs/films-and-papers.md#one-target-25-profiles)便于比较模型，不能代替实拍标定。

</details>

### 三个容易混淆的调节

- **相机曝光**影响拍摄时记录的信号。窗外已经过曝时，先检查测光菜单里的曝光补偿。
- **底片曝光**改变送入乳剂模型的光量。自动印放补偿可能把中灰拉回原位，此时要看肤色和高光层次。
- **成片亮度**适合在底片效果已经满意时整体提亮。用[曝光对照](docs/LIGHT_BRACKETS.md)比较同一张照片，比只看 EV 数字更直观。

## Film Lab

<details>
<summary><strong>展开实验手册 · 同点取样、显影、反转片与纸白</strong></summary>

**树叶为什么发黄？** 固定曝光、胶片和印片，在「色彩路径」里对比「经典」与「均衡」。先看灰墙，再看叶片。用灯光片时，留意有没有再加一层琥珀色滤镜。[色彩实验记录](docs/FILM_LAB.md)区分了原本的胶片风格、输入色域丢失与模型误差。

**对准同一片叶子。** 在手机编辑器里打开「用这张照片对比色彩」，拖动分界线，开启「同点取样」。依次点绿叶、灰墙和人脸，[看懂这四个数](docs/PLATE_LENS.md)。选好再应用，不满意就收起，原来的设置不变。

**同一张底片，换纸看叶色。** 试试 800T＋2383，选择「均衡」，在印材下展开「绿叶试印」。交替看树叶、肤色和阴影。这里只切换印材，不动底片，也不会自动套用。[试印记录](docs/data/foliage.csv)保留了不如原配的结果。

**试试社区仿色。** 在相机或编辑器的胶片列表里选 [Film Lab → 徕卡仿色](docs/COMMUNITY_DISPLAY.md)。它把 Provia 100F 正片直扫和 Ying Wang 的 filmic 显示效果合成一张预设卡。换回普通 Provia，就能比较同一面白墙的冷暖；另选任意胶片也会移除仿色。它不是徕卡官方配置，不用于校正黄绿。**线性或非 sRGB 输出会跳过仿色**，不会替你改色域。

**不换纸，单看显影。** 在「专业 → 显影 → 对照显影强度（DIR）」里试试 100% 和 75%。先看叶色，再看灰墙、肤色和暗部。偏黄减轻了，叶子也可能变暗、变灰。[成像对照](docs/DEVELOPMENT_PROOF.md)说明了为什么不能给所有胶片统一减量。

**分清高光和光晕。** 在绿叶试印或 800T 光晕的照片对比中，打开「标出通道极限」。琥珀色表示至少一个通道到了 255，冰蓝色表示至少一个通道到了 0。条纹只标记小预览里的数值，不写进照片，也不能据此判定 RAW 或导出文件丢失了细节。

**从绿色追到光谱。** 打开当前底片或印片曲线，点 525 nm，同时对齐感光度和染料密度。负片还可以看未曝光的片基。切到 [Prism 64](docs/OPTICAL_SUPPORT.md)，紫光区域的四个估算波长有单独标记。原版 Kodachrome 64 保持不变。

**只换一个变量。** 选 Kodachrome 25 或 64 直扫，在「胶片 → 对照两款反转片」里拖动分界线。用 [Quartz](docs/SLIDE_TRANSMISSION.md#4-quartz-25) 看受光白墙的高光和层次，用 [Prism](docs/OPTICAL_SUPPORT.md) 看绿叶和白墙的相对颜色。只有点「应用」才会换片，两款实验模型都能切回原版。

**纸白会影响叶色吗？** 选一款彩负，在「专业 → 印放」选 Ultra Endura 或 [Lumen 40](docs/REFLECTION_SUPPORT.md)，拖动分界线试印。白墙变亮之后，再看人脸和高光的细节。Lumen 40 是独立的实验相纸，不会替换原来的 Ultra。

**试一次电影冲印。** 进入「Film Lab · 实验」，选 Double-X 5222 搭配 Silver Print 2302。固定印片显影 5:00，再比较负片 4:00、6:30 和 12:00，观察暗部和高光如何分开。每档都使用独立的感光特性曲线，不是反差滑块。原有 117 款胶片、9 种印放介质不变，新增[八款胶片和四种印放介质](docs/FILM_LAB.md#the-twelve-materials)，并标明拟合依据。当前分支的新功能不一定已进入正式安装包。

[绿色对照色卡](docs/images/stock-plate.svg) · [逐款胶片的色彩记录](docs/data/colour-audit.csv) · [绿叶为什么偏黄、测试边界与实机复测](docs/FILM_LAB_VALIDATION.md)

</details>

## 成像原理

**为什么灯牌旁边的墙会变红？** 单个 3D LUT 只根据当前像素的 RGB 查表。两块数值相同的暗墙，即使只有一块紧挨霓虹灯，查表结果也相同。光晕要考虑亮光从哪里来、离墙面有多远。Argentroom 在模拟材料响应的同时，也计算像素之间的影响。

```mermaid
flowchart TD
  A["相机或相册"] --> B["线性 RGB"]
  R["RAW / DNG"] --> L["LibRaw"] --> B
  B --> F["估算光谱与胶片曝光"]
  F --> D["显影与密度"]
  D --> E["放大机与滤色"] --> P["相纸或印片"] --> S["扫描"]
  D -->|直扫| S
  S --> O["调色、蒙版与输出"]
  B -->|场景线性输入| T["32 位浮点 TIFF"]
```

1. **从 RGB 到曝光。** 不同的光谱可以产生相同的 RGB。引擎估算一种可能的光谱分布，再根据乳剂对不同波长的敏感度计算曝光。已经被 JPEG 截掉的高光细节无法由此恢复。
2. **从曝光到密度。** 特性曲线决定阴影、中间调和高光如何落在底片上。彩色材料要考虑染料与层间作用，银盐黑白片使用中性通道。散射、背层反射和颗粒还会改变局部结构。
3. **从底片到相纸。** 模拟放大机的光经过滤色和底片，落在具有自身响应曲线的印材上。换纸会改变反差、纸白与颜色。反转片可以直接扫描，跳过这一步。
4. **从密度到文件。** 扫描模型把密度转回颜色。应用再处理调色、蒙版、相框和输出转换。导出配方可以保留编辑参数，导出 `.cube` 或 CLF 时只采样颜色映射，无法带走依赖邻域的光晕和随机颗粒。

[模型原理](docs/how-it-works.md) · [材料来源](docs/UPSTREAM_PARITY.md) · [输入色彩测试](docs/INGRESS_CHART.md)

### 800T 的高光余量

这里的 800T 基于 Vision3 500T，调整了背层与光晕模型，缺少独立实测的 800T 光谱。遇到日光下白墙泛白，先保留光晕强度，把「跟随胶片」的高光余量从默认 **4 EV** 调到 **1 EV**。即使设为 0 EV，原有亮部仍可产生光晕。要关闭背层反射与额外提升，请将强度归零。

| 近白像素占比 · Fast / Vision 2383 / 强度 1 | 0 EV | 1 EV | 4 EV |
| :--- | ---: | ---: | ---: |
| Oia 日景 · 650 × 434 | 0% | 0% | 33.948% |
| 香港夜景 · 542 × 509 | 0.019% | 0.248% | 2.181% |

同样减少 3 EV，日景中大片白墙的变化远大于夜景。这里统计的是编码后 sRGB 加权亮度达到 245/255 的像素比例，不能据此推算光晕半径或 RAW 过曝面积。[测试条件与复现](docs/films-and-papers.md#one-target-25-profiles) · [边缘黑线排查](docs/HALATION_RIMS.md)

## 导出与性能

| 目标 | 文件 | 需要留意 |
| :--- | :--- | :--- |
| 分享成片 | JPEG · sRGB | 有损压缩。Ultra HDR JPEG 需要 Android 14+ 和 sRGB 基底，显示效果还取决于查看器与屏幕。 |
| 无损保存 | PNG 8 位 | 默认格式。颗粒丰富时文件会更大。 |
| 继续精修 | PNG / TIFF 16 位 | 保留更多色阶，适合后续调色。 |
| 保留浮点结果 | 渲染后 TIFF 32F | 包含胶片效果，需支持浮点数据的软件。 |
| 交给其他软件显影 | 场景线性输入 TIFF 32F | 旁路胶片模拟，沿用输入原色，不嵌入 ICC。 |

**Fast 与 Exact 决定计算方式。** 预览使用缩小的线性图像和 Fast 路线。导出从全分辨率原片开始，Fast 可把印放与扫描合成查找表。导出面板可为本次选择 Exact，使用较慢的 CPU 参考计算，在需要与参考值对齐的步骤采用双精度。颗粒分布和局部色彩可能变化，预览仍走 Fast。

**CPU 与 Vulkan 决定在哪里算。** Fast 会把适合并行计算的步骤交给兼容的 GPU。驱动、内存预算或配方不合适时，计算留在 CPU。部分噪声配方会主动在 CPU 上完成胶片阶段，省去图像来回传输。处理大图时，符合条件的分块可共用加颗粒前的曝光与光晕结果，内存不足时按块重算。

**导出慢在哪一步？** 单张保存后打开「设置 → 诊断与错误日志」，查看耗时分解，把读取、渲染、编码和写入分开看。复用已保存文件的耗时不能代表重新渲染。[导出与元数据](docs/exporting.md) · [800T 分块对照](docs/PERF_EDGE_EXPORT.md) · [真机计时方法](docs/RELEASE_CHECKLIST.md#measure-a-phone)

## 从源码构建

使用 JDK 21、Android SDK 平台 37.0 和 36、Build Tools 36.0.0、NDK 28.2.13676358 和 CMake 3.22.1。首次构建需联网解析依赖。以 [Gradle 配置](app/build.gradle.kts) 与 [CI 工作流](.github/workflows/build.yml) 为准。

```bash
git clone https://github.com/zy839971925-zyy/Argentroom.git
cd Argentroom
./gradlew :app:assembleDebug -Pspk.abis=arm64-v8a
```

调试 APK 位于 `app/build/outputs/apk/debug/`。使用对应模拟器时可把 ABI 换成 `x86_64`。正式包从 Releases 获取。

### 源码导览

- **[`:app`](app)** — Kotlin 与 Jetpack Compose 管理拍摄、编辑状态、配方和导出队列。[1.3.14](docs/releases/v1.3.14.md) 统一使用 Material 3，显影盘动画只影响界面。
- **[`:lib:libraw`](lib/libraw/README.md)** — 将支持的 RAW 解码为线性 ProPhoto RGB。
- **[`spektra_jni.cpp`](engine/spektra-core/src/main/cpp/spektra_jni.cpp)** — 通过直接 ByteBuffer 在 Kotlin 和 C++ 之间传递交错排列的 float32 RGB，避免逐像素 JNI 调用。
- **[`:engine:spektra-core`](engine/spektra-core)** — 在 `src/main/cpp/` 下，`runtime/stages` 组织成像阶段，`model` 实现摄影模型，`kernels` 与 `gpu` 分别提供数值运算和 Vulkan 实现。

<details>
<summary><strong>测试命令与发布流程</strong></summary>

```bash
bash tools/ci/source_checks.sh
./gradlew :app:testDebugUnitTest :app:lint
bash tools/parity/run_engine_parity.sh
SPK_GPU_VALIDATE=1 bash tools/gpu_gates/run_gpu_gates.sh
```

源码检查需要 Python 3.11+。CPU 一致性测试对照各自的参考向量与误差阈值，不验证 Vulkan、真机耗时或真实胶卷的还原度。GPU 测试需另配 Vulkan 环境，并检查日志中的 `engaged=1`。

[正式发布](docs/RELEASE_PREPARATION.md)先准备 ARM64 候选包，再用同一个 main 提交和准备任务 ID 进入受保护的签名流程。可选的跨提交复用仅限 LibRaw 验证证据，不能跨提交复用候选包。

</details>

[文档导航](docs/README.md) · [技术索引](docs/EXECUTION_INDEX.md) · [维护指南](docs/MAINTAINERS.md) · [参与开发](CONTRIBUTING.md) · [报告问题](https://github.com/zy839971925-zyy/Argentroom/issues/new/choose)

---

## 鸣谢与许可

Argentroom 是独立衍生项目，不代表上游项目或胶片商标持有人，也未获其背书。

> **Spektrafilm for Android** by **Akshay Sharma** — <https://github.com/thetechgeekko/Spektrafilm-android>
>
> Film modeling powered by **spektrafilm** (Andrea Volpato) — <https://github.com/andreavolpato/spektrafilm>

暗房界面、胶片美术和部分效果参考 akinal5765-byte 与贡献者的
[Silverphase](https://github.com/akinal5765-byte/Silverphase) v1.2.5。感谢
[SpektraLab](https://github.com/JamesQiu2005/SpektraLab)、
[SpektraLab-Android](https://github.com/SAINTTaiYi/SpektraLab-Android)、
[colour-science](https://www.colour-science.org/)、[LibRaw](https://www.libraw.org/)、
Google Material Symbols 和 [pixls.us](https://pixls.us) 社区。

应用整体采用 [GPL-3.0-only](LICENSE)，分发时请保留上面两条署名。胶片配置、查找表与胶片美术中包含 CC BY-SA 4.0 素材，随附字体采用 SIL Open Font License。详见[第三方声明](NOTICE.md)与[许可记录](docs/LICENSING.md)。
