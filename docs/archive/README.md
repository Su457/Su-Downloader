# 历史资料索引

这里保存特定时间点的实现、构建产物和验证证据。文中的“当前”“最新”、操作命令和未完成事项均以各自记录日期为准。查现行行为请看[架构说明](../架构说明.md)，查持续改进与待验证事项请看[优化记录](../优化记录.md)。

## 开发与验证快照

| 记录 | 适合查阅的内容 |
| --- | --- |
| [Android 开发记录](Android开发记录.md) | Kotlin 引擎、Compose 到 Flutter 的演进、媒体兼容、历史 APK 校验和离线验证 |
| [Windows 开发记录](Windows开发记录.md) | 线程与队列、抖音解析、主题适配及历史验证范围。客户端源码与测试已归档至 [`windows-legacy`](https://github.com/Su457/Su-Downloader/tree/windows-legacy/windows) |
| [Android Flutter 迁移记录](development/android-flutter-migration.md) | 迁移基线、逐次提交、回退包、构建验证和未覆盖的设备场景 |
| [2026-10-26 预览版反馈](development/android-flutter-feedback-20261026.md) | 交互变更、回退基线和未完成的模拟器删除验证 |
| [2026-10-27 启动主题](development/android-startup-theme-20261027.md) | 首帧闪变成因、缓存方案、模拟渲染与真机验证的区别 |
| [2026-12-25 抖音回退水印与模拟器排障](development/android-douyin-watermark-fallback-20261225.md) | HTTP/WebView 地址处理差异、统一修复、解析设置入口迁移、96 项相关测试与模拟器硬件渲染记录 |

两份预览期报告中的 `assemblePreview` 只适用于当时的构建。当前构建见 [Android 指南](../../android/README.md)，应用身份的由来见 [Flutter 迁移决策](../decisions/android-flutter-migration.md)。

## 旧版发布与设计

- [Compose v1.5.0](../releases/v1.5.0.md) 和 [Compose v1.6.0](../releases/v1.6.0.md) 保留各自版本的发布信息、验证和安装说明。
- [早期 Android 概念稿](../design/android-ui-mockup.html) 用于回溯视觉方案。稿中的公共存储、文件选择和主题方案与现行实现有差异。
