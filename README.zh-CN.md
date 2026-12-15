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

## 先挑一张你熟悉的照片

| 画面 | 从这组搭配开始 | 试着看这里 |
| :--- | :--- | :--- |
| 窗边的人像 | **Portra 400** · Portra Endura | 以肤色为准调整曝光，看看脸颊到窗边亮部的过渡。 |
| 午后斜照的墙面 | **Tri-X 400** · Multigrade | 先用 2 号反差，再换到 3 号。留意阴影里的纹理。 |
| 暗墙上的霓虹招牌 | **CineStill 800T** · Vision 2383 | 开关光晕，比较发光文字的外沿。白天也能试，找一处玻璃反光就好。 |

[一张图看 25 款胶片](docs/images/film-contact.png) · [胶片与 9 种印放介质](docs/films-and-papers.md) · [117 款内置预设](docs/PRESETS.md)

打开[对照图](docs/films-and-papers.md#one-target-25-profiles)，看看 **12 号 800T** 和 **24 号 Vision3 500T** 里太阳周围的光。两张都用 Vision 2383 印放同一个合成场景，只换胶片。

胶片决定光如何落在乳剂上，相纸影响成片的反差与颜色。同一张底片，试试只换相纸，或者跳过印放，直接扫描胶片。原图始终保留。

## 在暗房里

默认使用 **Material 3**，保留已选风格。可在「设置 → 界面风格」切换 **Liquid Glass**，在「设置 → 外观」关闭暗房冲印动画，恢复经典快门。
[界面风格](docs/STUDIO_STYLES_AND_ACCESS.md)只改变控件，不改变照片。权限可以全部跳过，仍能用系统选择器打开单张照片。上方示例是改版前的界面。

- **选片。** 用系统文件选择器打开一张照片，无需授权整个相册。也可以用内置相机拍摄，或通过 LibRaw 打开支持的 RAW、DNG 文件。
- **试片。** 在手机的胶片或相纸列表里，点星标旁的图片图标，[用同一张照片比较几种效果](docs/films-and-papers.md#try-your-own-frame)。试片不含颗粒，点选卡片才会应用。
- **冲洗。** 调好白平衡和曝光，对比原图，再加入颗粒、光晕、曲线和局部蒙版。肤色蒙版使用随应用打包的本地模型。
- **看细节。** 点「原图对比」，把分界线拖到招牌边缘。照片下方留白足够时，「预览细节」会并排显示同一处的原图和成片预览，可选 2 倍或 4 倍。
- **出片。** 分享时选 JPEG，需要后期时选高位深 PNG 或 TIFF。想复用整套效果就保存配方；LUT 能记录颜色变换，不能复现空间颗粒和光晕。
- **离线。** 照片在本机处理。应用清单移除了网络和安装其他应用的权限。成片与诊断报告由你决定是否分享。

[编辑指南](docs/editing.md) · [导出格式](docs/exporting.md) · [常见问题](docs/faq.md)

## 安装与升级

1. 在手机上打开[官方最新 Release](https://github.com/zy839971925-zyy/Argentroom/releases/latest)。在 **Assets** 里选 **APK**，不要下载源码压缩包或测试构建。
2. 需要 Android 7.0（API 24）或更高版本。先核对该版说明里的处理器架构，再用系统安装器打开文件。如需临时授权安装来源，装好后即可收回。
3. 选择风格，确认或跳过授权，再打开一张照片。以后从同一页面下载新版，应用不会自行检查更新。

正式版覆盖安装需要同一签名证书和更高的版本代码。测试版即使包名相同，签名也可能不同。**切换版本前先备份作品**，卸载会清空本地编辑记录。如果 Release 提供 `SHA256SUMS.txt`，可将 APK 的 SHA-256 与对应一行核对。[1.3.7 版本说明](docs/releases/v1.3.7.md)列出了本次更新的功能。[800T 片边测试](docs/PERF_EDGE_EXPORT.md)列出了主机计时、逐像素对照和待验证的真机表现。

## 胶片效果从哪里来

```text
数码图像或 RAW → 场景光线 → 胶片曝光 → 显影 → 印放 → 扫描 → 色彩管理与输出
                                         ↳ 直接扫描底片
```

C++ 引擎把光谱模型和空间效果结合起来。默认的快速路线把印放与扫描等步骤融合到查找表里。开启 **设置 → 导出 → 精确导出** 后，导出改走较慢的参考流程，预览仍使用快速路线。两条路线的颗粒分布和部分色彩可能略有差别。符合条件的步骤用 Vulkan 加速，不满足条件时可回退到 CPU。

**800T 是模拟结果。** 它以 Vision3 500T 的配置为基础，调整防光晕背层和光晕处理，并非独立实测的一组光谱数据。光晕主要出现在明暗交界处，不该把整片天空都染红。画面偏冷则要看白平衡，和光晕是两件事。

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
