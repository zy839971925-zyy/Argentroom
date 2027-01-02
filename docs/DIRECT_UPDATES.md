# 软件更新 · GitHub direct distribution

1.3.9 及以前的正式包没有联网权限。第一次请从
[官方 Releases](https://github.com/zy839971925-zyy/Argentroom/releases)
下载新 APK，覆盖安装即可；无需卸载。具备更新器的 GitHub 正式版才有下列入口。

**设置 → 软件更新**位于设置页面顶部。直接点「检查更新」只执行本次查询，不会代你开启任何开关。

- **正式版 Stable（默认）**：仅查询官方仓库正式发布；原有用户无需迁移或手动设置。
- **Beta（主动选择）**：查询同一官方仓库最近 20 个公开 Release，可选择最高有效数字版本的正式版或 Pre-release；草稿、非标准标签、没有唯一有效 APK 的预发布、重复标签一律不能作为候选。API 不可用时只回退 Stable，并明确标识。切换时取消旧查询/传输、清理原渠道暂存安装包和日志，保留自动检查与非计费网络的选择。若已安装较高版本的 Beta，切回 Stable 只等待下一个更高的兼容正式版，不降级、不卸载。详细发布与转正约定见 [渠道发布规范](RELEASE_CHANNELS.md)。

- 自动检查默认开启，已有明确关闭的用户设置会保留。每次冷启动在后台查询一次，不在重新组合、回到前台或返回系统安装授权界面时重复查询；没有驻留后台的周期服务。取景和编辑不等待网络。离线不会弹窗打断，仍可随时手动重试。
- 「非计费网络自动准备更新」默认关闭，需先开启自动检查。开启后仅在 Android 标记为已验证、非计费的网络下载。下载绑定到所选网络；掉线不自动切换到流量。私有暂存包可跨重启使用，最多保留一个版本。
- 发现更新时只在图库提供提示，不弹窗打断编辑或取景。详细页显示目标版本、安装包大小与 GitHub 正式发布正文，已是最新版也可查看日志。优先并发查询固定 HTTPS 镜像中的 GitHub 正式发布元数据，择新且同版本摘要矛盾时不提供直接安装；两个镜像均无有效响应时尝试官方 API。手动检查时，如果镜像没有发现新版，还会限时咨询官方来源；官方不可达时只报告「当前可用来源未发现新版」，不保证镜像已同步。已发现新版或遇到同版安装包信息冲突时，不用这一额外请求覆盖镜像结果。正文缺失时尝试内置或固定 CDN 的同版本日志；同版本的历史日志可离线查看，并标明缓存。若 GitHub 暂时无法提供日志，明确显示无法读取而非声称没有日志。可稍后再看、跳过，也可去官方发布页。
- 下载、SHA-256 与签名验证都不能自行安装。点「安装」后，如 Android 要求先授权「允许来自此来源」，可保持关闭、稍后再来或前往发布页。允许后回到应用再次点安装，最后由 Android 确认覆盖更新。不会安装其他软件，不会要求卸载。
- 请求仅用于固定仓库的正式发布元数据和 APK；不发送照片、编辑记录、设备标识或遥测。GitHub、固定镜像和日志 CDN 会看到连接的 IP 与基本 HTTP 头；不嵌入账号凭证。胶片、相机及导出仍完全在本机运行。

## Build & verification contract

`./gradlew :app:assembleRelease` defaults to the **offline** channel with no networking or package-install permissions. Direct GitHub distribution must explicitly add `-Pspk.updateChannel=github` to the release build and its matching instrumentation build. The switch never grants updater permissions to debug/optimized. Do not submit the direct-distribution APK to Google Play.

The higher-priority release manifest contributes a private channel marker and precisely `INTERNET`, `ACCESS_NETWORK_STATE`, and `REQUEST_INSTALL_PACKAGES`. Runtime additionally requires the expected package, current published signing certificate, all three permissions and a non-Play install. Unknown installer metadata errors fail closed; a legitimately absent installer name is a normal sideload. A future certificate rotation needs explicit review. Check the *merged/built APK*, not just the source manifest.

Stable accepts only a stable, non-draft release from `zy839971925-zyy/Argentroom`. Beta accepts a bounded list from the same repository. The version must be canonical and APK metadata must identify exactly one uploaded asset with matching canonical URL, exact byte count and SHA-256; absent or conflicting metadata remains advisory. A cached body does not relax the cryptographic install gate. APK downloads verify HTTPS transport hosts, byte count and SHA-256. Before hand-off, validate the package, higher versionCode, tag/versionName, current signing identity, actual packaged ARM64 ELF files and device ABI. A cached APK is rehashed and reverified on every installation attempt. Starting a session never selects silent install; Android 12+ explicitly requires user action.

Connectivity is determined by the device's actual route. No VPN is required by Argentroom itself, but GitHub API/web/asset-host reachability differs by network. Fixed HTTPS mirrors are tried first. If neither provides usable release metadata, consult the official API. An explicit check also makes a short official request when mirrors report no update; an unavailable official endpoint means only “no newer release found in the available sources,” not proof that a mirror is up to date. A newer release or a conflict already identified by the mirrors is not overridden by this extra check. The official APK URL remains a download fallback. Proxy redirects are rejected. A canonical GitHub package request alone may follow one validated HTTPS redirect to release-assets.githubusercontent.com. Mirrors are not trusted to authorize an installation: same-version conflicting metadata disables direct install and package size, SHA-256, signer, package name, version and ABI remain verified. Network access varies; it is not guaranteed where every available route fails. No embedded GitHub tokens, custom TLS trust or cleartext fallback is used. The APK is streamed into a private cache and Android confirmation remains mandatory.


**Interrupted downloads.** Within one active download, if a fixed mirror loses its
connection after writing a valid-length prefix, the next route may request only
the remaining APK bytes. Range responses must describe the exact remaining byte
interval and the declared total size, with identity content encoding. A route
that ignores Range restarts progress and sends the whole file. The prefix and
suffix are tentative bytes until the complete APK matches the release SHA-256;
wrong ranges or a mismatched combined digest may retry that route once without
Range. A cancelled, failed or restarted download never resumes from an old
partial, nor are tentative bytes installer-visible. The separate package,
version, ARM64 and signing-certificate checks are unchanged. See [RFC 9110,
Range Requests](https://www.rfc-editor.org/rfc/rfc9110.html#name-range-requests)
and [Android HttpURLConnection](https://developer.android.com/reference/java/net/HttpURLConnection).

Platform references: [GitHub releases REST API](https://docs.github.com/en/rest/releases/releases), [Android manifest merge priorities](https://developer.android.com/build/manage-manifests), [PackageInstaller.SessionParams](https://developer.android.com/reference/android/content/pm/PackageInstaller.SessionParams), [Google Play sensitive-permissions policy](https://support.google.com/googleplay/android-developer/answer/16558241).

The installer callback is explicit and not exported. On operating systems that restrict background activity launches, the receiver does not start any UI: a one-shot system confirmation is delivered only to the matching install session's resumed, visible update dialog. Cancelling the system install keeps the verified package available.

### Choosing an Android installer

In **Settings → GitHub updates → Update installer**, choose **Ask each time** (initial
setting), **Use my Android default**, or the existing **built-in confirmation**.
The update dialog can change the same preference. This is a routing preference,
not a private copy of the device's installed-app list. Ask each time uses Android's
chooser even when a default is already set. Following the default honors a replacement
that advertises a public `ACTION_VIEW` handler for APK files; a utility without this
contract cannot be invoked. If no compatible handler is available, choose the built-in
option and retry without downloading the verified bytes again.

The direct-release channel, user unknown-source consent, asset digest, package, ABI,
version and production signer checks apply before any handoff. The non-exported provider
shares one immutable `content://` APK with temporary read permission only, never the
download folder, image library or originals. The selected app may have its own Android
install-source confirmation. Opening, cancelling or returning does not indicate installation
succeeded. Automatic background downloads never present or open an installer.
