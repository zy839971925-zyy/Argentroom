# Argentroom · v1.3.11 发布交接

正式安装包以 [GitHub Releases](https://github.com/zy839971925-zyy/Argentroom/releases) 为准。 目标仓库为 [zy839971925-zyy/Argentroom](https://github.com/zy839971925-zyy/Argentroom)。
覆盖升级基线为不可变的 [v1.3.10 预发布](https://github.com/zy839971925-zyy/Argentroom/releases/tag/v1.3.10)，versionCode 34。
目标 `com.argentroom.app` / `1.3.11` / `35`。保留 [两条署名](NOTICE.md) 和[双语发布说明](docs/releases/v1.3.11.md)。

1. **核对来源。** 已在合并后的仓库里无需解压覆盖。若收到带增量 Git bundle 的交接包，
   先按包内说明在干净的官方克隆导入、核验提交与树；bundle 需要上游基线，并非完整 Git 历史。
   保留仓库的公开测试夹具 `debug.keystore`，它只用于测试签名。
   包外的验证附件、内部脚本、签名材料、个人照片和日志一律不要提交。远端 main 变化、标签或版本已占用、证书或授权不符都要停查。不得强推、重置远端或移动标签。
2. **验证源码。** 按[工具链](docs/EXECUTION_INDEX.md)执行 `bash tools/ci/source_checks.sh`，复核差异后依仓库规则评审合入。
   推送触发的 **Build** 只生成测试签名的 ARM64 APK，不能发布。记录已审核的官方 main 完整 SHA。
   按仓库要求核对 [CI](https://github.com/zy839971925-zyy/Argentroom/actions/workflows/ci.yml)；仅验证、不签名时，可在
   [Release](https://github.com/zy839971925-zyy/Argentroom/actions/workflows/release.yml) 选择 main、
   `tag=v1.3.11`、`sign_only=false`、`publish=false`。已进入正式签名时不要再并行触发这一轮；
   sign-only 本身会构建并检查它这一轮的候选包。
3. **检查体验与画质。** 先按[实验对照](docs/FILM_LAB_VALIDATION.md)与[内置相机](docs/CAMERA_DRIVE.md)复测。 见[首启与两种界面](docs/STUDIO_STYLES_AND_ACCESS.md)、[800T 片边测试与边界](docs/PERF_EDGE_EXPORT.md)
   和[真机清单](docs/RELEASE_CHECKLIST.md#measure-a-phone)。主机计时不是相册总耗时，模拟器不能证明手机达标。
   区分新增片边测试和非有限输入的既有 sanitizer 诊断，不要标为全面通过。缺真机或其他验收条件要明确报告。
4. **签署并验证。** 按[受保护环境要求](docs/RELEASE_CHECKLIST.md#protected-environments)核实所有审批与正式密钥，
   核对版本未占用、所有前置检查通过且官方 main 仍等于审核 SHA。签名不必先创建标签；在 main 运行 Release：
   `tag=v1.3.11`、`sign_only=true`、`publish=false`。签名任务需要 `release-signing` 环境批准；
   必须核对**本轮**候选、运行/尝试编号、产物 ID 与摘要。不要重用预检 APK、在本机重签，或更换证书。
   证书 SHA-256 须为 `9e872928865be610c16c5eae357ef37d167074bb368882df122ebb6c487592e4`，不是 APK 文件摘要。
   同一个 APK 只能含 arm64-v8a。API 35 运行时须能执行 ARM64，升级安装后回读的 base APK 须与正式包逐字节一致。
   原样通过运行中导出编号、Activity 重建、终态及 [Phone Gallery 首次保存](tools/ci/GALLERY_SAVE_PROBE.md)
   测试。失败后须重新跑全流程，勿拼接不同轮次。升级基线是已发布的 v1.3.10 ARM64 APK；新签名 APK 须继续通过 GitHub 渠道的二进制清单校验。
5. **发布。** 仅在明确授权后由已获授权的仓库所有者使用成功签名轮次的 `public-...` 产物，
   按[五文件清单](docs/RELEASE_CHECKLIST.md#verify-the-public-release)逐项核对名称、APK 身份、哈希和证书。
   确认 main 未移动，再使用精确审核提交建立新标签，创建双语说明的 Release 草稿；核验远端摘要、标签与提交后才公开。
   禁止上传 `signed-release-...` 内部包、测试 APK 或调试材料。
   本路径不创建或替换令牌；若选择独立的工作流内置发布路径则须另满足 `release-publication` 环境要求。
   发布后复核公开页面、不可变状态与全部下载摘要，返回 Release 链接、提交 SHA、APK SHA-256、签名和未验项。
   任何门禁未通过均停止在当前步骤，说明具体原因；没有公开页面不能称为已发布。


## 日常 ARM64 与正式发布

后续日常开发可只编译 [ARM64](docs/ANDROID_PIPELINE_CHECKS.md#daily-arm64-iteration)，
不提高 minSdk 24。64 位处理器不代表系统支持 arm64-v8a；只装有 32 位 Android
运行库的设备不能安装此包。主机单测不等于手机 Android JNI、相机或导出实测。

正式门禁不会接受另一个 x86 测试包：先验证旧版官方 APK 的 SHA-256、签名和包身份，在 API 35 上以 ARM64 安装旧版，再用新包原地覆盖，核对安装身份、实际 ABI、回读字节，并运行既有 JNI 和 instrumentation。缺 ARM64 支持、签名不匹配、安装失败或任一原门禁不通过就停止。模拟器翻译层不是真机速度、镜头或 HDR 验证。

首选 `sign_only=true, publish=false`。用该成功轮次的 `public-…` 五个文件原样发布，核对 GitHub 上每个附件的 SHA-256；不要上传整个 Actions ZIP。若选择内置发布，必须另有受保护 publication 环境及合适权限，不能用默认工作流令牌绕过。
