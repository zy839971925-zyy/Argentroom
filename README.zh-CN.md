![Argentroom · 日光、蓝调时刻与钨丝灯](docs/brand/darkroom.svg)

<h1 align="center">Argentroom</h1>

<p align="center">
  <strong>一间装进口袋的 Android 暗房</strong><br>
  保留一张底片，试印不同的光
</p>

<p align="center">
  <a href="https://zy839971925-zyy.github.io/Argentroom/"><strong>打开产品页</strong></a>　·
  <a href="https://github.com/zy839971925-zyy/Argentroom/releases/latest"><strong>下载正式版 APK</strong></a>　·
  <a href="https://zy839971925-zyy.github.io/Argentroom/guide.html"><strong>互动暗房手册</strong></a>　·
  <a href="https://zy839971925-zyy.github.io/Argentroom/Argentroom-Guide-zh.pdf">中文 PDF（24 页）</a>　·
  <a href="docs/getting-started.md">入门</a>　·
  <a href="#成像原理">成像原理</a>　·
  <a href="docs/DARKROOM.zh-CN.md">技术手册</a>　·
  <a href="#从源码构建">构建</a>　·
  <a href="README.md">English</a>
</p>

在 Android 上拍摄、冲印和保存照片。Argentroom 把选片、显影、印放和扫描放进同一间开源暗房。你可以从一张相册里的 JPEG 开始，也可以导入支持的 RAW 或 DNG。每次试印都从原片出发，不用把上一张成片再处理一遍。

[**125** 款胶片配置 · **13** 种印放介质](docs/films-and-papers.md)　／　[**125** 组起始配方](docs/PRESETS.md)　／　[版本记录](https://github.com/zy839971925-zyy/Argentroom/releases)

**原生开发预览：** [iPhone/iPad](platform/apple/README.md) · [Harmony/OpenHarmony](platform/harmony/README.md)。两者为独立工程预览，不是已签名的正式安装包。

> **RAW / JPEG 导入：** DNG、CR2/CR3、NEF/NRW、ARW、RAF、ORF、RW2、PEF、3FR、IIQ 等相机 RAW 通过当前 LibRaw 路线按设备及编码支持；并非每一款相机/压缩格式都受支持。JPEG/HEIF 是已经过相机或编辑器处理的照片，应用会按可用 ICC/传递函数与 Ultra HDR 增益图转换，不把它们冒充未处理传感器 RAW。RAW 输入与实验性色彩标定见 [RAW 成像技术说明](docs/RAW_DNG.md)。

## 从取景器走到街头

**REDMI K80 Ultra · Argentroom 内置相机直出**

真实光线，真实街景。以下四张样片由仓库所有者提供，均为软件内拍摄出片，
而非生成图或实验室标定样张。

<p align="center">
  <a href="docs/images/camera-samples/late-afternoon.webp"><img src="docs/images/camera-samples/late-afternoon.webp" width="47%" alt="落日与城市长影"></a>
  <a href="docs/images/camera-samples/metro-exhibit.webp"><img src="docs/images/camera-samples/metro-exhibit.webp" width="47%" alt="轨道交通展品"></a>
</p>

<p align="center">
  <a href="docs/images/camera-samples/sunset-platform.webp"><img src="docs/images/camera-samples/sunset-platform.webp" width="47%" alt="站台落日"></a>
  <a href="docs/images/camera-samples/blue-sky.webp"><img src="docs/images/camera-samples/blue-sky.webp" width="47%" alt="蓝天下的建筑"></a>
</p>

<p align="center"><sub>实拍作品 · 无额外调色或裁切 · 网页缩略版本，最长边 1440px · <a href="docs/images/camera-samples/README.md">来源与说明</a></sub></p>

## 同一个清晨，两种印象

清晨六点半，路灯把湿漉漉的街道照成了金色。用 CineStill 800T 试印，先看车灯在柏油路上留下的碎光。换成 Fujifilm Velvia 100，把目光移到树梢上方，那片蓝和灯下的暖色拉开了距离。

<p align="center">
  <img width="27%" src="site/rain.webp" alt="清晨湿路原图">
  <img width="33.3%" src="site/tungsten.webp" alt="CineStill 800T">
  <img width="26.6%" src="site/velvia.webp" alt="Fujifilm Velvia 100">
</p>

<p align="center"><sub>原图　/　CineStill 800T　/　Fujifilm Velvia 100　·　<a href="https://zy839971925-zyy.github.io/Argentroom/#prints">逐张切换</a></sub></p>

这是同一张实拍照片的两种完整处理，保留了各自的片边和构图。要单独比较胶片响应，可以在编辑器中固定曝光、白平衡和印材，关闭片边，再切换胶片。

## 125 款胶片，一张图看全

偏爱自然光人像，可以先试 Portra 400。想保留晴天里清透的颜色，从 C200 开始。喜欢街角强烈的光影，试试 Tri-X 400，再用黑白相纸的反差级别决定阴影里还留多少细节。

[![完整胶片包装图鉴，含 125 款配置，点按放大](site/overview.webp)](site/125.webp)

**[打开高清图鉴 · 3600 × 4800](site/125.webp)**　·　[按名称、类型或印材搜索](https://zy839971925-zyy.github.io/Argentroom/#films)　·　[图片来源与许可](site/CREDITS.md)

| 胶片类型 | 配置数 | 从这里开始 |
| :--- | ---: | :--- |
| 彩色负片 | 74 | C200 · Portra 400 · Vision3 500T |
| 彩色正片 | 29 | Velvia 50 · Provia 100F · Kodachrome 64 |
| 黑白负片 | 20 | HP5 Plus 400 · Tri-X 400 · Delta 100 |
| 黑白正片 | 2 | Silver R · Tri-X 7266 |

按[当前材料目录](app/src/main/assets/silverphase/stock_catalog.json)统计，117 款基础配置加上 8 款 Film Lab 胶片共 125 款，包含迫冲、衍生和实验配置。印材另外计数。

## 从选片到试印

**V2.0.4**　改进原生相机的镜头与取景恢复、裁后像素提示和原片细节放大；新增相机与编辑器共享胶片收藏，优化原生界面动效与设置搜索；修复 eciRGB v2 SDR 输入色域、完善 800T 高光余量控制及镜像更新保护。高像素 RAW 及实体镜头仍受实际设备与固件能力限制。正式包仅 Android ARM64，Apple 和 OpenHarmony 仍为独立预览。详见[版本更新日志](docs/releases/v2.0.4.md)。

**先拍，再决定怎么冲。** 在相机里轻点测光，按下快门后再冲印。对能识别来源的相机成片，可以回到保留的原片，重新选择当天想要的颜色。

**用照片挑胶片。** 在胶片选择器里切换到照片试片，包装就会换成当前照片的缩略图。先挑两三张喜欢的，再到大图里看肤色、发丝和暗部。试片省略了颗粒，方便比较色调。

**把细节留给大图。** 在简洁模式里定明暗和构图，切换到专业模式继续调曲线、显影和蒙版。用分界线对照原图，再放大一处灯牌，看光晕有没有盖住字迹。

<p align="center">
  <img src="docs/images/darkroom/zh-gallery.png" width="24%" alt="图库">
  <img src="docs/images/darkroom/zh-stocks.png" width="24%" alt="胶片选择">
  <img src="docs/images/darkroom/zh-film.png" width="24%" alt="800T 光晕">
  <img src="docs/images/darkroom/zh-compare.png" width="24%" alt="原图对比与 4 倍预览细节">
</p>

<p align="center"><sub>图库　／　选片　／　800T 光晕　／　局部对比　·　<a href="docs/images/darkroom/README.md">早期版本 Compose 样例与图片来源</a></sub></p>


## 第一张试印

未指定个人默认胶片时，新照片默认使用 **Fujifilm Velvia 100**，按正片直接扫描。既有个人偏好与历史配方保持原样。内置相机可以独立保存胶片边、漏光及日期/拍摄参数出片预设。

从 [GitHub Releases](https://github.com/zy839971925-zyy/Argentroom/releases/latest) 的 **Assets** 下载正式 APK。需 **Android 7.0（API 24）或更高版本、ARM64 系统**。首次打开可以跳过授权，用系统照片选择器只打开一张照片。

1. **取景或导入**　选一张熟悉的照片，或在应用里轻点测光后拍摄。支持的 RAW / DNG 可通过 LibRaw 解码。取景器显示拍摄画面，冲印在按下快门后进行。
2. **挑一卷片**　点胶片列表里星标旁的图片按钮，把包装换成这张照片的试片。小样省略颗粒，最后到大图里检查纹理。选片可能连带更换默认相纸，做对照时记得把纸调回同一款。
3. **看一处细节**　拖动「对比原图」的分界线。有足够空间时，用 2× 或 4× 局部预览看发丝、树影或灯牌边缘。先用简洁模式定明暗与构图，再切到专业模式调曲线和蒙版，编辑会保留。
4. **留一张成片**　导出新文件。以后在图库中打开能识别来源的相机成片，选择「编辑原片」，就能从保留的底片重新冲印，避免把颗粒和反差叠加两次。

[拍摄与底片](docs/CAMERA_DRIVE.md) · [编辑与历史记录](docs/editing.md) · [试片说明](docs/films-and-papers.md#try-your-own-frame) · [常见问题](docs/faq.md)

> **本地处理与更新**  
> 照片处理无需账号或网络。默认离线构建移除更新相关权限。官方 GitHub 发行包可联网检查更新，默认冷启动后台检查（可关闭），可选提前下载，安装由 Android 确认。升级需要签名一致且版本代码更高。测试包可能使用不同签名，卸载前请备份原片与作品，应用私有数据会被删除。[更新说明](docs/DIRECT_UPDATES.md)

![概念插画，透光台上的胶片](site/negative.webp)

## 看光线选片

**日光下的 C200。** 先看阳光里的柳枝，再看屋檐下的阴影。右图保留了片边。如果只想改变成片的明暗，先动印放亮度，让底片的曝光保持原样。

<p align="center">
  <img src="site/pond.webp" width="40%" alt="水榭和垂柳原图">
  <img src="site/c200.webp" width="49.2%" alt="Fujifilm C200">
</p>

**直扫 Velvia 50。** 反转片本身就是正像，可以跳过印放。试着拖动[产品页的分界线](https://zy839971925-zyy.github.io/Argentroom/#wipe)，观察树影和水面同时变深时，雪山还剩多少亮部层次。

<p align="center">
  <img src="app/src/main/res/drawable-nodpi/guide_harbour.webp" width="48%" alt="原图，湖边木栈桥与雪山">
  <img src="app/src/main/res/drawable-nodpi/guide_harbour_800t.webp" width="48%" alt="Velvia 50 模拟，湖水与林间暗部加深">
</p>

<p align="center"><sub>左为原图，右为 Fujifilm Velvia 50 模拟。先看栈桥下面的阴影，再看远山上的雪。 <a href="docs/releases/v1.4.1.md">1.4.1 引导样片</a></sub></p>

**先分清胶片、印材和预设。** 胶片决定曝光如何变成密度，印材决定透过底片的光如何再成像。预设会一次带入多项设置。目录里的 125 款胶片包含衍生配置和迫冲版本，另有 125 组预设，不能相加算作 250 款胶片。反转片可以直接扫描，跳过印放。

| 画面 | 胶片与印材 | 只改一项，观察哪里发生变化 |
| :--- | :--- | :--- |
| 窗边人像 | Portra 400 · Portra Endura | 固定底片，换到 Supra Endura。看脸颊过渡到窗光的位置，再看白墙 |
| 午后硬光 | Tri-X 400 · Multigrade | 从 2 号反差调到 3 号。看阴影里的织物还能分出多少层次 |
| 夜色里的灯牌 | CineStill 800T · Vision 2383 | 开关光晕，盯着亮字外侧的暗墙。白天可以看玻璃上的太阳反光 |

<details>
<summary><strong>展开接触印样 · 同一个场景，25 款胶片</strong></summary>

![25 款胶片对同一合成场景的渲染](docs/images/film-contact.png)

对照 **12 · 800T** 和 **24 · Vision3 500T**。两者都用 Vision 2383 印放。先看太阳外缘，再看远离太阳的天空。这张[合成测试图](docs/films-and-papers.md#one-target-25-profiles)便于比较模型，不能代替实拍标定。

</details>

### 三个容易混淆的调节

- **相机曝光**影响拍摄时记录的信号。窗外已经过曝时，先检查测光菜单里的曝光补偿。
- **底片曝光**改变送入乳剂模型的光量。自动印放补偿可能把中灰拉回原位，此时要看肤色和高光层次。
- **成片亮度**适合在底片效果已经满意时整体提亮。用[曝光对照](docs/LIGHT_BRACKETS.md)比较同一张照片，比只看 EV 数字更直观。

### 留住窗边的一束光

逆光人像里，如果脸偏暗而窗外亮度刚好，可以先试一张局部调整的小样。

1. 在专业模式添加径向蒙版，选择「在照片上定位」。把中心放到脸颊，分别调节长短轴，让过渡落在头发以外。
2. 略微提亮蒙版内的曝光，对比窗框和发丝。若轮廓发亮，先降低不透明度。横幅照片里，两轴填相同的比例也会得到椭圆，因为它们分别以画面宽、高为基准。
3. 要比较两个构图，长按「撤销」打开历史，选上一步再重做。裁剪工具里短按「撤销」会先丢弃未提交的草稿。

[蒙版与历史记录](docs/editing.md#history-and-framing) · [在自己的照片上预览胶片](docs/films-and-papers.md#try-your-own-frame)

## Film Lab

**为什么树叶偏黄，换纸却比调色温更合适？** 先看同一张照片里的灰墙。墙也偏黄时，检查白平衡和滤镜。墙是中性的，再固定底片、曝光和显影，换一种印材，观察叶片和肤色是否一起改变。

![八种胶片在共同色样上的绿色表现](docs/images/stock-plate.svg)

以 800T「均衡 + EDR」色卡测试为例，从 Kodak 2383 换到 Fujifilm Crystal Archive Type II，绿色色相偏移的绝对值中位数从 **13.01° 降至 4.40°**，肤色却从 **13.68° 增至 13.94°**。参照物是输入色。你可以根据照片里的主体作取舍。 [测试方法与限制](docs/FILM_LAB_VALIDATION.md)

<details>
<summary><strong>展开实验手册 · 同点取样、显影、反转片与纸白</strong></summary>

**树叶为什么发黄？** 固定曝光、胶片和印片，在「色彩路径」里对比「经典」与「均衡」。先看灰墙，再看叶片。用灯光片时，留意有没有再加一层琥珀色滤镜。[色彩实验记录](docs/FILM_LAB.md)区分了原本的胶片风格、输入色域丢失与模型误差。

**对准同一片叶子**　在手机编辑器里打开「用这张照片对比色彩」，拖动分界线，开启「同点取样」。依次点绿叶、灰墙和人脸，[看懂这四个数](docs/PLATE_LENS.md)。选好再应用，不满意就收起，原来的设置不变。

**同一张底片，换纸看叶色**　试试 800T＋2383，选择「均衡」，在印材下展开「绿叶试印」。交替看树叶、肤色和阴影。这里只切换印材，不动底片，也不会自动套用。[试印记录](docs/data/foliage.csv)保留了不如原配的结果。

**试试社区仿色**　在相机或编辑器的胶片列表里选 [Film Lab → 徕卡仿色](docs/COMMUNITY_DISPLAY.md)。它把 Provia 100F 正片直扫和 Ying Wang 的 filmic 显示效果合成一张预设卡。换回普通 Provia，就能比较同一面白墙的冷暖；另选任意胶片也会移除仿色。它不是徕卡官方配置，不用于校正黄绿。**线性或非 sRGB 输出会跳过仿色**，不会替你改色域。

**不换纸，单看显影**　在「专业 → 显影 → 对照显影强度（DIR）」里试试 100% 和 75%。先看叶色，再看灰墙、肤色和暗部。偏黄减轻了，叶子也可能变暗、变灰。[成像对照](docs/DEVELOPMENT_PROOF.md)说明了为什么不能给所有胶片统一减量。

**分清高光和光晕**　在绿叶试印或 800T 光晕的照片对比中，打开「标出通道极限」。琥珀色表示至少一个通道到了 255，冰蓝色表示至少一个通道到了 0。条纹只标记小预览里的数值，不写进照片，也不能据此判定 RAW 或导出文件丢失了细节。

**从绿色追到光谱**　打开当前底片或印片曲线，点 525 nm，同时对齐感光度和染料密度。负片还可以看未曝光的片基。切到 [Prism 64](docs/OPTICAL_SUPPORT.md)，紫光区域的四个估算波长有单独标记。原版 Kodachrome 64 保持不变。

**只换一个变量**　选 Kodachrome 25 或 64 直扫，在「胶片 → 对照两款反转片」里拖动分界线。用 [Quartz](docs/SLIDE_TRANSMISSION.md#4-quartz-25) 看受光白墙的高光和层次，用 [Prism](docs/OPTICAL_SUPPORT.md) 看绿叶和白墙的相对颜色。只有点「应用」才会换片，两款实验模型都能切回原版。

**纸白会影响叶色吗？** 选一款彩负，在「专业 → 印放」选 Ultra Endura 或 [Lumen 40](docs/REFLECTION_SUPPORT.md)，拖动分界线试印。白墙变亮之后，再看人脸和高光的细节。Lumen 40 是独立的实验相纸，不会替换原来的 Ultra。

**试一次电影冲印**　进入「Film Lab · 实验」，选 Double-X 5222 搭配 Silver Print 2302。固定印片显影 5:00，再比较负片 4:00、6:30 和 12:00，观察暗部和高光如何分开。每档都使用独立的感光特性曲线，不是反差滑块。原有 117 款胶片、9 种印放介质不变，新增[八款胶片和四种印放介质](docs/FILM_LAB.md#the-twelve-materials)，并标明拟合依据。当前分支的新功能不一定已进入正式安装包。

[绿色对照色卡](docs/images/stock-plate.svg) · [逐款胶片的色彩记录](docs/data/colour-audit.csv) · [绿叶为什么偏黄、测试边界与实机复测](docs/FILM_LAB_VALIDATION.md)

</details>

## 成像原理

<p align="center">
  <img src="docs/brand/frame.webp" width="28.5%" alt="从手机展开的胶片">
  <img src="docs/brand/amber.webp" width="38%" alt="琥珀色胶片">
  <img src="docs/brand/prism.webp" width="28.5%" alt="棱镜分光">
</p>

<p align="center"><sub>概念插画 · 取景、乳剂与光谱</sub></p>

**[技术手册 → 从线性 RGB 到相册里的成片](docs/DARKROOM.zh-CN.md)**　含 Fast 双查找表、分带边界、逐像素诊断和复测步骤。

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

1. **从 RGB 到曝光**　不同的光谱可以产生相同的 RGB。引擎估算一种可能的光谱分布，再根据乳剂对不同波长的敏感度计算曝光。已经被 JPEG 截掉的高光细节无法由此恢复。
2. **从曝光到密度**　特性曲线决定阴影、中间调和高光如何落在底片上。彩色材料要考虑染料与层间作用，银盐黑白片使用中性通道。散射、背层反射和颗粒还会改变局部结构。
3. **从底片到相纸**　模拟放大机的光经过滤色和底片，落在具有自身响应曲线的印材上。换纸会改变反差、纸白与颜色。反转片可以直接扫描，跳过这一步。
4. **从密度到文件**　扫描模型把密度转回颜色。应用再处理调色、蒙版、相框和输出转换。导出配方可以保留编辑参数，导出 `.cube` 或 CLF 时只采样颜色映射，无法带走依赖邻域的光晕和随机颗粒。

[模型原理](docs/how-it-works.md) · [材料来源](docs/UPSTREAM_PARITY.md) · [输入色彩测试](docs/INGRESS_CHART.md)

![乳剂分层概念插画，不代表实际微观结构](site/layers.webp)

### 从 81 个波长到一张照片

引擎在 **380–780 nm** 之间每隔 **5 nm** 取一个样本，含首尾共 **81 个**。同一组波长在暗房的两端承担不同任务。曝光时关心乳剂对各色光有多敏感，扫描时关心穿过染料或从印材返回的光在人眼看来是什么颜色

<details>
<summary><strong>01　曝光与扫描 · 两次光谱计算，为什么手机算得动</strong></summary>

#### 曝光前先算好这卷片对光的响应

Hanatos2025 路线用二维坐标索引估计光谱。构建胶片响应表时，先将相机滤镜、紫外与红外过滤、适应窗口等设置纳入各通道的感光权重，再对每个网格点计算

$$
T_c(i,j)=\sum_{k=0}^{80} S(i,j,\lambda_k)\,W_c(\lambda_k)
$$

这里的 $S$ 是该网格点的估计光谱，$W_c$ 是通道 $c$ 的有效感光权重。这样，一个 $L \times L \times 81$ 的光谱表就能预先折算为 $L \times L \times 3$ 的响应表。处理照片时可插值取值，无需为每个像素常驻 81 个波长的数据

#### 扫描时从染料密度算回颜色

以 Fast 印放表的建表过程为例，青、品红、黄三层染料在各波长上的密度贡献与底色密度相加，得到光谱密度 $D$。将密度换算为光量比例，再乘以观察光源的光谱 $I$，可得参与扫描计算的光谱 $L$

$$
D(\lambda)=D_0(\lambda)+\sum_{c\in\{C,M,Y\}} a_c d_c(\lambda)
$$

$$
L(\lambda)=I(\lambda)\,10^{-D(\lambda)}
$$

在某个波长上，密度增加 0.3，通过的光就约减半。引擎再用 **CIE 1931 2° 标准观察者**配色函数对这些光加权求和，归一化得到 XYZ。两张相纸即使看起来一样白，只要染料曲线不同，印出来的绿叶就可能不同

[光谱常量](engine/spektra-core/src/main/cpp/model/spectral.cpp) · [胶片响应表](engine/spektra-core/src/main/cpp/runtime/stages/filming.cpp) · [印放与扫描](engine/spektra-core/src/main/cpp/runtime/fast_print_lut.cpp)

</details>

<details>
<summary><strong>02　显影与颗粒 · 为什么叶色和阴影会一起变</strong></summary>

**显影抑制（DIR）**　模型用一个 3 × 3 矩阵描述各感光层之间的影响。对角项对应同层抑制，其余项分别描述从一层到另一层的作用，方向可以不同。把 DIR 强度从 100% 降到 75% 时，叶片的黄绿色可能减弱，暗部密度也可能变化。对照时最好在同一画面里留一块中性灰

**银盐颗粒（AgX）**　模型根据像素在胶片上覆盖的面积和粒子面积估算颗粒数量。参考模型用泊松分布描述潜在粒子数，再用二项分布描述其中有多少参与显影。若平均粒子数为 $\mu$，每粒显影概率为 $p$，最终计数服从均值为 $\mu p$ 的泊松分布，可直接抽样

**Fast 的取舍**　快速颗粒模型按子层估计密度贡献的均值与方差，并考虑染料云模糊对方差的影响。检查两条路线时，适合比较同一块平坦区域的明暗起伏和颗粒尺度，逐粒位置没有一一对应的保证

[DIR 矩阵](engine/spektra-core/src/main/cpp/model/couplers.cpp) · [AgX 颗粒](engine/spektra-core/src/main/cpp/model/grain.cpp) · [Fast 近似](engine/spektra-core/src/main/cpp/model/fast_grain.cpp)

</details>

### 800T 的高光余量

| 场景 | 1 EV | 4 EV |
| :--- | :---: | :---: |
| 伊亚 · 白墙 | ![oia 1 EV](docs/images/darkroom/800t-oia-1.png) | ![oia 4 EV](docs/images/darkroom/800t-oia-4.png) |
| 香港 · 灯牌 | ![hong-kong 1 EV](docs/images/darkroom/800t-hong-kong-1.png) | ![hong-kong 4 EV](docs/images/darkroom/800t-hong-kong-4.png) |

进入 **胶片 → 光晕 → 跟随胶片**，强度设为正值，等预览稳定后点「用这张照片对比高光」。对比框内点「应用」才会保存，框外的快捷按钮会立即生效。上图是无颗粒的对比框小样，适合看亮度。光晕宽度请在主预览里判断。 [原片与渲染条件](docs/images/darkroom/README.md#reference-photos)

这里的 800T 基于 Vision3 500T，调整了背层与光晕模型，缺少独立实测的 800T 光谱。遇到日光下白墙泛白，先保留光晕强度，把「跟随胶片」的高光余量从默认 **4 EV** 调到 **1 EV**。即使设为 0 EV，原有亮部仍可产生光晕。要关闭背层反射与额外提升，请将强度归零。

| 近白像素占比 · Fast / Vision 2383 / 强度 1 | 0 EV | 1 EV | 4 EV |
| :--- | ---: | ---: | ---: |
| Oia 日景 · 650 × 434 | 0% | 0% | 33.948% |
| 香港夜景 · 542 × 509 | 0.019% | 0.248% | 2.181% |

同样减少 3 EV，日景中大片白墙的变化远大于夜景。这里统计的是编码后 sRGB 加权亮度达到 245/255 的像素比例，不能据此推算光晕半径或 RAW 过曝面积。[测试条件与复现](docs/films-and-papers.md#one-target-25-profiles) · [边缘黑线排查](docs/HALATION_RIMS.md)

![概念插画，暗房中从显影盘夹起照片](site/tray.webp)

## 导出与性能

**一张给朋友，一张留给以后。** 要在手机上分享，优先考虑兼容性好的 JPEG。打算继续精修，保留原片、配方，再导出高位深文件。若希望别人在其他软件中看到同样的颗粒、光晕和边框，直接发渲染成片。

| 目标 | 文件 | 需要留意 |
| :--- | :--- | :--- |
| 分享成片 | JPEG · sRGB | 有损压缩。Ultra HDR JPEG 需要 Android 14+ 和 sRGB 基底，显示效果还取决于查看器与屏幕 |
| 无损保存 | PNG 8 位 | 默认格式。颗粒丰富时文件会更大 |
| 继续精修 | PNG / TIFF 16 位 | 保留更多色阶，适合后续调色 |
| 保留浮点结果 | 渲染后 TIFF 32F | 包含胶片效果，需支持浮点数据的软件 |
| 交给其他软件显影 | 场景线性输入 TIFF 32F | 旁路胶片模拟，沿用输入原色，不嵌入 ICC |

**Fast 与 Exact 决定计算方式**　预览使用缩小的线性图像和 Fast 路线。导出从全分辨率原片开始，Fast 可把印放与扫描合成查找表。导出面板可为本次选择 Exact，使用较慢的 CPU 参考计算，在需要与参考值对齐的步骤采用双精度。颗粒分布和局部色彩可能变化，预览仍走 Fast。

**CPU 与 Vulkan 决定在哪里算**　Fast 会把适合并行计算的步骤交给兼容的 GPU。驱动、内存预算或配方不合适时，计算留在 CPU。部分噪声配方会主动在 CPU 上完成胶片阶段，省去图像来回传输。处理大图时，符合条件的分块可共用加颗粒前的曝光与光晕结果，内存不足时按块重算。

**导出慢在哪一步？** 单张保存后打开「设置 → 诊断与错误日志」，查看耗时分解，把读取、渲染、编码和写入分开看。复用已保存文件的耗时不能代表重新渲染。[导出与元数据](docs/exporting.md) · [800T 分块对照](docs/PERF_EDGE_EXPORT.md) · [真机计时方法](docs/RELEASE_CHECKLIST.md#measure-a-phone)

<details>
<summary><strong>03　大图渲染 · 一张 5000 万像素照片要占多少内存</strong></summary>

一张 **8192 × 6144** 的照片，若每个像素存三个 float32 通道，单个 RGB 缓冲区就需要 **576 MiB**。同时保留输入、输出和一份同尺寸临时图便是 **1.69 GiB**。这是按数据布局估算的容量，实际峰值取决于缓冲区的复用、分块和设备路径

| 环节 | 实现选择 | 对画面的影响 |
| :--- | :--- | :--- |
| RAW 解码 | LibRaw 使用相机白平衡与线性 16 位处理，经 ACES 中间空间转换为线性 ProPhoto RGB | 内存紧张时可退到半尺寸或嵌入预览。若 DNG 回退到 Android 解码器，应用会提示这是面向显示的图像 |
| GPU 调度 | 符合条件的散射与光晕可提交 Vulkan。连续步骤能复用 GPU 上的图像时，可减少回读 | 判断某次导出是否受益，需要结合实际参与的步骤与数据传输量 |
| 分块边界 | 每块除了最终写出的中心区域，还要读取滤波半径覆盖的邻域。支持的 DIR 金字塔以整张画布为采样原点 | 相邻块对同一条亮边采用一致的采样相位，减少接缝 |
| 颗粒回退 | 在支持的 Fast Noise 分块路线中，若已有块使用设备颗粒，后续设备请求却被拒绝，引擎会丢弃未发布结果，从首行固定用 CPU 生成颗粒，最多重试一次 | 避免一张照片的上下部分使用两套颗粒采样器。用户取消时优先停止 |

[RAW 解码](docs/MAINTAINERS.md#raw-decoding) · [分块调度](engine/spektra-core/src/main/cpp/spektra.cpp) · [性能与画质复测](docs/PERF_EDGE_EXPORT.md) · [独立开发分支的改进与验证](https://github.com/zy839971925-zyy/Argentroom/blob/e451baf7e88228addf429b8f8475431132105d35/docs/ULTRA_PRODUCT_REFINEMENT.md)

</details>

<details>
<summary><strong>04　从内存到相册 · 为什么渲染结束还要等待保存</strong></summary>

直接 `ByteBuffer` 只是原生内存的视图。使用者持有 `DataLease` 时，底层分配保持有效。关闭引擎要取得写入权限，等待正在运行的渲染和取消回调退出。预览与导出用递增的任务编号识别过时结果，防止较早的任务覆盖新编辑

- **Android 10 及以上**　写入期间 MediaStore 记录保持待发布状态。复制完成并通过 SHA-256 校验后，成片才会出现在相册中。下次启动时可根据日志处理未完成的导出
- **Android 7–9**　先写入临时 `.part` 文件，同步并校验后再改名
- **系统文件选择器（SAF）**　写入并关闭文档后重新打开校验。若失败，清理由应用新建的文档

[原生内存的生命周期](docs/MAINTAINERS.md#native-boundary-and-lifetime) · [文件写入与恢复](docs/MAINTAINERS.md#storage-and-publication)

</details>

### 下次还想继续调，应该保存什么？

| 用途 | 保留什么 |
| :--- | :--- |
| 回到暗房继续调整 | 原片和配方一起保留。换照片套用配方后，重新检查蒙版的位置 |
| 把颜色带到其他软件 | 导出 .cube 或 CLF。颗粒、光晕、蒙版和裁剪需要在目标软件另做 |
| 把最终效果发给朋友 | 分享成片。图库导出写入 `Pictures/Argentroom`，关闭分享面板后副本仍在。位置默认关闭，发送前检查元数据 |

## 从源码构建

使用 JDK 21、Android SDK 平台 37.0 和 36、Build Tools 36.0.0、NDK 28.2.13676358 和 CMake 3.22.1。首次构建需联网解析依赖。以 [Gradle 配置](app/build.gradle.kts) 与 [CI 工作流](.github/workflows/build.yml) 为准。

```bash
git clone https://github.com/zy839971925-zyy/Argentroom.git
cd Argentroom
./gradlew :app:assembleDebug -Pspk.abis=arm64-v8a
```

调试 APK 位于 `app/build/outputs/apk/debug/`。使用对应模拟器时可把 ABI 换成 `x86_64`。正式包从 Releases 获取。

### 源码导览

- **[`:app`](app)** — Kotlin 与 Jetpack Compose 管理拍摄、编辑状态、配方和导出队列。[1.4.1](docs/releases/v1.4.1.md) 默认使用 Material Design。导出时的显影动画只影响界面。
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

清晨街景和水榭为作者实拍。透光台、感光层、显影盘及琥珀色三联图为 AI 辅助概念插画。 [图鉴署名与图片说明](site/CREDITS.md)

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
