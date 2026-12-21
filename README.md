# Su Downloader

Su Downloader 是一个同时提供 Windows 桌面版和 Android 版的视频、音频下载管理器。两个客户端位于同一仓库的独立顶层目录，共享产品行为和数据模型约定，但分别使用适合各平台的技术实现。

## 平台

- [`windows/`](windows/)：PySide6 + yt-dlp + SQLite，支持跟随系统/深色/浅色主题与 Windows 11 原生玻璃材质，适用于 Windows 10/11。
- [`android/`](android/)：Kotlin 原生下载引擎 + youtubedl-android，适用于 Android 7.0 及以上 ARM64 设备。
- [`flutter_ui/`](flutter_ui/)：Flutter Android 界面，使用 FlClash 公共组件，通过原生桥接操作下载、历史、外观与设置。
- [`docs/`](docs/)：设计稿和跨平台文档。

截至 2026-12-22，Android 本地 Flutter 正式构建配置为 `1.6.3` / `versionCode = 12`（沿用原预览包 `com.su.downloader.preview`）；旧 Compose 的 GitHub `v1.6.0` 发布使用 `com.su.downloader`，两者应用数据独立。当前开发变化及历史正式发布验证见 [`android/CHANGELOG.md`](android/CHANGELOG.md)。

长期文档：[`Android 开发记录`](docs/Android开发记录.md) · [`Windows 开发记录`](docs/Windows开发记录.md) · [`优化记录`](docs/优化记录.md) · [`架构说明`](docs/架构说明.md)

历史 Compose 发布说明：[`v1.6.0`](docs/releases/v1.6.0.md) · [GitHub Release 与 APK](https://github.com/Su457/Su-Downloader/releases/tag/v1.6.0)；上一版：[`v1.5.0`](docs/releases/v1.5.0.md)

## 快速开始

Windows：

```powershell
cd windows
python -m venv .venv
.venv\Scripts\Activate.ps1
python -m pip install -r requirements.txt
python main.py
```

Android：

```bat
cd android
build.bat assembleDebug
```

Android 签名 Flutter 正式包可运行 `android/封装.bat`，输出 `android/dist/SuDownloader-Flutter-v<版本名>.apk`。完整的环境要求、安装升级及构建说明见各平台 README 和 [Flutter 迁移记录](docs/development/android-flutter-migration.md)。

## 仓库结构

```text
Su Downloader/
├── windows/   # Windows 桌面版源码、测试和本地运行数据
├── android/     # Kotlin 下载引擎、Flutter 宿主、便携工具链和 APK 输出
├── flutter_ui/  # Flutter 界面、本地组件和测试
├── experiments/ # 独立实验
└── docs/      # 设计稿与项目文档
```

请只下载你有权保存的内容，并遵守内容平台条款、版权规定及所在地法律。
