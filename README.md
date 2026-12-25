# Su Downloader

Su Downloader 是 Windows 和 Android 上的视频、音频与图集下载管理器。粘贴媒体链接或分享文本，选择画质、格式和保存位置后即可加入队列。两个客户端各自保存设置、凭据、任务和历史，不会自动同步。

## 选择平台

| 入口 | 运行环境与用途 |
| --- | --- |
| [Windows 桌面版](windows/README.md) | Windows 10/11，Python 3.10+ 与 PySide6。使用 yt-dlp、外部 FFmpeg 和 SQLite，支持系统托盘与明暗主题 |
| [Android 版](android/README.md) | Android 7.0（API 24）及以上的 ARM64 手机。Kotlin 宿主内置 yt-dlp 与 FFmpeg，提供后台下载、内置登录和媒体处理 |
| [Flutter 界面](flutter_ui/README.md) | Android 客户端的界面模块，使用 FlClash 公共组件，通过平台通道访问 Kotlin 引擎 |

**Android 升级前请确认应用身份。** Flutter 签名 Release 沿用预览版的 `com.su.downloader.preview`，旧 Compose 版使用 `com.su.downloader`。两者可同名共存，数据独立。要保留原 Flutter 数据，请用签名相同、版本兼容的安装包覆盖安装，勿先卸载或清除数据。

[Android 构建配置](android/app/build.gradle.kts) 和 [Flutter 包配置](flutter_ui/pubspec.yaml) 在代码基线 `37f4a0a` 对应 `1.6.3`（版本码 `12`）。本地配置不能证明已有对应发布包。旧 Compose 版可查阅 [v1.6.0 发布说明](docs/releases/v1.6.0.md)、[GitHub 安装包](https://github.com/Su457/Su-Downloader/releases/tag/v1.6.0) 和 [v1.5.0 发布说明](docs/releases/v1.5.0.md)。

Android 版现已支持系统分享面板直接下载、免全文件访问权限的 `MediaStore` 公共媒体库保存（含 `DCIM` 下 vivo/iQOO 实况双文件同名保护、SAF 自定义目录与旧私有文件一键导出）、按产物清单精准删文件防误删、`noBackup` + Android Keystore `AES-256-GCM` 凭据加密与备份排除，以及下载完成快捷操作/系统分享与失败诊断自愈。X 集合、抖音与小红书多媒体能力见 [Android 下载指南](android/README.md#各类媒体的处理方式)。

## 快速开始

下面两组 PowerShell 命令均从仓库根目录开始。

### 运行 Windows 客户端

```powershell
cd windows
python -m venv .venv
.\.venv\Scripts\python.exe -m pip install -r requirements.txt
.\.venv\Scripts\python.exe main.py
```

FFmpeg 和 FFprobe 需要另行准备，抖音网页高清解析还会调用本机浏览器。依赖、认证及排障见 [Windows 指南](windows/README.md)。

### 构建 Android 客户端

首次构建先按 [Android 指南](android/README.md) 准备 JDK、Android SDK 和 Gradle，再按 [Flutter 指南](flutter_ui/README.md) 准备锁定版本的 SDK。这些便携工具不随仓库分发。

```powershell
.\android\build.bat assembleDebug
```

准备好原有签名材料并按 [Android 指南](android/README.md#签名和交付) 配置本地 `android/keystore.properties`（或签名环境变量）后，可运行 `.\android\封装.bat` 生成 `android/dist/SuDownloader-Flutter-v<版本名>.apk`。脚本从实际构建结果读取版本名。Debug 使用独立的 `com.su.downloader.debug`，可与旧 Compose 版和 Flutter Release 并存。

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

请只下载你有权保存的内容，并遵守内容平台条款、版权规定及所在地法律。
