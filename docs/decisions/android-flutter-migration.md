# Android 迁移到 Flutter 的设计决策

## 界面可重建，下载由原生层持有

Flutter 接管页面、主题和交互，复用 FlClash 的公共组件。原有 Kotlin 下载引擎、配置、历史、认证、文件操作和前台服务继续由应用持有。这样可以更换界面，同时保留正在进行的任务和持久化格式。

- `b3bab27` 引入 Flutter 模块和桥接，`7c83afe` 移除旧 Compose 界面。Activity 重新创建后，Flutter 通过完整快照恢复显示，无需从界面重建下载队列。
- 启动时先等待配置和动态取色，超时或失败也会释放首帧。原生窗口读取独立的派生颜色缓存，避免写回用户的主题配置。参见[启动主题验证](../archive/development/android-startup-theme-20261027.md)。
- Flutter 只引入所需的 [FlClash 公共组件](../../flutter_ui/packages/flclash_ui/UPSTREAM.md)和 [dynamic_color 适配](../../flutter_ui/packages/dynamic_color/UPSTREAM.md)。上游代理客户端业务逻辑不属于本应用。

## 正式版为什么保留预览包名

Flutter 预览版与 Compose 版曾可并存。为保留预览用户的配置、历史和待恢复任务，`1ec8d1d` 移除独立的 preview 构建类型后，签名 Release 继续使用 `com.su.downloader.preview` 和原签名。包名中的后缀不代表仍有独立预览构建。

旧 Compose 包使用 `com.su.downloader`，拥有独立沙箱。切换到 Flutter 不会自动迁移旧包数据。卸载、清除数据或更换签名都可能破坏原有升级路径。安装步骤见 [Android 指南](../../android/README.md)。

## 历史证据

完整时间线、构建记录和验证范围见 [Flutter 迁移归档](../archive/development/android-flutter-migration.md)。

迁移前代码基线为 `99fbe8c`，标签为 `backup/android-pre-flutter-20261025-99fbe8c`。当时记录的本地回退包为 `android/dist/SuDownloader-pre-flutter-99fbe8c.apk`，SHA-256 为 `e21ab327f5d1676d7925b9edd62502d000e47744bd570f29ab0a83402061fb8f`。该文件由 Git 忽略，标签无法证明本机仍有对应 APK。

[预览反馈](../archive/development/android-flutter-feedback-20261026.md)记录了交互回归和模拟器验证限制。后续构建与测试证据见 [Android 开发归档](../archive/Android开发记录.md)，现行通道约定见[架构说明](../架构说明.md)。
