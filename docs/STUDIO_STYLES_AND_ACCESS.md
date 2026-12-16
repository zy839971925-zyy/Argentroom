# 暗房界面与首次授权

Android 13 及以上支持暗房冲印动画。在「设置 → 外观」关闭「暗房冲印动画」可切回经典快门。动画只作用于导出预览。

首次打开可直接选择 **Liquid Glass** 或 **Material 3**；之后在「设置 → 界面风格」随时切换。风格、降低透明度、Material 明暗主题和壁纸配色分别持久化，不写入照片配方或渲染缓存键。未保存过风格时默认使用 Material 3。已选的风格保持不变，已完成过引导的用户不会被重新拦截。「设置 → 权限设置」始终可用。

## 工作台与界面风格是两项选择

进入编辑器不再自动弹出帮助。首次编辑默认简洁工作台，使用过旧编辑器的用户可直接保留专业工作台。顶栏的模式开关只改工具的呈现范围，不会清空调整、重置配方、复制照片或选择另一套渲染引擎。简洁模式隐藏的专业工具仍会生效；要查看或修改它们，请切回专业。以后要看手势说明，从「更多」打开即可。

## 两种界面的边界

- **Material 3** 使用项目已有的 Material 3 Expressive、原生图标按钮、色调选区、涟漪、开关和浮动操作菜单。图库与设置支持浅色、深色、跟随系统；Android 12 起可用动态取色。照片与取景器周围始终为中性深色。
- **Liquid Glass** 是 Android 上的独立实现，不是 UIKit，也不声称逐像素等同于 iOS。悬浮控件使用定向反光、触点高光和连续回弹；图库、检查器选项和编辑阶段的选中镜片在支持的设备上实际折射控件内容。手指横移只移动反馈，抬起才切换阶段。照片、相机画面和导出像素都不进入这个着色器。
- **降级**：Android 13 以下、低内存、软件绘制、预览环境、关闭动画、窗口超出预算或着色器创建失败时，镜片改用普通绘制。用户开启「降低透明度」或系统提高可检测的对比度时，控件使用实色。镜片上限 131,072 像素，轨道记录上限 1,048,576 像素，不对全屏或预览做回读。窄屏和大字号可横向滚动；刻度尺数值和拖动区域各保留 48dp 触控目标。

设计依据：[Apple 的 Liquid Glass 分层与可读性指引](https://developer.apple.com/videos/play/wwdc2025/219/)、[Android Material 3](https://developer.android.com/develop/ui/compose/designsystems/material3)、[Compose 无障碍默认行为](https://developer.android.com/develop/ui/compose/accessibility/api-defaults)、[Android AGSL](https://developer.android.com/develop/ui/views/graphics/agsl/using-agsl) 与 [Compose 缓存图层](https://developer.android.com/reference/kotlin/androidx/compose/ui/draw/CacheDrawScope)。

### 开源方案取舍

检查的是下列固定提交的许可证、说明与构建配置，不是对所有发行版的兼容性结论：

| 方案 | 核对结果 | 取舍 |
| --- | --- | --- |
| [Kyant0 / AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass/tree/28df770f7a7b4e5aec58b3a27e4e242c72739625) | [Apache-2.0](https://github.com/Kyant0/AndroidLiquidGlass/blob/28df770f7a7b4e5aec58b3a27e4e242c72739625/LICENSE)，[Kotlin 2.5.0、Compose Multiplatform 1.13.0](https://github.com/Kyant0/AndroidLiquidGlass/blob/28df770f7a7b4e5aec58b3a27e4e242c72739625/gradle/libs.versions.toml) | 提供底层材质而非现成的编辑器控件，源码构建工具链与本项目不同。 |
| [chrisbanes / Haze](https://github.com/chrisbanes/haze/tree/04dea1c4b8c883213de4ff64b262387ba9ae5473) | [Apache-2.0](https://github.com/chrisbanes/haze/blob/04dea1c4b8c883213de4ff64b262387ba9ae5473/LICENSE)，[Compose Multiplatform 1.13.0、Jetpack Compose 1.13.1](https://github.com/chrisbanes/haze/blob/04dea1c4b8c883213de4ff64b262387ba9ae5473/gradle/libs.versions.toml) | [说明中的 SurfaceView 限制](https://github.com/chrisbanes/haze/blob/04dea1c4b8c883213de4ff64b262387ba9ae5473/README.md)与应用中可选的 GLSurfaceView 预览有关，不能假设全屏采样可行。 |

选择保持锁定依赖并在现有 Compose 轨道内实现局部效果。两库均未打包，也未复制代码或专有图形素材。限制是悬浮面板不会对实际照片做背景折射。

## 系统授权与回退

先说明用途，勾选后点击确认才调用 Android 系统授权，弹窗顺序由系统决定。可逐项取消、全部跳过或拒绝；不会自动打开系统设置。系统照片选择器与「打开文件」始终独立于图库权限。[Android 权限原则](https://developer.android.com/training/permissions/requesting) · [照片选择器及兼容回退](https://developer.android.com/training/data-storage/shared/photo-picker) · [部分照片访问](https://developer.android.com/about/versions/14/changes/partial-photo-video-access)

| Android API | 浏览图库 | 其他适用的运行时授权 |
| --- | --- | --- |
| 24–28 | READ_EXTERNAL_STORAGE | 保存到公共相册时的 WRITE_EXTERNAL_STORAGE |
| 29–32 | READ_EXTERNAL_STORAGE | ACCESS_MEDIA_LOCATION |
| 33 | READ_MEDIA_IMAGES | ACCESS_MEDIA_LOCATION、POST_NOTIFICATIONS |
| 34 起 | READ_MEDIA_IMAGES 与 READ_MEDIA_VISUAL_USER_SELECTED 同批申请，接受仅选中照片 | ACCESS_MEDIA_LOCATION、POST_NOTIFICATIONS |

有摄像头时才列出 CAMERA。媒体位置信息指照片已有 GPS，绝不申请设备定位；即使允许，导出位置仍默认关闭。通知拒绝不影响导出。选择部分照片不会被视作拒绝，也不会自动升级请求。没有新增权限、网络访问或安装能力。

旧系统可只授权相机。API 24–28 拍摄且缺公共写入权限时，先选择授权或「仅保存到应用内」；不会在系统弹窗消失时自动拍照。私有选择写入每张照片的队列记录，之后再授权也不会补发这张照片。私有分支不启动公共导出；保留原片与配方，异常明确区分原片、配方失败。可从相机缩略图进入编辑器并滑动查看原片。API 29 起无需旧存储权限。

## 验收入口

- 单元与界面测试：`StudioAccessTest`、`StudioLensPolicyTest`、`SpCameraCaptureFilesTest`、`BrandSchemeContrastTest`、`SettingsViewModelTest`、`StudioSetupUiTest`、`SettingsScreenUiTest`、`LibraryStudioUiTest`、`SpEditorChromeUiTest`。
- 在能解析完整锁定依赖的环境运行 `./gradlew :app:testDebugUnitTest`。真机另查：首启不主动弹窗、跳过仍可单张导入、授权后立即刷新、API 34+ 部分授权和撤销、旋转后不重复申请、旧系统相册拒绝与设置恢复、风格杀进程后保留、320dp/200% 字号/RTL、TalkBack、关闭动画与高对比度、连续拖动和取消、硬件着色器与软件回退。CPU 着色器样例或 JVM 测试不能代替这些真机检查。
