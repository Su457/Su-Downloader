# ![Su Downloader · Android 视频、音频、图集、GIF 和实况照片下载管理器](docs/social-preview.png)

<p align="center">
  <a href="https://github.com/Su457/Su-Downloader/releases/latest"><img alt="Android 正式版" src="https://img.shields.io/github/v/release/Su457/Su-Downloader?label=Android&amp;color=635BDB"></a>
  <a href="https://github.com/Su457/Su-Downloader/releases/tag/v2.0.0"><img alt="2.0.0 APK 下载量" src="https://img.shields.io/github/downloads/Su457/Su-Downloader/v2.0.0/SuDownloader-v2.0.0.apk?label=APK%20downloads&amp;displayAssetName=false&amp;color=2563EB"></a>
  <a href="https://github.com/Su457/Su-Downloader/actions/workflows/android-ci.yml"><img alt="Android CI" src="https://github.com/Su457/Su-Downloader/actions/workflows/android-ci.yml/badge.svg?branch=main"></a>
  <a href="LICENSE"><img alt="GPL-3.0-only" src="https://img.shields.io/badge/license-GPL--3.0--only-6B55C5"></a>
</p>

<p align="center">
  <strong><a href="https://github.com/Su457/Su-Downloader/releases/download/v2.0.0/SuDownloader-v2.0.0.apk">下载 Android 2.0.0 APK</a></strong> · <a href="#首次安装下载演示">19 秒演示</a> · <a href="android/README.md#第一次下载">图文教程</a><br>
  <sub>Android 7.0+ · ARM64 · 约 61 MiB · <a href="https://github.com/Su457/Su-Downloader/releases/download/v2.0.0/SHA256SUMS.txt">校验文件</a> · <a href="docs/releases/v2.0.0.md">更新说明</a></sub>
</p>

<p align="center">
  把链接分享给 <strong>Su Downloader</strong>，就能下载视频、提取音频，或从图集中挑选图片、GIF 动图和实况照片（Live Photo）。支持批量下载和后台任务。
</p>

<p align="center">
  <a href="#30-秒快速上手">快速上手</a> · <a href="#android-核心特性">核心特性</a> · <a href="#android-权限与隐私说明">权限说明</a> · <a href="#常见问题faq">常见问题</a> · <a href="https://github.com/Su457/Su-Downloader/issues/new/choose">反馈</a>
</p>

## 首次安装下载演示

<p align="center">
  <a href="docs/screenshots/first-download.gif"><picture>
    <source media="(max-width: 767px) and (prefers-reduced-motion: reduce)" width="213" srcset="docs/screenshots/preview.png">
    <source media="(prefers-reduced-motion: reduce)" width="185" srcset="docs/screenshots/preview.png">
    <source media="(max-width: 767px)" width="198" srcset="docs/screenshots/first-download.gif">
    <img src="docs/screenshots/first-download.gif" width="172" alt="播放首次下载演示，从粘贴链接到选择 1080p 和打开文件">
  </picture></a>
  &nbsp;
  <a href="docs/screenshots/live.png"><picture>
    <source media="(max-width: 767px)" width="213" srcset="docs/screenshots/live.png">
    <img src="docs/screenshots/live.png" width="185" alt="小红书实况图集，勾选两张实况照片，取消中间的静态图片">
  </picture></a>
  &nbsp;
  <a href="docs/screenshots/gif.png"><picture>
    <source media="(max-width: 767px)" width="213" srcset="docs/screenshots/gif.png">
    <img src="docs/screenshots/gif.png" width="185" alt="X 混排帖子，使用仅 GIF 筛选出两张动图">
  </picture></a>
</p>

<p align="center"><sub>依次为：首次下载动图 · 实况图集挑选 · X 仅存 GIF（示例数据，点击查看大图）</sub></p>

## 30 秒快速上手

首次安装只需下载上方 APK，[核对 SHA-256](#apk-sha-256-校验方法) 后直接安装即可。已有测试版请先看[升级与数据迁移](docs/decisions/android-flutter-migration.md)。

1. **复制链接**　在你有权保存的作品页面点「分享 → 复制链接」，整段分享文字也能直接用。
2. **新建下载**　打开 Su Downloader，点「新建下载 → 粘贴 → 解析并选择」。
3. **选择画质**　上拉面板顶部的短横条，按需调整清晰度和格式（默认「自动最佳」），点「开始下载」。
4. **打开文件**　回到下载页查看进度。完成后点「打开文件」（日常任务可点「播放」或「打开目录」），默认保存的视频也能在系统相册找到。

**从其他应用直接分享**：在作品的「分享 → 更多 / 系统分享」里选择 Su Downloader，点「下载并返回」按默认偏好后台直下，或点「先预览，选择下载内容」自行挑图、选画质。

下载过的作品可在「历史」按类型筛选，下载偏好、保存位置与通知可在「设置」中搜索；随时可在「设置 → 使用帮助 → 快速入门」重看步骤。

<details>
<summary>查看系统分享与深色模式界面</summary>

<p align="center">
  <a href="docs/screenshots/share.png"><picture>
    <source media="(max-width: 767px)" width="213" srcset="docs/screenshots/share.png">
    <img src="docs/screenshots/share.png" width="185" alt="从其他应用分享后，选择直接下载或先预览">
  </picture></a>
  &nbsp;
  <a href="docs/screenshots/history.png"><picture>
    <source media="(max-width: 767px)" width="213" srcset="docs/screenshots/history.png">
    <img src="docs/screenshots/history.png" width="185" alt="深色模式下按媒体类型查看历史记录">
  </picture></a>
  &nbsp;
  <a href="docs/screenshots/settings.png"><picture>
    <source media="(max-width: 767px)" width="213" srcset="docs/screenshots/settings.png">
    <img src="docs/screenshots/settings.png" width="185" alt="深色模式下浏览设置分类与搜索入口">
  </picture></a>
</p>
<p align="center"><sub>依次为：系统分享快捷面板 · 历史记录（深色） · 设置页（深色）</sub></p>

</details>

[Android 使用指南](android/README.md) · [隐私说明](PRIVACY.md) · [私密安全报告](SECURITY.md)

[Windows 客户端](windows/README.md)处于早期开发阶段，可从源码运行。两端独立保存设置、登录凭据、任务和历史。

## Android 核心特性

| 功能 | 使用方式 |
| --- | --- |
| 系统分享三模式 | 默认弹出快捷确认面板；也可设为自动解析预览，或单条链接极速后台直下。 |
| GIF 动图 | X 混排帖子可选「仅 GIF」。原生 GIF 直接保存，MP4 循环动图可按目标大小转为 GIF。 |
| 实况照片（Live Photo） | 抖音、小红书的实况图集可用「智能下载」。vivo/iQOO 保存同名 JPG 和 MP4，其他设备尝试生成单文件 Motion Photo，识别效果取决于系统与相册版本。 |
| 保存位置 | 可选公共媒体库、应用专属目录或自定义目录。Android 10 起保存到公共媒体库无需申请存储权限。 |
| 精准删除 | 仅清除历史会保留文件；选择同时删除文件时，会先列出产物清单，确认后再精准清理。 |
| 凭据与备份 | Cookie 由 Android Keystore 管理密钥，使用 AES-256-GCM 静态加密。可手动导出和恢复脱敏设置与历史。 |
| 图集挑选与重试 | 在三列缩略图网格勾选抖音、小红书或 X 集合中的项目。部分失败时可只重试失败项，保留已完成文件。 |
| 批量下载 | 一次最多处理 20 条去重链接，依次解析入队。需要逐个下载时，把「下载偏好 → 同时下载数量」设为 1。 |
| 重复与画质升级检测 | 对照活动队列和历史提示重复作品，可查看已有文件、继续下载或选择更高画质。 |
| 应用自更新 | 下载完成与调起安装前两次核对包名和签名证书；发布方提供 SHA-256 时会比对摘要，并在安装前重新计算以防文件被改动。 |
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

在下载目录运行对应命令，将结果与[官方发布页](https://github.com/Su457/Su-Downloader/releases/tag/v2.0.0)或同一版本的 `SHA256SUMS.txt` 逐位比对。若不一致，请勿安装。

| 环境 | 命令 |
| --- | --- |
| Windows PowerShell | `Get-FileHash -Algorithm SHA256 .\SuDownloader-v2.0.0.apk` |
| Linux 或已安装 GNU coreutils 的 macOS | `sha256sum -c SHA256SUMS.txt`（需同时下载校验文件） |
| macOS 自带工具 | `shasum -a 256 SuDownloader-v2.0.0.apk` |

## 常见问题（FAQ）

**相册里找不到文件，或实况变成了静态图？** 先在已完成任务上点「打开目录」确认位置；保存在应用专属目录的文件可点「存入相册」。vivo/iQOO 实况默认保存在 `DCIM/Su Downloader`，移动时请一并保留同目录、同名的 JPG 与 MP4；其他设备会尝试合成单文件 Motion Photo，能否识别取决于系统相册版本。

**锁屏后下载中断怎么办？** 打开「设置 → 通知与后台 → 后台运行设置」，按厂商提示检查后台运行、电池优化和通知权限。系统仍可能限制前台服务时长，收到恢复通知后点通知即可继续。

**其他版本如何迁移？** 若旧版或预览版支持备份，可先导出设置与历史，再在新版「设置 → 隐私与备份」中恢复。恢复会覆盖同名设置并去重合并历史；登录凭据、媒体文件和未完成任务需另行处理。

**开启代理后，为什么部分站点仍直连？** 哔哩哔哩、抖音、小红书等命中内置直连规则的站点及 CDN 默认直连，其余请求按代理配置分流。

**遇到问题如何安全反馈？** 请通过「设置 → 关于与反馈 → 复制脱敏诊断信息」获取环境摘要，检查无误后再粘贴到 Issue。请勿公开 Cookie、令牌、代理密码、私人链接或备份文件（备份中仍可能包含历史标题与本机路径）。

## 从源码构建与运行

下面两组 PowerShell 命令均从仓库根目录开始。

### 构建 Android 客户端

首次构建先按 [Android 指南](android/README.md) 准备 JDK、Android SDK 和 Gradle，再按 [Flutter 指南](flutter_ui/README.md) 准备锁定版本的 SDK。这些便携工具不随仓库分发。

```powershell
.\android\build.bat assembleDebug
```

准备好原有签名材料并按 [Android 指南](android/README.md#签名和交付) 配置本地 `android/keystore.properties`（或签名环境变量）后，可运行 `.\android\封装.bat` 生成 `android/dist/SuDownloader-Flutter-v<版本名>.apk`。脚本从实际构建结果读取版本名。Debug 使用独立的 `com.su.downloader.debug`，可与正式版和早期预览版并存。

### 从源码运行 Windows 客户端（早期开发）

```powershell
cd windows
python -m venv .venv
.\.venv\Scripts\python.exe -m pip install -r requirements.txt
.\.venv\Scripts\python.exe main.py
```

FFmpeg 和 FFprobe 需要另行准备，抖音网页高清解析还会调用本机浏览器。依赖、认证及排障见 [Windows 指南](windows/README.md)。

## 仓库结构与资料

[参与开发](CONTRIBUTING.md) · [版本索引](CHANGELOG.md) · [安全反馈](SECURITY.md) · [Flutter 界面](flutter_ui/README.md)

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
3. **隐私与本地运行**：设置、凭据和历史保存在设备上。解析和下载会访问目标站点，登录后可能携带该站点的 Cookie。部分请求使用第三方服务。详见[隐私说明](PRIVACY.md)。
4. **责任限制**：本软件按“现状（AS IS）”提供，不附带任何明示或暗示的担保。因使用或滥用本软件所产生的一切后果及法律责任，均由使用者自行承担，开发者不承担任何直接或间接责任。
5. **侵权反馈**：如您认为本项目的相关代码或文档涉及您的合法权益，请通过 GitHub Issues 联系开发者，我们将在核实后及时处理。

> **Disclaimer (English)**
>
> 1. **Purpose**: Su Downloader is an open-source local media download manager intended solely for technical learning and personal, lawful media management. It does not host or distribute any third-party media and is not affiliated with or endorsed by any content platform.
> 2. **Lawful Use**: Only download content for which you own the copyright, hold explicit authorization, or are permitted by the platform to save. Do not use this software to infringe intellectual property rights, circumvent DRM or paywalls, or violate any platform's Terms of Service or applicable laws.
> 3. **Privacy**: Settings, credentials and history are stored locally. Requests to media sites may include their cookies. Some features contact third-party services. See the [privacy notice](PRIVACY.md).
> 4. **No Warranty & Liability**: This software is provided "AS IS", without warranty of any kind, express or implied. Users bear sole responsibility for all consequences and legal liabilities arising from their use or misuse of this software.
> 5. **Rights Holders**: If you believe any code or documentation in this repository affects your legal rights, please open a GitHub Issue or contact the maintainer for prompt review.

## 开源许可

本仓库中由 Su Downloader 项目自行编写的代码和文档统一采用 [GNU 通用公共许可证第 3 版](LICENSE)（`GPL-3.0-only`），包括 [Android 宿主](android/LICENSE)、[Flutter 界面](flutter_ui/LICENSE)、[Windows 客户端](windows/LICENSE)、实验代码和项目文档。上文的使用提示不对该许可证授予的权利附加限制。

第三方代码、工具和资源保留各自的版权声明与许可。随仓库维护的 [FlClash 公共组件](flutter_ui/packages/flclash_ui/UPSTREAM.md) 和 [dynamic_color](flutter_ui/packages/dynamic_color/UPSTREAM.md) 分别附有上游许可及修改记录。

[Android 第三方许可与对应源码](android/THIRD_PARTY_LICENSES.md) · [Windows 第三方依赖](windows/README.md#许可与第三方依赖)
