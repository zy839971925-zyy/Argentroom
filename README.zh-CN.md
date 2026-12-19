![Argentroom · 日光、蓝调时刻与钨丝灯](docs/brand/darkroom.svg)

# Argentroom

**把一张数码照片，放进手机里的暗房。**<br>
从选胶片、调曝光到换相纸，整套流程都在 Android 设备上完成。无需账号，没有广告，也不申请联网权限。

[English](README.md) · **简体中文**　/　[下载 APK](https://github.com/zy839971925-zyy/Argentroom/releases/latest)　/　[入门](docs/getting-started.md)　/　[从源码构建](#从源码构建)

<p align="center">
  <img src="docs/images/darkroom/zh-gallery.png" width="24%" alt="图库">
  <img src="docs/images/darkroom/zh-stocks.png" width="24%" alt="胶片选择">
  <img src="docs/images/darkroom/zh-film.png" width="24%" alt="800T 光晕">
  <img src="docs/images/darkroom/zh-compare.png" width="24%" alt="原图对比与 4 倍预览细节">
</p>

[实绘界面与示例来源](docs/images/darkroom/README.md) · Android 35 主机端 Compose，使用示例数据，非真机截图。

## 拍一次，可以重新冲印

按快门前选胶片。相机保存原片和一份可编辑的本地配方，显影后的 JPEG 则用来查看或分享。回到相机胶卷，换胶片、调曝光或撤销，都是从同一张原片开始。图库打开能核对来源的成片时，选「编辑原片」就能接着调，不会再套一层胶片。[拍摄与编辑说明](docs/CAMERA_DRIVE.md) · [1.3.10 版本说明](docs/releases/v1.3.10.md)

## 先挑一张你熟悉的照片

| 画面 | 从这组搭配开始 | 试着看这里 |
| :--- | :--- | :--- |
| 窗边的人像 | **Portra 400** · Portra Endura | 以肤色为准调整曝光，看看脸颊到窗边亮部的过渡。 |
| 午后斜照的墙面 | **Tri-X 400** · Multigrade | 先用 2 号反差，再换到 3 号。留意阴影里的纹理。 |
| 暗墙上的霓虹招牌 | **CineStill 800T** · Vision 2383 | 开关光晕，比较发光文字的外沿。白天也能试，找一处玻璃反光就好。 |

[一张图看 25 款胶片](docs/images/film-contact.png) · [胶片与 13 种印放介质](docs/films-and-papers.md) · [125 款内置预设](docs/PRESETS.md)

打开[对照图](docs/films-and-papers.md#one-target-25-profiles)，看看 **12 号 800T** 和 **24 号 Vision3 500T** 里太阳周围的光。两张都用 Vision 2383 印放同一个合成场景，只换胶片。

胶片决定光如何落在乳剂上，相纸影响成片的反差与颜色。同一张底片，试试只换相纸，或者跳过印放，直接扫描胶片。原图始终保留。

## Film Lab

**打开照片，直接开工。** 简洁模式只留胶片、明暗、色彩和构图等常用工具。切回专业模式，曲线、蒙版和全部参数都在。切换时不改配方，不另开一套渲染引擎。需要时从「更多」打开帮助。

**调了曝光，怎么不见亮？** 在简洁模式调「成片亮度」。调「底片曝光」时，冲印可能把中灰亮度补回来，叶色和高光却在变。打开「对照不同曝光」，看好再应用。[两种曝光的区别](docs/LIGHT_BRACKETS.md) · [手机输入色彩测试](docs/INGRESS_CHART.md)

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

## 在暗房里

默认使用 **Material 3**，保留已选风格。可在「设置 → 界面风格」切换 **Liquid Glass**，在「设置 → 外观」关闭暗房冲印动画，恢复经典快门。 Liquid Glass 下，相邻按钮只在按压时短暂融合，导航保留可拖动的玻璃透镜；可独立减少动画或透明效果。详见[交互设计与验证](docs/ui/liquid-glass-motion.md)。
[界面风格](docs/STUDIO_STYLES_AND_ACCESS.md)只改变控件，不改变照片。权限可以全部跳过，仍能用系统选择器打开单张照片。上方示例是改版前的界面。

- **选片。** 用系统文件选择器打开一张照片，无需授权整个相册。也可以用内置相机拍摄，或通过 LibRaw 打开支持的 RAW、DNG 文件。
- **[先拍，再显影。](docs/CAMERA_DRIVE.md)** 轻点测光；在测光菜单调相机曝光，在取景框上下滑调胶片曝光。可选 3 秒或 10 秒自拍。快门双帘响应拍摄开始，小胶片收进缩略图表示原片已经入队，显影完成后才提示存入相册。
- **试片。** 在手机的胶片或相纸列表里，点星标旁的图片图标，[用同一张照片比较几种效果](docs/films-and-papers.md#try-your-own-frame)。试片不含颗粒，点选卡片才会应用。
- **冲洗。** 调好白平衡和曝光，对比原图，再加入颗粒、光晕、曲线和局部蒙版。肤色蒙版使用随应用打包的本地模型。
- **改构图，不丢上一步。** 长按「撤销」打开[历史记录](docs/editing.md#history-and-framing)。刚调完曝光或还没退出裁剪时，也可以先看一眼，点回之前的状态再重做。长按只查看，不提交。
- **看细节。** 点「原图对比」，把分界线拖到招牌边缘。照片下方留白足够时，「预览细节」会并排显示同一处的原图和成片预览，可选 2 倍或 4 倍。
- **出片。** 分享时选 JPEG，需要后期时选高位深 PNG 或 TIFF。想复用整套效果就保存配方；LUT 能记录颜色变换，不能复现空间颗粒和光晕。
- **离线处理。** 编辑和导出都在本机完成。1.3.10 起，只有 GitHub 正式包提供更新检查和验证下载；自动检查和提前下载均可选，安装要由系统确认。其他构建保持离线。

[编辑指南](docs/editing.md) · [导出格式](docs/exporting.md) · [常见问题](docs/faq.md)

## 安装与升级

1. 在手机上打开[官方最新 Release](https://github.com/zy839971925-zyy/Argentroom/releases/latest)。在 **Assets** 里选 **APK**，不要下载源码压缩包或测试构建。
2. 1.3.9 起只提供 **ARM64（arm64-v8a）** 版本，要求 Android 7.0（API 24）或更高；不含 x86_64。确认系统支持后，再用系统安装器打开文件。如需临时授权安装来源，装好后即可收回。
3. 选择风格，确认或跳过授权，再打开一张照片。从 1.3.9 升级时，先在 Release 页面下载 1.3.10 正式 APK 覆盖安装；以后也可在应用「设置」中检查正式更新。

正式版覆盖安装需要同一签名证书和更高的版本代码。测试版即使包名相同，签名也可能不同。**切换版本前先备份作品**，卸载会清空本地编辑记录。如果 Release 提供 `SHA256SUMS.txt`，可将 APK 的 SHA-256 与对应一行核对。[1.3.10 版本说明](docs/releases/v1.3.10.md)列出了本次更新的功能。[800T 片边测试](docs/PERF_EDGE_EXPORT.md)列出了主机计时、逐像素对照和待验证的真机表现。

## 胶片效果从哪里来

```text
数码图像或 RAW → 场景光线 → 胶片曝光 → 显影 → 印放 → 扫描 → 色彩管理与输出
                                         ↳ 直接扫描底片
```

C++ 引擎把光谱模型和空间效果结合起来。默认的快速路线把印放与扫描等步骤融合到查找表里。开启 **设置 → 导出 → 精确导出** 后，导出改走较慢的参考流程，预览仍使用快速路线。两条路线的颗粒分布和部分色彩可能略有差别。符合条件的步骤用 Vulkan 加速，不满足条件时可回退到 CPU。

**800T 是模拟结果。** 它以 Vision3 500T 的配置为基础，调整防光晕背层和光晕处理，并非独立实测的一组光谱数据。光晕主要出现在明暗交界处，不该把整片天空都染红。画面偏冷则要看白平衡，和光晕是两件事。

**红晕边缘发硬？** [扫描锐化与光晕](docs/HALATION_RIMS.md)记录了高饱和高光旁的一种黑边。判断时请看稳定后的主预览和导出文件，不要只看小样；特定曝光和细线上的残留异常仍需复核。

**白墙太亮？** 在 **胶片 → 光晕 → 跟随胶片** 里，试着把高光余量从默认的 **4 EV** 降到 **1 EV**。选 **0 EV** 也可能看见反光边缘的红晕。只要强度大于零，设定的高光余量就会完整生效；把强度归零，背层反射和额外的高光提升才会一起关闭。手机上可以[先看三张高光小样](docs/editing.md#compare-highlights-on-this-photo)，选好再应用。

**导出慢在哪一步？** 单张导出后，打开 **设置 → 诊断与错误日志**，点[查看分项耗时](docs/exporting.md#when-a-single-photo-takes-minutes)。
可以看到解码、胶片渲染和编码保存各花了多久。直接复用文件不算一次新渲染，保存后的处理时间也会单列。

[引擎回归测试](tools/parity/run_engine_parity.sh)检查数值误差是否在参考容差内，并不衡量手机导出速度。桌面 CPU 或模拟器的成绩不能代替真机结果。参见[引擎原理](docs/how-it-works.md)与[无缓存真机测速](docs/RELEASE_CHECKLIST.md#measure-a-phone)。

## 从源码构建

准备 JDK 21、Android SDK 和[指定版本的工具链](docs/EXECUTION_INDEX.md)。首次构建需要联网拉取依赖，安装后的应用无需联网。

```bash
git clone https://github.com/zy839971925-zyy/Argentroom.git
cd Argentroom
./gradlew :app:assembleDebug -Pspk.abis=arm64-v8a
```

如果拿到的是完整源码 ZIP，解压后进入项目目录，只执行最后一行。使用 x86_64 模拟器时，把 ABI 改为 `x86_64`。测试 APK 位于 `app/build/outputs/apk/debug/`，不能当正式版发布。

[文档导航](docs/README.md) · [参与开发](CONTRIBUTING.md) · [源码检查](tools/ci/source_checks.sh) · [交接与发布](RELEASE_HANDOFF.md) · [反馈问题](https://github.com/zy839971925-zyy/Argentroom/issues/new/choose)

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
