# Argentroom · 1.4.5 与 1.4.6 界面对照

两组均为 Android Compose 在 Robolectric API 35 原生图形模式下的实际截图。使用相同的 390 × 844 dp、mdpi、简体中文、深色主题和静态样片。没有连接相机或手机。图库及相册显示测试环境的缩略图占位，不能用于判断实际照片的透射效果。编辑器使用正式外框与标尺组件，样片和参数固定。相机使用真实控制组件、模拟焦段和静态取景图，没有测量快门延迟。

| 场景 | 1.4.5 · b7be4cf | 1.4.6 · 822e043 |
|---|---|---|
| 简单模式 · 片边入口 | <img src="studio-146/before/simple.png" width="310" alt="旧版简单模式"> | <img src="studio-146/after/simple.png" width="310" alt="新版简单模式"> |
| 精确导出 · 去除重复边框 | <img src="studio-146/before/export.png" width="310" alt="旧版精确导出"> | <img src="studio-146/after/export.png" width="310" alt="新版精确导出"> |
| 专业模式 · 照片与动态面板 | <img src="studio-146/before/pro.png" width="310" alt="旧版专业模式"> | <img src="studio-146/after/pro.png" width="310" alt="新版专业模式"> |
| 相机 · 镜头与曝光 | <img src="studio-146/before/camera.png" width="310" alt="旧版相机"> | <img src="studio-146/after/camera.png" width="310" alt="新版相机"> |
| 图库 · 搜索与筛选 | <img src="studio-146/before/gallery.png" width="310" alt="旧版图库"> | <img src="studio-146/after/gallery.png" width="310" alt="新版图库"> |
| 相册 · 创建与封面 | <img src="studio-146/before/albums.png" width="310" alt="旧版相册"> | <img src="studio-146/after/albums.png" width="310" alt="新版相册"> |
| 设置 · 跳转与分组 | <img src="studio-146/before/settings.png" width="310" alt="旧版设置"> | <img src="studio-146/after/settings.png" width="310" alt="新版设置"> |
| 首次引导 · 样片与选项 | <img src="studio-146/before/welcome.png" width="310" alt="旧版引导"> | <img src="studio-146/after/welcome.png" width="310" alt="新版引导"> |

## 在本地重现

在仓库根目录运行以下命令，截图输出到 `app/build/reports/studio/`。如本机已缓存测试任务，需显式重新执行该测试。基线在独立工作树中运行同一测试文件，移除新增的 lensControl 参数，使用旧状态文字 `2×  ·  DNG`。

```sh
ARGENTROOM_STUDIO_PROOFS=1 ./gradlew -Pspk.abis=arm64-v8a :app:testDebugUnitTest --tests '*StudioComparisonTest' --rerun
```

[返回工程交接与验证](https://github.com/zy839971925-zyy/Argentroom/blob/e676cb017f88639a4e84a575ba26bddfecd799b3/docs/PRODUCT_146_STUDIO_HANDOFF.md)

## 读图记录

- 在这一组方形样片上，简单模式的照片显示宽度由约 298 dp 增至 378 dp，底栏从四项变为五项。专业模式仍能同屏显示七项。
- 精确导出原有的胶片边框折叠区消失，跟随设置移到渲染标题行。导出按钮顶边从约 257 dp 上移至 231 dp。
- 图库首行缩略图从约 233 dp 上移至 166 dp。这个宽度下筛选条首屏仅显示全部和 RAW，其他格式及编辑状态需横向滑动。设置快捷栏同样允许横滑。相册第四张封面已离开底栏遮挡区域。
