# Argentroom 1.4.5 · 相机、底栏与 JPEG/RAW 候选交接 / development only

基线：`e1e4d2b01c1acb90e886565754fb746e7eb0b6df`（v1.4.4 源码；该版 Release 已撤回）。
分支：`product/polished-camera-dock-1.4.5`。本文记录开发阶段的实际证据；最新发布状态以 GitHub Releases 和对应 Actions 运行记录为准。
本候选使用 1.4.5 / versionCode 44，原 v1.4.4 的发布标签及固定树签名工作流不得复用。
没有 K80 Ultra/其他物理手机；不能把 JVM、Linux native 或设计预览误报为真实相机实拍。

## 已实现

- 图库左三项同一悬浮磨砂胶囊，右侧等高独立相机按钮；图标26dp、文字10sp、光学居中。API31+ 在支持的 Compose 背景上取有限区域真实模糊，弱性能、无硬件绘制、减透明与高对比回退；编辑器底栏统一材质但不从 GLES/SurfaceView 伪造背后采样。通过实际代码尺寸的合成预览获得产品方确认。
- 仅相机活动路由沉浸，退出恢复系统状态栏/导航手势默认行为；状态栏颜色安全适配，不把 edge-to-edge 本身当作全屏。关于页删献词、加折鸢 GitHub 与显式 mailto；第三方许可保留。
- Android Camera2 metadata 枚举真实 standalone/physical lens，等效焦距从焦距和传感器尺寸计算（近似值明确标注）；CameraX 选择器绑定实际镜头。若默认逻辑镜头的物理参数唯一匹配一个可 RAW 的物理镜头，就优先 pin；用户可选择系统自动及其他镜头。任何不明、驱动拒绝、前摄/不支持 RAW 均有原生 JPEG 路。不能保证厂商开放所有物理镜头。
- 正常 CameraX RAW+JPEG 会话选择最高可绑定的正常 RAW 路径（包括正常高分辨率候选），不再硬请求 4000×3000 作为 RAW 上限。JPEG 使用实际像素选项及质量优先；Quick 仍是明确的低时延选项。另列真正最大模式的 Camera2 声明能力，不冒充当前输出。
- 仅确定固定 RAW 视场、实时缩放确认、已接受完整正常 RAW 尺寸时允许超 1× 原片显影；检查实际 LibRaw 解码宽高（考虑光学黑边小范围修剪）及可读的 DNG 焦距。使用 existing scene-linear crop geometry（`cropSize` 是长边比例，原 DNG 不改）：8192×6144 @2× 理论 4096×3072，4000×3000 @2× 理论 2000×1500。逻辑多摄未知视场、未确认缩放、明显已裁切或焦距不符、RAW decode failure 时选择同一次快门已构图 JPEG，不再次裁切；有效 DNG 私有保全。相机物理切换重新建立会话，不继承另一物理镜头的 AF/AE/数字倍率。
- 版本 3 shutter snapshot 固定 RAW framing（倍率、正常流尺寸、焦距）和出片 MP 上限；v1/v2 snapshot 保持旧无上限语义。镜头/选项变更不能回写已经排队的快门；原片与可编辑配方保留。12MP 是新相机偏好默认、24/48MP 基于可用路由限制展示，最高实际尺寸可选。对实际渲染尺寸使用整数像素面积上限，绝不放大；相册直接成片的 cap 不限制编辑器以后自行选择的导出。物理片边在 native 中已有画布扩展，外部白纸等矢量边框可继续增加画布（照片像素和画布必须分列）。
- native 片边使用现有矢量轮廓，仅低像素 pitch 增加 8/16 子行面积覆盖；常见高分辨率仍是原 4 子行。不是把小照片整体放大来伪装细节，也不是另套胶片。物理片边字体/孔位/曲线保留；非常小照片仍受最终画布采样极限，不能使边框有无限分辨率。
- APK 下载页现在用真实复制完成字节数、`System.nanoTime` 每约 500ms 计算速度；停流 1.5 秒显示 0，恢复后继续；缓存校验/验证阶段不显示网络速度。没有改签名、哈希、主机、HTTPS、重定向和安装权限政策。
- 相册 JPEG/HEIF 与相机 JPEG 共用已有 ingress。普通 sRGB 去 EOTF→linear ProPhoto 的快路径不动；P3/Adobe RGB等受支持矩阵/TRC 的 opaque RGB8 在 NDK lock 不可用时，用 Android `getColor` 的实际 profile 分量+现有适配矩阵回退，不再截成 sRGB。Ultra HDR gainmap 专用分支保持原样；不假装重建厂商 ISP 之前的真实 RAW；不改胶片物理参数、色相、默认曝光或历史配方。CCTF 开关提示正常输入已线性化，不进行默认二次 EOTF。

## 未实现的关键需求：真正 Camera2 maximum-resolution RAW sensor mode

**优先级 P0（下一位 Astra 必须先查，不是已实现）。** CameraX 的 `PREFER_HIGHER_RESOLUTION_OVER_CAPTURE_RATE` 与最高 normal resolution strategy 不是 `SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION`。
Android 12+ 如声明 `ULTRA_HIGH_RESOLUTION_SENSOR`，读取 `SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION` 的真实 `RAW_SENSOR`、sensor active/pixel array maximum mode、可用帧率和 stream combination。若只提供 normal RAW 或 HAL 拒绝，不存在可由 APP 假造的 50MP sensor RAW；38MP/12MP 等按真实能力出片。PCM / RAW10 / RAW12 / RAW_PRIVATE 不能直接当成可传给 DngCreator 的 RAW_SENSOR buffer；检查格式、pixel/row stride、sensor bit depth/white level、CFA、黑电平、色彩矩阵、最大模式标定和 vendor metadata。

建议独立 capability-gated `MaximumRawCaptureBackend`，而不是把 Camera2Interop 的 pixel mode 直接塞到 normal CameraX session：
1. 获取可独立打开的真实 camera ID。隐藏 physical camera 仅能由公开 logical parent 的 OutputConfiguration pin 时，必须确认该组合支持 maximum mode；不假设厂商权限。
2. 由单一 Camera2/CameraX 会话协调器获取 lens/zoom/AF/AE/rotation 原子快照、暂停预览与当前回调 generation。不要同时打开竞争同一传感器的两个 session。用受控 `SessionConfiguration`、`ImageReader(RAW_SENSOR, maxW, maxH, maxImages=1..2)`、同帧 JPEG（只有 HAL 确认 maximum-compatible 才用），声明每个 `OutputConfiguration.addSensorPixelModeUsed`；检查 `isSessionConfigurationSupported` 行为并处理厂商假阳性。准备 capture request：`SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION`，合适 3A / flash / sensor exposure / 确认的 crop/zoom/physical ID；预览不能在拍摄过程中静默切换实际镜头。
3. 对 RAW Image 和 `TotalCaptureResult.SENSOR_TIMESTAMP` 建立严格同帧配对、超时和异常关闭；必要时用 `getPhysicalCameraResults()`。用匹配的 `CameraCharacteristics` 和结果构建 `DngCreator`，设置实际 EXIF orientation，校验源分辨率和 DNG 完整性，完成文件 fsync，再进入现有 capture journal。独立 RAW-only 情况不要混配另一次快门的 JPEG 或读取 embedded preview 冒充 RAW；应让 RAW-only 正常开发或仅私有保全。
4. 记录真实物理 ID、焦距、sensor pixel mode、active array、pre-correction active array、zoom ratio、SCALER_CROP_REGION、RAW_CROP_REGION（API34+ cropped RAW use case）、输出 DNG dimensions。普通 RAW_SENSOR 未显式选择 CROPPED_RAW 通常保持整幅视场，但厂商、EIS、畸变校正、DNG DefaultCrop / ActiveArea 与 PreviewView fill-center 可能不一致。用传感器坐标的实际视野映射验证，不能仅凭文件尺寸判断 FOV。若无法证明同一视场，不把 uncertain RAW 自动作为成片，保留原片并正常 JPEG。
5. 避免 50MP full float + 第二次全幅拷贝。研究 native LibRaw `cropbox`（CFA 相位/黑电平/光学黑边/去马赛克 guard margin、Fujifilm X-Trans 与相机的 DefaultCrop/旋转）在 unpack 后、demosaic 前的可验证 ROI；若不能证明 CFA crop 的正确性，保持本分支的 scene-linear crop before filming。后者**不是 Bayer 原始裁切**，且当前 upstream auto-exposure 仍按完整帧测光再对 crop 应用同一个全局 gain；相机专用裁切域测光需要有明确基线，不能重新改历史配方。为像素上限保留抗混叠 downsample；当前 direct photo cap 在 render 后执行，尚未降低 LibRaw 50MP 全帧 decode 的峰值。
6. 先交替测试 1×/2×/物理超广/长焦、横竖、焦点与 AE、square、RAW-only 和正常 paired、取消/超时/切后台/进程重启、OOM、重开编辑。不改变正式签名和版本发布流程。

公开 API：
- [Camera2 SENSOR_PIXEL_MODE](https://developer.android.com/reference/android/hardware/camera2/CaptureRequest#SENSOR_PIXEL_MODE)
- [Maximum-resolution stream map](https://developer.android.com/reference/android/hardware/camera2/CameraCharacteristics#SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION)
- [OutputConfiguration.addSensorPixelModeUsed](https://developer.android.com/reference/android/hardware/camera2/params/OutputConfiguration#addSensorPixelModeUsed(int))
- [CameraX ResolutionSelector](https://developer.android.com/reference/androidx/camera/core/resolutionselector/ResolutionSelector)
- [CameraSelector physical ID](https://developer.android.com/reference/androidx/camera/core/CameraSelector.Builder#setPhysicalCameraId(java.lang.String))
- [SCALER_RAW_CROP_REGION](https://developer.android.com/reference/android/hardware/camera2/CaptureResult#SCALER_RAW_CROP_REGION)

## RAW 外部相机及 JPEG：证据边界、进一步调研

外部 RAW 不是从零新增：当前 `RawFormats.kt`、`SourceDetect.kt` 和 OpenDocument 路径已覆盖 DNG、CR2/CR3、NEF/NRW、ARW、RAF、ORF、RW2、PEF、3FR、IIQ 等。用型号/压缩变体/实际解码承诺；支持 mime/扩展名不等于全部设备可解。当前 shipping LibRaw 0.22.2 patched serial，USE_ZLIB 与 USE_JPEG 受 CMake 启用；默认不带 DNG SDK/RawSpeed/LCMS，不能笼统承诺 JPEG XL、所有 HE/HE* NEF 等变种。参考仓库 [LIBRAW.md](dependencies/LIBRAW.md) 的**历史实测**：SM-S948W Android 16 上 Fujifilm X100S 压缩 RAF（upstream #845）serial 三次相同 digest `c18a1e36f5f1f5cc9b20599e44ef8a10b708d68cea6458915865f3b7c2531d8e`，OpenMP 五次不同；本分支没有重新实机解码。MotionCam DNG 2736×3648 保留真实 shape、typed Samsung Expert RAW JPEG XL 退回不计为 sensor-linear 支持。该历史资料中的旧 12MP/64MiB cap 不代表当前 raw decoder，检查当前 native input admission 与 fd path，禁止为速度关闭 memory/safety gates。
研究 [LibRaw API cropbox](https://www.libraw.org/docs/API-datastruct-eng.html)、[LibRaw supported cameras](https://www.libraw.org/supported-cameras)、[RawSpeed](https://github.com/darktable-org/rawspeed)（解包及相机数据库，不是整套去马赛克/显影）、[RawTherapee](https://github.com/RawTherapee/RawTherapee)、[darktable demosaic](https://docs.darktable.org/usermanual/5.6/en/module-reference/processing-modules/demosaic/) 与 [input color profile](https://docs.darktable.org/usermanual/5.6/en/module-reference/processing-modules/input-color-profile/)。先用同一授权 RAW fixture、同一 LibRaw 配置和目标 DCP/ICC 验证，之后考虑新的解包/去马赛克/色彩校准路线。不要复制不兼容许可证代码或通过开关破坏 0.22.2 当前确定性与安全补丁。

JPEG/HEIF 不是无损反变换可恢复 RAW 的数据。消费相机已做 AWB、局部 tone mapping、锐化、降噪；JPEG EOTF 的逆函数不是这些 ISP 的逆函数。保持真实嵌入 profile、避免超范围色域的隐式 sRGB 裁切、避免两次 transfer decode；对 Ultra HDR 用 base 与显式 gain map 重构（API34+），保留不足时的明确边界。不默认为所有照片加曝光或旋转色相，不将不同 RAW 照片当 JPEG 的对照，先固定同一 JPEG、同一预设/种子/尺寸与模式做 baseline/candidate。可再设计可撤销的「保留原图曝光」默认关闭策略与照片特定测光，先借同一输入的色板、肤色、绿色、亮部梯度验证。

## 验收矩阵（仅已执行的为 PASS）

| 项目 | 已观测 | 还要验证 |
|---|---|---|
| 底栏 Material3 玻璃磨砂布局、光学居中 | 合成设计预览经用户批准；FrostDockPolicy 两 JVM tests 通过，448 组区域预算计算；48 组近似布局检查 | Android 实际截图、滚动背景、TalkBack、减透明、120 Hz |
| 系统栏 camera vs gallery/editor/about | 实现单路由 owner，新增 route/lifecycle test 源码 | 真实 Android 相机→图库、相机→编辑、图库/编辑→Home 单次手势、转后台恢复、系统顶部栏；未跑 |
| 真物理镜头选择 | Android Camera2 / CameraX 源码能力接线，选择失败返回自动 | 记录请求与实际捕获物理 ID、EXIF 焦距、实际 FOV/焦点/曝光。未知必须记未知 |
| 2× RAW | 真实 pure Kotlin crop tests：8192×6144→4096×3072 理论模型、4000×3000→2000×1500 理论模型，宽高/横竖/焦距异常门禁 | 设备：普通 raw size、实际 decoded size/crop pixels/保存 photo pixels/canvas pixels 分列；同一构图；禁止将聊天压缩图当相册原图 |
| 真最大 RAW 模式 | 广告能力读取与 UI 区别；**独立 maximum capture 未实现** | 前述 P0。K80 Ultra、OnePlus、Adreno/Mali 实际 capability 和保存证据 |
| 输出像素 cap | 144 组极端长宽/上限；8MP不放大；旧v1/v2语义保留 | 实际相机连续两张选择12/24/48/max、重启恢复、RAW/JPEG fallback，不二次 crop |
| Native 片边 | 新鲜完整 CPU O2 编译；`test_edge_fast: ALL OK`，20 gate/seed、800T、645/135 分带无异常（不是 Android GPU 测试） | 对同一授权低像素原片检查字体/孔位、fast/exact 与真机成片，量化边框画布 |
| RAW 导入 | RawFormats 6 JVM tests；历史 X100S 压缩 RAF 的 Android serial 证据见上 | 当前 APK 用固定原片/sha、型号和压缩变体验证；其他厂商的扩展名不构成真实支持证明 |
| 相册 JPEG，SDR sRGB | 普通源路径没有改变。现有 `NativeBitmapIngressTest` 真实基色断言源码 | 同一 JPEG + 同一 look/seed baseline→candidate，记录 profile、native/software、ProPhoto linear hash与最终结果；未在本环境执行 Android codec |
| 相册 JPEG，嵌入 Display P3 | 新增强制无 JNI 的实际 P3 bitmap profile回退测试源码（待 Robolectric/Android）；正常 native ingress不动 | 用同一嵌入ICC的JPEG实际 decode 与无JNI fallback 比对（尤其 P3 green），记录 decode route/颜色空间及最终色差；未跑 |
| 相册独立 Ultra HDR | gainmap 专用分支未改；现有 `UltraHdrInputTest` / `HdrCodecInstrumentationChecks` | 独立真实 gainmap JPEG fixture，同一 source/recipe baseline 与 candidate，记录 profile/是否增益图/重构 linear range/final output；未跑 |
| 下载速度 | 实际 Kotlin 速率与 stall/恢复测试通过；共5项 pure crop/rate tests | 真 GitHub 无VPN网络不可保证，启动检查/下载/校验/签名与显式安装流程实际体验 |
| 快照 | 实际 CameraShotSettings/CameraOutputPreset Kotlin serializer 与轻量 non-Android state stub，10格式两快门与 v1兼容通过 | Android 完整 testDebugUnitTest / v3 serialized journal 恢复/Source EXIF |
| Android compile/coverage/安装 | 本地无 SDK/Gradle/设备，等待分支编译证据 | 先跑无签名 ARM64 build，仅在最终受审 SHA 上；镜头组件 API 和 Compose/HDR instrumentation 编译，真机覆盖安装留最终发布 |

测试主机 Kotlin 2.4.21，JUnit 4.13.2；Linux native g++ C++17 O2 四请求 worker，实际 native 当前源码。
所有 UI 预览、调试构建和开发测试数据都不是正式签名 APK。经用户批准发布 1.4.5 时使用独立 v145 正式工作流，绝不触发 v144。

## 下一位 Agent 的最小交接

1. 取本分支并检查真实 HEAD，先运行无签名 ARM64 compile；修复实际 Kotlin/Compose/API编译错误，不删功能。
2. 完成真正最大 RAW 独立会话 P0 与真机的 2×/多物理镜头验证；相册 JPEG 同输入三路线对照验证。查明确实能改善才改算法。
3. 完成其他待验项，签名与正式发布仅由用户最终授权；保留原正式 signer/applicationId，下一版本 1.4.5/44，建立单次 ARM64 build、sign、验证同 artifact 的新 reviewed tree 绑定；Release 只有 APK。
