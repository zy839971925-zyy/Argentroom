# Argentroom · v1.3.8 发布交接

正式安装包以 [GitHub Releases](https://github.com/zy839971925-zyy/Argentroom/releases) 为准。 目标仓库为 [zy839971925-zyy/Argentroom](https://github.com/zy839971925-zyy/Argentroom)。
源码基线 [a3d8a0e](https://github.com/zy839971925-zyy/Argentroom/commit/a3d8a0e3937d5a26bd4bb26f93bad7e228375442)，公开升级起点为 [v1.3.7](https://github.com/zy839971925-zyy/Argentroom/releases/tag/v1.3.7)，versionCode 31。
目标 `com.argentroom.app` / `1.3.8` / `32`。保留 [两条署名](NOTICE.md) 和[双语发布说明](docs/releases/v1.3.8.md)。

1. **核对来源。** 已在合并后的仓库里无需解压覆盖。若收到带增量 Git bundle 的交接包，
   先按包内说明在干净的官方克隆导入、核验提交与树；bundle 需要上游基线，并非完整 Git 历史。
   保留仓库的公开测试夹具 `debug.keystore`，它只用于测试签名。
   包外的验证附件、内部脚本、签名材料、个人照片和日志一律不要提交。远端 main 变化、标签或版本已占用、证书或授权不符都要停查。不得强推、重置远端或移动标签。
2. **验证源码。** 按[工具链](docs/EXECUTION_INDEX.md)执行 `bash tools/ci/source_checks.sh`，复核差异后依仓库规则评审合入。
   推送触发的 **Build** 只生成测试签名的 ARM64 APK，不能发布。记录已审核的官方 main 完整 SHA。
   在该 SHA 手动运行 [CI](https://github.com/zy839971925-zyy/Argentroom/actions/workflows/ci.yml)；
   通过后手动运行 [Release](https://github.com/zy839971925-zyy/Argentroom/actions/workflows/release.yml)，
   分支 main、`tag=v1.3.8`、`sign_only=false`、`publish=false`。这是未签名预检，签名和发布任务应跳过。
3. **检查体验与画质。** 先按[实验对照](docs/FILM_LAB_VALIDATION.md)与[内置相机](docs/CAMERA_DRIVE.md)复测。 见[首启与两种界面](docs/STUDIO_STYLES_AND_ACCESS.md)、[800T 片边测试与边界](docs/PERF_EDGE_EXPORT.md)
   和[真机清单](docs/RELEASE_CHECKLIST.md#measure-a-phone)。主机计时不是相册总耗时，模拟器不能证明手机达标。
   区分新增片边测试和非有限输入的既有 sanitizer 诊断，不要标为全面通过。缺真机或其他验收条件要明确报告。
4. **签署并验证。** 按[受保护环境要求](docs/RELEASE_CHECKLIST.md#protected-environments)核实所有审批与正式密钥，
   仅在获得授权、版本未占用、所有前置检查通过且官方 main 仍等于审核 SHA 时，在该提交创建受保护标签。
   从 main 再运行 Release：`tag=v1.3.8`、`sign_only=true`、`publish=false`。签名任务需要 `release-signing` 环境批准；
   必须核对**本轮**候选、运行/尝试编号、产物 ID 与摘要。不要重用预检 APK、在本机重签，或更换证书。
   证书 SHA-256 须为 `9e872928865be610c16c5eae357ef37d167074bb368882df122ebb6c487592e4`，不是 APK 文件摘要。
   同一个 APK 须含 arm64-v8a 与 x86_64，API 35 模拟器装回的 base APK 哈希需一致。
   原样通过运行中导出编号、Activity 重建、终态和其他全部校验。失败后须重新跑全流程，勿拼接不同轮次。
5. **发布。** 仅在明确授权后由所有者已认证的 GitHub CLI 使用成功签名轮次的 `public-...` 产物，
   按[五文件清单](docs/RELEASE_CHECKLIST.md#verify-the-public-release)逐项核对名称、APK 身份、哈希和证书，
   以双语说明创建草稿，核验远端摘要、标签与提交后再公开。禁止上传 `signed-release-...` 内部包、测试 APK 或调试材料。
   本路径不创建或替换令牌；若选择独立的工作流内置发布路径则须另满足 `release-publication` 环境要求。
   发布后复核公开页面、不可变状态与全部下载摘要，返回 Release 链接、提交 SHA、APK SHA-256、签名和未验项。
   任何门禁未通过均停止在当前步骤，说明具体原因；没有公开页面不能称为已发布。


## 日常 ARM64 与正式发布

后续日常开发可只编译 [ARM64](docs/ANDROID_PIPELINE_CHECKS.md#daily-arm64-iteration)，
不提高 minSdk 24。64 位处理器不代表系统支持 arm64-v8a；只装有 32 位 Android
运行库的设备不能安装此包。主机单测不等于手机 Android JNI、相机或导出实测。

当前正式流程仍需双架构。签名包会在 API 35 x86_64 上安装，再回读比对原包；
不能用另一个 x86 测试包替代正式包的结果。将来若只发 ARM64，先在隔离的
ARM64 Android 环境用测试签名证明可安装、可运行完整 JNI 及仪器测试，再审查
正式包契约和流程。测试签名不可覆盖正式应用，勿以卸载重装替代升级验证。
