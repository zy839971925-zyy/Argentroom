# Argentroom · 发布交接

**目标：** 将这份完整源码合入 [zy839971925-zyy/Argentroom](https://github.com/zy839971925-zyy/Argentroom)，
用 GitHub Actions 验证，在所有检查通过且获得授权后发布 **v1.3.0**。这是源码候选版，不是签名 APK，也不表示已经发布。

| 项目 | 值 |
| :--- | :--- |
| 基线 | [v1.2.0 · 16df9f8](https://github.com/zy839971925-zyy/Argentroom/commit/16df9f88e6df099783ce4d12d3ab00b1cf73602d) |
| 应用 | `com.argentroom.app` · versionName `1.3.0` · versionCode `24` |
| 测试构建 | `Build` → `argentroom-optimized-arm64`。使用测试签名，不得发布 |
| 正式候选 | `Release` → 同一 APK 含 `arm64-v8a` 与 `x86_64`，让模拟器验证原件 |
| 操作说明 | [发布清单](docs/RELEASE_CHECKLIST.md) · [工作流](.github/workflows/README.md) · [双语发布说明](docs/releases/v1.3.0.md) |

## 放行前逐项比对

**`Build` 变绿、文件名含 `optimized`，都不代表可以发布。** 该产物使用调试证书，不能给正式版用户做覆盖升级。
只发布本次 **`Release`** 工作流中已正式签名、实际安装并通过核验的**同一个 APK**，不要另行重构、重签或替换文件。

- **版本和包名。** 从官方 Releases 重新核对最新正式 APK 的 `versionCode`。已知基线为 v1.2.0（23）。
  本候选必须是 `com.argentroom.app`、`1.3.0`、`24`，且 24 必须仍高于线上版本代码。
- **签名。** 用 `apksigner verify --print-certs` 核对 APK 的签名证书 SHA-256，
  须与[已核验的 v1.2.0 生产证书](docs/RELEASE_CHECKLIST.md#protected-environments)一致。
  证书指纹与 APK 文件哈希是两项不同检查。不得自行改指纹或改用另一把密钥。
- **架构与来源。** 同一 APK 要含 `arm64-v8a`、`x86_64` 两套完整原生库。
  `v1.3.0` 标签、`main` 与审核提交 SHA 必须一致；核对工作流运行及尝试编号、产物 ID、
  归档摘要，以及已安装 APK 与待发 APK 的 SHA-256。模拟器安装通过不代表 ARM 真机达标。
- **任一项不符、没有获批的生产签名密钥或未获发布授权，停止在相应关卡。**
  详见[候选检查](tools/release/check_candidate.py)与[发布清单](docs/RELEASE_CHECKLIST.md)。

## 1 · 保留仓库里后来的改动

使用干净的克隆，先确认远端、已发布版本、标签和当前 `main`。如果更高版本已经发布、
版本号已占用或签名迁移尚未解决，先停下，不要重用标签或降低版本号。

**仅收到这个 ZIP 时**，在新工作目录从上面的基线创建集成分支，再把解压目录里的内容覆盖到分支。
以下示例假定当前目录中已有 `Argentroom-main/`，不会删除已有文件：

```bash
git clone https://github.com/zy839971925-zyy/Argentroom.git argentroom-integration
cd argentroom-integration
git switch -c integrate/argentroom-1.3.0 16df9f88e6df099783ce4d12d3ab00b1cf73602d
cp -a ../Argentroom-main/. .
chmod +x gradlew
git add --all
git update-index --chmod=+x gradlew
git diff --cached --check
git diff --cached --stat
```

- `cp -a` 要包含 `.github/`、`.gitattributes` 等隐藏文件；不要再套一层 `Argentroom-main/`。
  若用 Windows，请在 WSL 或保留执行权限的环境中解压，并复核脚本的文件模式。
- 这是完整源码快照，不含 Git 历史、私钥、构建缓存、机器路径、测试密钥和旧构建日志。
  仓库已有的公开调试夹具与日志不用删除。无夹具的解压版会使用本机 Android 调试证书。
- 审阅完整暂存差异，特别是工作流、原生代码和许可声明。只提交本次改动。
  在分支上合入最新 `origin/main`，逐项处理冲突，保留新功能，再走正常的代码审查和合并流程。
  不要直接覆盖远端、镜像删除或强推。**已经在合并后的仓库内时，跳过解压和覆盖步骤。**

## 2 · 先验证，不签名

1. 本地运行 `bash tools/ci/source_checks.sh`。构建环境见[工具链](docs/EXECUTION_INDEX.md)。
   检查 `Build` 产物；它只用于测试。
2. 合入主分支后记录审核过的完整 SHA。进入 [Actions → CI](https://github.com/zy839971925-zyy/Argentroom/actions/workflows/ci.yml)，
   在 `main` 手动运行，核对本次 SHA 和每一项结果。
3. 进入 [Actions → Release](https://github.com/zy839971925-zyy/Argentroom/actions/workflows/release.yml)，
   选择 `main`、`tag=v1.3.0`，**不要勾选 publish**。此轮只构建并检查未签名候选，无需提前打标签。
   此时签名与发布任务应显示跳过，不是发布成功。
4. 核对双语发布说明、画质、真机交互及[测速记录](docs/RELEASE_CHECKLIST.md#measure-a-phone)。
   未实测时不得把主机或模拟器的时间写成手机 4K–6K 达标。
   如需确认 Ultra HDR，在 Android 14 及以上测试机用同源测试 APK 运行[独立 JPEG/R 验证](tools/baseline/README.md#check-the-ultra-hdr-file-not-just-the-in-memory-map)。
   内存里挂载增益图并不代表最终 JPEG 一定保留了它。未经验证，不要写成真机已通过。

## 3 · 再签名，再发布

- 按[受保护环境清单](docs/RELEASE_CHECKLIST.md#protected-environments)核对签名身份、审批规则与不可变 Release 设置。
  **不向对话或日志抄送任何密钥、令牌、口令或签名文件。** 缺少签名材料或证书不匹配就停；
  `release-publication` 令牌只供 Actions 内置发布路径使用，若改用所有者已登录的 `gh` CLI 发布，不要求配置该环境令牌。
- 获得发布授权后，在同一审核过的 `main` 提交创建受保护的 `v1.3.0` 标签。
  不要移动既有标签。推送标签不会自动发布。
- 若不用 `RELEASE_GITHUB_TOKEN`，从 `main` 手动运行 **Release**，输入相同标签，勾选 `sign_only`、取消 `publish`。
  这会在 `release-signing` 保护下签署并验收本次运行生成的候选，再把经过校验的公开资产集留作短期 Actions artifact；
  不会创建 Release。确认工作流、APK 身份、签名、安装哈希、模拟器结果与资产校验和全通过后，
  只下载名称以 `public-` 开头的精简发布 artifact（不要用内部 `signed-release-` artifact），再用所有者已登录的 `gh` CLI 将其中原样资产上传为草稿；核对远端文件名、SHA-256、标签及目标提交后再发布。
  不要重新构建、重签、替换资产或上传测试 APK。若使用 `publish` 内置路径，则仍需 `release-publication` 环境令牌和该环境审批。
  若主分支有变、签名不符或任一关卡失败，停止并追查。修复后从完整检查重新开始。
- 完成后核对 [Release 页面](https://github.com/zy839971925-zyy/Argentroom/releases/tag/v1.3.0)、
  目标提交、正式 APK、LibRaw 源码及再链接包、两份 SPDX 与 `SHA256SUMS.txt`。
  向所有者返回链接、版本代码、提交 SHA、APK SHA-256 和未验证项。没有公开页面就不要报告已发布。

## 可分段使用的提示词

**只检查差异和构建：**

> 读 RELEASE_HANDOFF.md。把源码应用到基线分支，保留远端新改动，复核合并差异、许可和测试。只做构建及未签名预检，不创建标签，不签名，不发布。列出失败关卡和下一步。

**做一次真机验收：**

> 按 docs/RELEASE_CHECKLIST.md 的 Measure a phone，在获准的 Android 10+ ARM64 专用测试机上核对同版 APK 与配套测试 APK，运行 `--matrix`。记录 40 次全尺寸冷暖导出与所有失败，另测编辑器到相册，并核对白天反光与暗部边缘。禁止用缓存、缩图或关闭效果替代；不上传个人照片与日志。

**完成发布：**

> 按 RELEASE_HANDOFF.md 和 docs/RELEASE_CHECKLIST.md 用 GitHub Actions 发布审核过的同一提交。缺权限、证书不符或检查失败时停止；不要更换签名、强推或跳过门禁。返回 Release 链接、APK 哈希与实际证据。
