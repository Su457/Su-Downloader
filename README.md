# Su Downloader

Su Downloader 是一个同时提供 Windows 桌面版和 Android 版的视频、音频下载管理器。两个客户端位于同一仓库的独立顶层目录，共享产品行为和数据模型约定，但分别使用适合各平台的技术实现。

## 平台

- [`windows/`](windows/)：PySide6 + yt-dlp + SQLite，支持跟随系统/深色/浅色主题，适用于 Windows 10/11。
- [`android/`](android/)：Kotlin + Jetpack Compose + youtubedl-android，适用于 Android 7.0 及以上 ARM 设备。
- [`docs/`](docs/)：设计稿和跨平台文档。

Android 最新正式版本为 `v1.6.0`。当前功能、发布验证与 `v1.0` 至 `v1.6.0` 历史见 [`android/CHANGELOG.md`](android/CHANGELOG.md)。

长期文档：[`Android 开发记录`](docs/Android开发记录.md) · [`Windows 开发记录`](docs/Windows开发记录.md) · [`优化记录`](docs/优化记录.md) · [`架构说明`](docs/架构说明.md)

当前 Android 发布说明：[`v1.6.0`](docs/releases/v1.6.0.md) · [GitHub Release 与 APK](https://github.com/Su457/Su-Downloader/releases/tag/v1.6.0)；上一版：[`v1.5.0`](docs/releases/v1.5.0.md)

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

完整的环境要求、功能和构建说明请查看各平台目录内的 README。

## 仓库结构

```text
Su Downloader/
├── windows/   # Windows 桌面版源码、测试和本地运行数据
├── android/   # Android Gradle 工程、便携工具链和 APK 输出
└── docs/      # 设计稿与项目文档
```

请只下载你有权保存的内容，并遵守内容平台条款、版权规定及所在地法律。
