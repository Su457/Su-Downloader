# Su Downloader

Su Downloader 用于解析媒体链接、管理下载队列和查找下载历史，提供独立的 Windows 与 Android 客户端。两端各自保存设置、凭据、任务和历史，不会自动同步。

## 安装与开发

| 入口 | 适用场景 |
| --- | --- |
| [Windows 桌面版](windows/README.md) | 在 Windows 10/11 上安装 Python 依赖、运行程序、配置 FFmpeg 和浏览器 |
| [Android 版](android/README.md) | 选择安装包、保留已有数据、准备工具链和构建 APK |
| [Flutter 界面](flutter_ui/README.md) | 开发 Android 界面、调试原生桥接、运行界面测试 |

**Android 升级前请确认应用身份。** Flutter 正式包沿用预览版的 `com.su.downloader.preview`，旧 Compose 版使用 `com.su.downloader`。两者可同名共存，数据独立。要保留原 Flutter 数据，请使用同签名的兼容包覆盖安装，勿先卸载或清除数据。

## 技术资料

- [架构说明](docs/架构说明.md) 介绍模块职责、下载与恢复流程、文件操作和凭据边界。
- [优化记录](docs/优化记录.md) 持续记录改进原因、验证依据和待验证事项。
- [Android 变更记录](android/CHANGELOG.md) 按版本列出用户可见变化。[Flutter 迁移决策](docs/decisions/android-flutter-migration.md) 说明应用身份和数据兼容性。
- [历史资料索引](docs/archive/README.md) 收录开发快照、专项验证、早期设计和旧版发布说明。
- [抖音高清解析实验](experiments/douyin-hd-test/README.md) 可独立复现网页候选选择和无损合并。

请只下载你有权保存的内容，并遵守内容平台条款、版权规定及所在地法律。
