# 安卓启动主题衔接修复（2026-10-27）

## 问题与修改

原生启动背景固定为旧版深蓝色。Flutter 在配置尚未到达时，先显示默认深色蓝紫主题；读取配置或系统动态取色后触发主题淡入，造成首页启动颜色与已选主题不一致。

- 在根界面初始化时暂缓发送首帧，接收原生设置并完成系统取色后再创建首页；首次主题不再触发默认颜色到已选颜色的交接。
- 动态取色沿用原有 DynamicColorBuilder 的核心色板、强调色回退和色种转换。取色最长等待 2 秒，原生初始化最长等待 5 秒；失败释放启动画面并显示现有重试入口，不会永久停留。
- 正常使用期间的 ThemeCrossFade、主导航和主题设置保持原有行为。
- 将 Flutter 实际计算的浅色、深色页面背景与主题模式同步到独立 SharedPreferences 派生缓存。Activity 创建和配置变化时使用缓存设置窗口背景与系统栏图标明暗；不修改 DataStore 配置、队列或历史格式。
- 移除固定深蓝色资源，提供浅色和夜间中性背景。Android 12+ 同步应用级明暗模式；切回跟随系统会清除强制明暗覆盖。

首帧处理依据 [Flutter deferFirstFrame / allowFirstFrame](https://api.flutter.dev/flutter/rendering/RendererBinding/deferFirstFrame.html)。系统启动页明暗模式依据 [Android 深色主题指南](https://developer.android.com/develop/ui/views/theming/darktheme)；AUTO 对应用级明暗覆盖的含义经 [Android 16 UiModeManagerService 源码](https://raw.githubusercontent.com/aosp-mirror/platform_frameworks_base/android16-release/services/core/java/com/android/server/UiModeManagerService.java)核对。

## 验证与边界

- Dart 分析：无问题。
- Flutter：31 项测试全部通过，其中新增 8 项覆盖首个可见主题、缓存颜色、纯黑、动态取色、系统明暗变化、初始化失败、取色超时及初始化中退出。
- Kotlin：13 个测试类、91 项测试，零失败、零错误。
- testDebugUnitTest + assemblePreview 构建成功，预览版 vital lint 通过。现有 Gradle / Kotlin 插件弃用提示保持原样。
- 首帧截图：浅色、深色、纯黑共 3 项渲染验证通过，已逐张查看。截图在被 Git 忽略的 android/dist/startup-theme-fix-20261027/，属于 Flutter 模拟渲染，不是真机录屏。
- 当前没有连接安卓设备，未执行真机冷启动、热启动与各厂商系统启动动画验收。
- Android 12+ 在应用代码运行前绘制的系统图标页使用日/夜资源；任意自定义颜色的精确缓存用于 Activity 过渡窗口与 Flutter 首页。系统图标页不声称与所有自定义色逐像素一致。

## Git 与安装包

- 本次修改前，原有抖音解析改动单独保存为 `5c163d9`。
- 修复前标签：`backup/android-pre-startup-theme-20261027`。
- 修复预览标签：`preview/android-flutter-startup-theme-20261027`。
- APK：`android/dist/SuDownloader-Flutter-Preview-1.6.0-20261027-startup-theme.apk`，63,577,454 字节，ARM64。
- 包名：`com.su.downloader.preview`；版本 1.6.0 / 9；可覆盖已安装的 Flutter 预览版，与旧正式版共存。
- 签名证书 SHA256：`6a413c7603a00999ccf059d0ccb2de0a910d12aaf0a5b5ebe44cb67c0afe22a5`。
- APK SHA256：`395877cd3c5049b19411f438cb1ab538787375b62778f61190eb13ac16c9c01e`。
- APK、截图、构建日志和临时诊断脚本均留在忽略目录；不提交私人附件。
