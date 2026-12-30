# Argentroom 文档 · Documentation

[简体中文](../README.zh-CN.md) · [English](../README.md) · [下载正式版 / Download](https://github.com/zy839971925-zyy/Argentroom/releases/latest)

**成像技术手册 · Imaging pipeline**　[中文](DARKROOM.zh-CN.md) · [English](DARKROOM.md)  
从 800T 的一条灯边追到扫描锐化，再检查分带、缓存与文件写入。

## 使用指南 · Photographer’s guide

| 任务 | Guide |
| --- | --- |
| 安装、选片、做出第一张照片 | [Getting started](getting-started.md) |
| Material 3 与导出动画 | [1.4.1 界面与引导](releases/v1.4.1.md) · [1.3.14 界面变化](releases/v1.3.14.md) · [旧版样式与权限](STUDIO_STYLES_AND_ACCESS.md) |
| 选胶片、相纸和预设 | [Films and papers](films-and-papers.md) · [125 presets](PRESETS.md) · [徕卡仿色](COMMUNITY_DISPLAY.md) |
| 调色、对比、控制光晕 | [Editing](editing.md) · [历史与构图](editing.md#history-and-framing) · [How the engine works](how-it-works.md) |
| 导出格式、尺寸、速度 | [Exporting](exporting.md) · [Diagnose a slow export](exporting.md#when-a-single-photo-takes-minutes) |
| 解决权限、存储和升级问题 | [FAQ](faq.md) |

## 开发与维护 · Development

| 任务 | Reference |
| --- | --- |
| 找模块、配置开发环境 | [Architecture](ARCHITECTURE.md) · [Versions and build tools](EXECUTION_INDEX.md) · [Maintainers](MAINTAINERS.md) |
| 检查 800T 的高光红晕与扫描锐化 | [Halation edge profiles](HALATION_RIMS.md) |
| 核查全宽裁剪是否复用曝光 | [Full-width crop](FULL_WIDTH_CROP.md) |
| 核对上游和数据格式 | [Profile sources](UPSTREAM_PARITY.md) · [Mask schema](MASK_JSON_SCHEMA.md) |
| 验证渲染和性能 | [Pipeline checks](ANDROID_PIPELINE_CHECKS.md) · [800T measurements](PERF_EDGE_EXPORT.md) · [裁剪](FULL_WIDTH_CROP.md) · [蒙版](MASK_ROWS.md) · [Device protocol](RELEASE_CHECKLIST.md#measure-a-phone) |
| 构建签名包和发布 | [发布流程](RELEASE_PREPARATION.md) · [Release checklist](RELEASE_CHECKLIST.md) · [GitHub Actions](../.github/workflows/README.md) |
| 核查许可、署名、源码包 | [Licensing](LICENSING.md) · [Notices](../NOTICE.md) · [LibRaw](dependencies/LIBRAW.md) |

[Contributing](../CONTRIBUTING.md) · [Security](../SECURITY.md) · [Changelog](../CHANGELOG.md)

## 历史资料 · Archive

- Historical development records (immutable public snapshots, not current release instructions): [1.4.5](https://github.com/zy839971925-zyy/Argentroom/blob/e676cb017f88639a4e84a575ba26bddfecd799b3/docs/PRODUCT_145_CAMERA_HANDOFF.md), [1.4.6](https://github.com/zy839971925-zyy/Argentroom/blob/e676cb017f88639a4e84a575ba26bddfecd799b3/docs/PRODUCT_146_STUDIO_HANDOFF.md), [old 1.3.10 procedure](https://github.com/zy839971925-zyy/Argentroom/blob/89edfddeeca7ec0d8362cb693882141b8ecf4e09/RELEASE_HANDOFF.md).
- [R5](history/PERF_R5_REPORT.md) and [R6](history/PERF_R6_REPORT.md) record earlier host benchmarks.
- The [upstream production plan](PRODUCTION_READINESS_PLAN.md) records the original project’s milestones.

- [1.4.6 before/after UI proof (archived screenshots)](https://github.com/zy839971925-zyy/Argentroom/blob/e451baf7e88228addf429b8f8475431132105d35/docs/PRODUCT_146_COMPARISON.md).
