# Android 迁移到 Flutter 的设计决策

## 界面可重建，下载由原生层持有

Flutter 接管页面、主题和交互，复用 FlClash 的公共组件。原有 Kotlin 下载引擎、配置、历史、认证、文件操作和前台服务继续由应用持有。这样可以更换界面，同时保留正在进行的任务和持久化格式。

- `b3bab27` 引入 Flutter 模块和桥接，`7c83afe` 移除旧 Compose 界面。Activity 重新创建后，Flutter 通过完整快照恢复显示，无需从界面重建下载队列。
- 启动时先等待配置和动态取色，超时或失败也会释放首帧。原生窗口读取独立的派生颜色缓存，避免写回用户的主题配置。参见[启动主题验证](../archive/development/android-startup-theme-20261027.md)。
- Flutter 只引入所需的 [FlClash 公共组件](../../flutter_ui/packages/flclash_ui/UPSTREAM.md)和 [dynamic_color 适配](../../flutter_ui/packages/dynamic_color/UPSTREAM.md)。上游代理客户端业务逻辑不属于本应用。

## 2.0.0 正式应用 ID 与数据迁移

2.0.0 正式构建恢复 `com.su.downloader`，沿用原签名，便于后续版本持续升级。历史提交 `1ec8d1d` 曾让 Release 使用 `com.su.downloader.preview`。判断安装方式请以应用 ID 为准，早期同名 2.0.0 测试包也可能使用预览 ID。

- **Compose 1.6.0** 使用 `com.su.downloader`，版本码为 9。升级到签名一致的 2.0.0（版本码 14）时不要先卸载。旧版缺少新版备份入口，建议先完成队列任务并另存重要媒体。升级后核对设置、历史及保存目录。历史数据库从 v1 升至 v2，避免直接降级。
- **Flutter 预览版** 使用 `com.su.downloader.preview`，能与正式版并存。请手动安装正式版，应用内更新会拦截不同包名。先在支持备份的预览版中导出设置与历史，再到正式版「设置 → 隐私与备份」恢复。导入会覆盖对应设置并合并历史。凭据、目录授权、媒体及未完成任务需另行处理。核对无误前保留预览版。
- **Debug** 继续使用 `com.su.downloader.debug`，数据独立。详见 [Android 指南](../../android/README.md)。

## 历史证据

完整时间线、构建记录和验证范围见 [Flutter 迁移归档](../archive/development/android-flutter-migration.md)。

迁移前代码基线为 `99fbe8c`，标签为 `backup/android-pre-flutter-20261025-99fbe8c`。当时记录的本地回退包为 `android/dist/SuDownloader-pre-flutter-99fbe8c.apk`，SHA-256 为 `e21ab327f5d1676d7925b9edd62502d000e47744bd570f29ab0a83402061fb8f`。该文件由 Git 忽略，标签无法证明本机仍有对应 APK。

[预览反馈](../archive/development/android-flutter-feedback-20261026.md)记录了交互回归和模拟器验证限制。后续构建与测试证据见 [Android 开发归档](../archive/Android开发记录.md)，现行通道约定见[架构说明](../架构说明.md)。
