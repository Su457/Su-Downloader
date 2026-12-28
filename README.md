# Su Downloader

Su Downloader 目前主要开发 **Android 版**，支持下载视频、音频和图集。粘贴链接或从其他应用分享文本，选择画质、格式和保存位置，即可加入后台下载队列。

[Windows 桌面版](windows/README.md) 处于早期开发阶段，可从源码运行。两端独立保存设置、登录凭据、任务和历史记录，功能与更新进度各有差异。

## Android 下载与升级

| 入口 | 运行环境与用途 |
| --- | --- |
| [Android 版](android/README.md) | Android 7.0（API 24）及以上的 ARM64 手机。Kotlin 宿主内置 yt-dlp 与 FFmpeg，提供后台下载、内置登录和媒体处理 |
| [Flutter 界面](flutter_ui/README.md) | Android 客户端的界面模块，使用 FlClash 公共组件，通过平台通道访问 Kotlin 引擎 |

**首次安装**时，请先查看 [GitHub Releases](https://github.com/Su457/Su-Downloader/releases) 的版本说明和 APK 附件。最近发布的是旧 Compose 版 [v1.6.0](docs/releases/v1.6.0.md)。当前 [Android 构建配置](android/app/build.gradle.kts) 与 [Flutter 包配置](flutter_ui/pubspec.yaml) 为 **2.0.0（版本码 14，尚未发布）**。下文介绍当前源码的功能，版本差异见 [Android 变更记录](android/CHANGELOG.md)。

**已有安装时，先核对包名。**

- **Flutter 预览版**（`com.su.downloader.preview`）沿用原包名。请用签名相同、版本兼容的 Flutter 安装包覆盖安装，保留原应用和数据。
- **旧 Compose 版**（`com.su.downloader`）可与 Flutter 版同时安装。若原应用支持导出备份，可在原应用导出设置和历史，再到 Flutter 版「设置 → 隐私与备份」恢复。请在新版重新登录、重新添加未完成的任务。备份不包含媒体文件。卸载前请先移出应用专属目录里的重要文件。

更多安装与迁移说明见 [Android 指南](android/README.md)。旧版资料另见 [v1.5.0 发布说明](docs/releases/v1.5.0.md)。

## Android 核心特性

在其他应用里分享链接到 **Su Downloader**，或在「下载 → 新建下载」粘贴分享文本。首次使用可先预览媒体，确认画质和保存位置后再下载。

| 功能 | 使用方式 |
| --- | --- |
| 系统分享三模式 | 默认打开快捷确认面板，也可选自动解析预览，或让单条链接极速后台直下。 |
| 公共相册与实况 | Android 10 起通过 `MediaStore` 写入公共媒体库，无需存储权限。vivo/iQOO 实况按同名 JPG 和 MP4 配对，也可通过系统文件选择器自选目录。 |
| 精准删除 | 清除历史保留文件。选择同时删除文件时，先预览清单，再仅删除已确认的任务产物。 |
| 凭据与备份 | Cookie 由 Android Keystore 管理密钥，使用 AES-256-GCM 静态加密。可手动导出和恢复脱敏设置与历史。 |
| 图集挑选与重试 | 在三列缩略图网格勾选抖音、小红书或 X 集合中的项目。部分失败时可只重试失败项，保留已完成文件。 |
| 批量下载 | 一次最多处理 20 条去重链接，串行解析并入队。需要逐个下载时，把「下载偏好 → 同时下载数量」设为 1。 |
| 重复与画质升级检测 | 对照活动队列和历史提示重复作品，可查看已有文件、继续下载或选择更高画质。 |
| 应用自更新 | 下载后与安装前两次核对包名和签名证书。发布方提供 SHA-256 时比对下载摘要，安装前再次计算以检测文件改动。 |
| 网络与后台 | 支持仅 Wi-Fi 下载、移动网络大文件提醒和断网恢复后自动继续。后台受限时提供恢复通知与厂商设置指引。 |
| 语言与图标 | 支持中文和英文，提供自适应图标与单色图标，主题着色取决于系统和桌面支持。 |

更多格式、登录和存储选项见 [Android 下载指南](android/README.md#各类媒体的处理方式)。

## Android 权限与隐私说明

已移除 `MANAGE_EXTERNAL_STORAGE`（所有文件访问权限）。以下用途对应[应用权限清单](android/app/src/main/AndroidManifest.xml)。

| 权限 | 用途与触发条件 |
| --- | --- |
| `INTERNET` | 访问媒体站点、加载封面、网页登录、下载文件及检查更新。 |
| `ACCESS_NETWORK_STATE` | 判断联网状态和网络类型，执行仅 Wi-Fi 策略与断网恢复。 |
| `POST_NOTIFICATIONS` | Android 13 起按需授权，用于显示进度、结果和恢复提示。 |
| `FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_DATA_SYNC` | 通过数据同步前台服务维持后台解析和下载。 |
| `WAKE_LOCK` | 允许任务执行期间保持 CPU 运行。 |
| `REQUEST_INSTALL_PACKAGES` | 用户选择安装应用更新时调用系统安装器，授权与安装由用户确认。 |
| `WRITE_EXTERNAL_STORAGE` | 仅 Android 9 及以下（API ≤ 28）写入公共目录时按需申请。 |

### APK SHA-256 校验方法

在下载目录运行对应命令，把 `app.apk` 换成实际文件名。将输出的 64 位十六进制摘要与可信发布页上**同一附件**的 SHA-256 逐位比对。若不一致，请勿安装。缺少可信参考值时，仅计算摘要无法确认来源。

| 环境 | 命令 |
| --- | --- |
| Windows PowerShell | `Get-FileHash -Algorithm SHA256 .\app.apk` |
| Linux 或已安装 GNU coreutils 的 macOS | `sha256sum app.apk` |
| macOS 自带工具 | `shasum -a 256 app.apk` |

## 常见问题（FAQ）

**相册里找不到文件，或实况变成了静态图片？** 先从完成卡片打开目录。应用专属目录的文件可点「存入相册」。vivo/iQOO 实况通常保存在 `DCIM/Su Downloader`，移动时请一起保留同目录、同名的 JPG 与 MP4。其他设备尝试生成单文件 Motion Photo，识别效果取决于相册版本。

**锁屏后下载中断怎么办？** 打开「设置 → 通知与后台 → 后台运行设置」，按厂商提示检查后台运行、电池优化和通知权限。系统仍可能限制前台服务时长，收到恢复通知后可点按继续。

**为什么有两个同名应用，如何迁移？** `com.su.downloader.preview` 与旧版 `com.su.downloader` 可共存。若来源版本支持备份，在「设置 → 隐私与备份（旧版为隐私与安全）」导出设置与历史，再在目标版本从备份恢复。历史按任务 ID 合并。请另行保留媒体、重新登录和授权自选目录。确认迁移完成前请保留原应用及数据。

**设置了代理，为什么部分站点仍直连？如何反馈？** 命中直连规则的哔哩哔哩、抖音、小红书等站点和 CDN 默认直连，其他请求按代理配置分流。反馈时请用「设置 → 关于与反馈 → 复制脱敏诊断信息」，检查后再粘贴。请勿公开 Cookie、令牌、代理凭据、私人链接或备份文件。备份仍可能包含历史标题和本机路径。

## 快速开始

下面两组 PowerShell 命令均从仓库根目录开始。

### 在 Android 上完成第一次下载

1. 从其他应用分享链接到 Su Downloader，或在下载页点「新建下载」并粘贴分享文本。
2. 查看解析结果，选择画质和保存位置。首次使用自定义目录时，按系统提示授权。
3. 下载完成后可直接打开文件。遇到等待网络、登录或保存问题，可从「设置 → 使用帮助」进入对应设置。

### 构建 Android 客户端

首次构建先按 [Android 指南](android/README.md) 准备 JDK、Android SDK 和 Gradle，再按 [Flutter 指南](flutter_ui/README.md) 准备锁定版本的 SDK。这些便携工具不随仓库分发。

```powershell
.\android\build.bat assembleDebug
```

准备好原有签名材料并按 [Android 指南](android/README.md#签名和交付) 配置本地 `android/keystore.properties`（或签名环境变量）后，可运行 `.\android\封装.bat` 生成 `android/dist/SuDownloader-Flutter-v<版本名>.apk`。脚本从实际构建结果读取版本名。Debug 使用独立的 `com.su.downloader.debug`，可与旧 Compose 版和 Flutter Release 并存。

### 从源码运行 Windows 客户端（早期开发）

```powershell
cd windows
python -m venv .venv
.\.venv\Scripts\python.exe -m pip install -r requirements.txt
.\.venv\Scripts\python.exe main.py
```

FFmpeg 和 FFprobe 需要另行准备，抖音网页高清解析还会调用本机浏览器。依赖、认证及排障见 [Windows 指南](windows/README.md)。

## 仓库结构与资料

```text
Su Downloader/
├── android/       Kotlin 宿主、平台桥接、引擎、后台服务与测试
├── flutter_ui/    Flutter 页面、本地组件、界面测试与桥接验证工具
├── windows/       桌面程序、下载核心、数据库、界面与测试
├── experiments/   独立实验和复现工具
└── docs/          架构、优化、技术决策、设计、发布说明和历史归档
```

- [架构说明](docs/架构说明.md) 介绍模块职责、下载与恢复流程、文件操作和凭据边界。界面迁移和升级兼容性见 [Flutter 迁移决策](docs/decisions/android-flutter-migration.md)。
- [优化记录](docs/优化记录.md) 持续记录改进原因、验证依据和待验证事项。[Android 变更记录](android/CHANGELOG.md) 按版本列出变化。
- [历史资料索引](docs/archive/README.md) 收录 [Android 开发记录](docs/archive/Android开发记录.md)、[Windows 开发记录](docs/archive/Windows开发记录.md)、[Flutter 迁移记录](docs/archive/development/android-flutter-migration.md)及专项验证。
- [抖音高清解析实验](experiments/douyin-hd-test/README.md) 可独立复现网页候选选择和无损合并。

## 免责声明 / Disclaimer

1. **工具定位**：本项目（Su Downloader）为开源的本地媒体下载管理工具，仅用于技术学习与个人合法内容管理，不托管、不分发任何第三方媒体资源，与任何内容平台均无隶属或合作关系。
2. **合法使用**：请仅使用本软件下载您本人拥有版权、已获得合法授权或平台明确允许保存的内容。严禁将本软件用于侵犯他人知识产权、绕过数字版权管理（DRM）或付费限制，以及任何违反内容平台服务条款或当地法律法规的用途。
3. **隐私与本地运行**：本软件在用户本地设备运行，账号凭据、Cookie 与下载记录均保存在本机，不会收集或上传至任何服务器；请妥善保管您的登录信息。
4. **责任限制**：本软件按“现状（AS IS）”提供，不附带任何明示或暗示的担保。因使用或滥用本软件所产生的一切后果及法律责任，均由使用者自行承担，开发者不承担任何直接或间接责任。
5. **侵权反馈**：如您认为本项目的相关代码或文档涉及您的合法权益，请通过 GitHub Issues 联系开发者，我们将在核实后及时处理。

> **Disclaimer (English)**
>
> 1. **Purpose**: Su Downloader is an open-source local media download manager intended solely for technical learning and personal, lawful media management. It does not host or distribute any third-party media and is not affiliated with or endorsed by any content platform.
> 2. **Lawful Use**: Only download content for which you own the copyright, hold explicit authorization, or are permitted by the platform to save. Do not use this software to infringe intellectual property rights, circumvent DRM or paywalls, or violate any platform's Terms of Service or applicable laws.
> 3. **Privacy & Local Execution**: This software runs locally on the user's device. Credentials, cookies, and download history remain local and are not collected or uploaded by this project.
> 4. **No Warranty & Liability**: This software is provided "AS IS", without warranty of any kind, express or implied. Users bear sole responsibility for all consequences and legal liabilities arising from their use or misuse of this software.
> 5. **Rights Holders**: If you believe any code or documentation in this repository affects your legal rights, please open a GitHub Issue or contact the maintainer for prompt review.

## 开源许可

本仓库中由 Su Downloader 项目自行编写的代码和文档统一采用 [GNU 通用公共许可证第 3 版](LICENSE)（`GPL-3.0-only`），包括 [Android 宿主](android/LICENSE)、[Flutter 界面](flutter_ui/LICENSE)、[Windows 客户端](windows/LICENSE)、实验代码和项目文档。上文的使用提示不对该许可证授予的权利附加限制。

第三方代码、工具和资源保留各自的版权声明与许可。随仓库维护的 [FlClash 公共组件](flutter_ui/packages/flclash_ui/UPSTREAM.md) 和 [dynamic_color](flutter_ui/packages/dynamic_color/UPSTREAM.md) 分别附有上游许可及修改记录。

[Android 第三方许可与对应源码](android/THIRD_PARTY_LICENSES.md) · [Windows 第三方依赖](windows/README.md#许可与第三方依赖)
