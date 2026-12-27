# Android 开发记录（归档）

> 本文保留截至 2026-12-27 的开发和验证快照。现行说明见 [Android 指南](../../android/README.md)和[架构说明](../架构说明.md)。

## Android 1.7.0 本地验证

2026-12-27（Asia/Shanghai）。本轮从 `250ae03` 开始，分支为 `codex/android-flutter-ui`，功能与版本配置核对至 `67a3e2a`。下方 2026-12-25 的基线及历史测试结果保留原日期和适用范围。

| 提交 | 改动与兼容性 |
| --- | --- |
| `428c158` | 调整设置分区、搜索定位、站点登录与凭证清理、存储及诊断入口。关于页去除重复引擎入口。Flutter 和 Kotlin 按音频或视频选择兼容格式，旧 MP3 配置按音频读取。 |
| `c28967f` | 按连接类型限制 Wi-Fi，单独判断计费网络。关闭进度详情时隐藏文件名、进度和速度。系统暂停时写入可选字段 `paused_by_system`，旧快照缺失时按普通暂停处理，继续和重试清除标记。 |
| `c749af8` | 首页欢迎卡片取代三步引导，新增 15 个双语帮助主题、按需通知授权和首次完成提示。队列接收任务后记录首次入队，标记写入失败不会撤销任务。引导状态不进入备份。备份头新增可选的 `reselectFolder` 布尔值，保留原有版本号，不转移目录授权。 |
| `67a3e2a` | Android 与 Flutter 版本同步到 `1.7.0+13`，更新关于页兜底版本。备份版本测试改为校验 `BuildConfig.VERSION_NAME`，保留旧版本升级与迁移测试样例。 |

### 本轮验证结果

| 执行位置与命令 | 结果 |
| --- | --- |
| 仓库根目录 `android\build.bat testDebugUnitTest assembleDebug` | 31 个测试套件、242 项测试通过，失败、错误、跳过均为 0。Debug APK 构建成功，构建元数据为 `com.su.downloader.debug`、`1.7.0`、版本码 13。 |
| `flutter_ui` 中运行 `flutter test --no-pub -r expanded` | 111 项测试全部通过。 |
| `flutter_ui` 中运行 `flutter analyze --no-pub lib test` | 未发现问题。 |
| 仓库根目录 `android\build.bat :app:lintDebug` | 通过，0 个错误、49 条警告，其中 26 条为 UseKtx 建议，10 条与 WebView 渲染进程退出处理有关。 |

为检查分批提交之间的依赖，分别从前三批的暂存区导出 Flutter 工程，在独立临时目录离线解析依赖后运行测试。三次分别通过 99、100、111 项。第二批最初的系统暂停测试使用新安装状态，旧引导挡住了任务卡片。将测试前置状态改为已完成引导后通过，应用逻辑未为该测试做特殊处理。

**验证边界**　本轮未执行签名 Release 构建、覆盖安装或真机下载。通知授权、跨应用分享、旧版数据迁移、目录授权、实际网络切换、系统后台时限与重启恢复仍需设备联调。本次版本变更仅在本地提交，未创建发布标签或上传安装包。

## 记录基线

- 2026-12-25 更新。已提交实现核对至代码提交 `b332a09` 与开源基建提交 `4b83b9b`（当前分支 `codex/android-flutter-ui`）。
- 可追溯的 GitHub 发布仍为旧 Compose `v1.6.0`（2026-08-30，`versionCode = 9`，`com.su.downloader`）。12 月 20 日起，本地 Flutter 签名正式包沿用原预览版 `com.su.downloader.preview`（Debug 自 `37f4a0a` 起隔离为 `com.su.downloader.debug`）；当前仓库版本配置为 `1.6.3` / `12`，数据与旧 Compose 包独立。
- `v1.6.0` 完成三页 Pager、滚动状态保留、历史记录交互重做、GIF 目标体积压缩、实况合成阶段进度及 API 24 兼容修复；发布提交为 `c2e7cab2bad049cfc823459ed2954ca028036df0`。
- 同次仓库更新另含 Windows 独立主题系统；该部分不进入 Android APK，也不改变 Android/Windows 运行时代码隔离边界，详见《Windows 开发记录》与《架构说明》。
- `v1.5.0` 的小红书集合媒体、统一代理分流、WebView/Coil/更新器代理覆盖和 vivo/iQOO 实况兼容仍为当前架构基础，发布提交为 `915e8ffb1a2d81a7db591174938d9b4c99af6c26`。
- Git 历史、现有源码、Gradle 配置、Manifest、构建脚本和现存 APK 是本文的主要证据。
- ARM64 单架构与 R8 代码/资源压缩随 `v1.2.0` 纳入发布，并通过完整 Release 构建验证。

## 项目技术栈

| 项目 | 当前实现 |
| --- | --- |
| 开发语言 | Kotlin（原生）、Dart（Flutter） |
| UI | Flutter `3.47.6` / Dart `3.13.5`，FlClash `v0.9.2` 公共组件（GPL-3.0，含主题、导航、分段控件与液态玻璃着色器）及 `dynamic_color` `2.1.0` |
| Android 配置 | `compileSdk = 36`、`targetSdk = 36`、`minSdk = 24` |
| JVM | Java/JVM 17 目标 |
| 状态与异步 | Kotlin Coroutines、Flow |
| 本地配置 | AndroidX DataStore Preferences |
| 历史记录 | Android SQLite |
| 图片加载 | 原生 Coil `2.7.0`，经 `FlutterBridge` 提供缩略图 |
| WebView 网络控制 | AndroidX WebKit `1.17.0` |
| Motion Photo | AndroidX Media3 Muxer `1.9.3` |
| 下载引擎 | youtubedl-android `0.18.1`，内部调用 yt-dlp |
| 媒体处理 | youtubedl-android FFmpeg `0.18.1` |
| Python 运行环境 | 随 youtubedl-android 原生负载内嵌，不要求手机另装 Python |
| JS 运行时 | Android README 记录为随包内置 QuickJS，用于 yt-dlp/YouTube JS 挑战 |
| ABI | Release 仅保留 `arm64-v8a`；Debug 额外支持 `x86_64` 模拟器 |

Gradle 插件为 Android Application `9.3.0`、Kotlin Android `2.4.10`；Android 模块通过 `flutter_ui/.android/include_flutter.groovy` 引入 Flutter 模块，依赖 `project(":flutter")`。

## 目录与模块

```text
android/
├── app/
│   ├── build.gradle.kts                 # Android 模块、依赖、ABI、签名与 release 配置
│   └── src/main/
│       ├── AndroidManifest.xml          # 权限、Activity、前台服务、FileProvider
│       └── java/com/su/downloader/
│           ├── SuApp.kt                 # 应用初始化、队列恢复、通知渠道、引擎就绪
│           ├── MainActivity.kt          # FlutterActivity 入口、桥接与启动主题
│           ├── data/                    # 配置、Cookie、SiteCookieCleaner、SQLite 历史、待恢复任务、数据模型
│           ├── engine/                  # yt-dlp、抖音/X/小红书多资源、代理分流、GIF/Motion Photo、队列与进度
│           ├── service/                 # 下载前台服务与通知
│           └── platform/                # FlutterBridge、DownloadActions、ParseDiagnosis、UiDtos、SettingsAdapter、LoginPlatformView、LaunchTheme、HistoryFilePlan、MediaFiles
├── build.bat                            # 加载便携环境并准备 Flutter 依赖后调用 Gradle
├── 封装.bat                             # 构建签名 release 并按元数据版本复制到 dist
├── gradlew / gradlew.bat / gradle/      # Gradle Wrapper（9.7.1）与 Flutter 仓库初始化脚本
├── settings.gradle.kts / build.gradle.kts
├── tools/                               # 本地便携工具链（JDK/SDK/Gradle/Flutter）；已被 Git 忽略
├── keystore/                            # 签名材料；已被 Git 忽略
└── dist/                                # APK 交付物；已被 Git 忽略
flutter_ui/
├── lib/main.dart                        # Flutter 应用、三页导航、首帧延后与启动主题衔接
├── lib/native_api.dart                  # MethodChannel / EventChannel 客户端
├── lib/pages/                           # 下载、历史、新建任务、设置、外观、登录
├── lib/flclash_theme/                   # 主题色板、预设与迷你页面预览
├── lib/app_widgets.dart / app_theme.dart / media_options.dart / ui_localizations.dart
├── packages/flclash_ui/                 # FlClash v0.9.2 公共组件（GPL-3.0）与本地适配
├── packages/dynamic_color/              # dynamic_color 2.1.0（仅适配 AGP 9.3 / compileSdk 36）
├── tool/android_bridge_smoke.py         # 独立模拟器真实通道冒烟脚本
└── test/                                # Flutter 界面、反馈回归、启动主题、登录与解析诊断测试
```

## 核心功能

### Flutter 与 Kotlin 原生桥接

- 2026-10-26 的 `822cf46` 引入 Flutter 界面，随后 `ce74bdc` 正式删除原 `android/.../ui/` 下全部 16 个旧 Jetpack Compose 页面与 5 个相关单测，将 `MainActivity` 切换为 `FlutterActivity`；旧 Compose Pager 为 2026-08-30 `v1.6.0` 的历史实现。当前主界面由 `main.dart` 中的 `_Home` 保持下载、历史、设置三个子页，通过 `NavigationDock` 切换并支持淡入或滑动过渡。
- `MainActivity` 注册 `FlutterBridge`；Dart 侧 `NativeApi` 通过 `com.su.downloader/ui` 命令通道与 `com.su.downloader/ui_events` 事件通道向原生请求操作并订阅完整状态快照。状态转换即时推送，纯进度更新以 100 ms 合并；界面重连时自动重新同步快照。
- 原生 `SuApp` 持有配置、队列、历史和 `DownloadActions`；界面销毁仅解除桥接订阅，下载和持久化仍由原生管理。`DownloadActions` 按解析代次创建任务，取消、替换链接或重新解析时旧结果不能覆盖当前任务；`HistoryFilePlan` 与 `MediaFiles` 负责按记录 ID 安全解析和执行媒体打开、缩略图读取及文件删除。
- 下载和历史统一复用长按菜单（空间允许时优先在卡片下方弹出）；历史封面用于打开文件、正文查看历史详情，删除按记录 ID 解析本地路径并明确区分“仅删除记录”与“删除记录与文件”。历史分类使用 `PageView` 与可滚动分段控件及果冻式指示条同步，保留各类别滚动位置与搜索条件。
- 外观系统基于 FlClash `v0.9.2`（GPL-3.0）公共组件、液态玻璃着色器与本地适配的 `dynamic_color` `2.1.0`，支持主题模式、纯黑（AMOLED）、8 套默认色与最多 32 个自定义颜色（`themeColors` / `themeSeed`）、4 种色彩风格（`vivid`/`tinted`/`soft`/`monochrome`）、3 档玻璃材质（`none`/`standard`/`ultra`）、导航动画、`0.85`–`1.4` 连续字号缩放与迷你页面预览；新增配置键由 `ConfigStore` 持久化且兼容旧键。专项实施、回退与已确认验证见 [Flutter 迁移记录](../decisions/android-flutter-migration.md) 和 [预览版反馈修复](development/android-flutter-feedback-20261026.md)。

### yt-dlp Android 集成

- `YdlEngine.init()` 调用 `YoutubeDL.init(context)` 初始化 youtubedl-android。
- 解析时构造 `YoutubeDLRequest`，执行 yt-dlp 并从 JSON 输出归一化标题、作者、时长、封面、站点、格式和预估大小。
- 链接提取优先识别小红书 `xiaohongshu.com` 与 `xhslink.com`，并将结果归入独立的“小红书”目录。
- X/Twitter 状态链接会优先尝试 `TwitterMedia` 多资源解析；单视频和单动图仍可沿用 yt-dlp，包含多张图片、多个视频或图文混合时使用独立集合下载后端。
- 小红书链接会先尝试 `XiaohongshuMedia`；图文、实况图和混合集合由专用后端接管，普通视频笔记以及专用解析失败的兼容场景继续回退 yt-dlp。
- 下载时 `YdlEngine.buildDownloadRequest()` 根据任务类型设置格式选择、音频提取、容器合并、字幕、断点续传、重试、限速、冲突策略、代理与 Cookie 等参数。
- `v1.5.0` 由 `ProxyPolicy` 统一决定 yt-dlp 是否设置代理；Bilibili、抖音、小红书等国内站点及其 CDN、`.cn` 域名和本地资源默认直连，其他站点在代理启用时使用应用代理。
- `QueueManager` 最终通过 `YoutubeDL.getInstance().execute(request, processId, callback)` 执行下载，并把进度输出交给 `ProgressAggregator` 处理。
- `SuApp` 在启动时可按配置静默更新稳定频道的 yt-dlp，设置页也提供引擎更新能力。

### FFmpeg 与 Python 运行环境

- `YdlEngine.init()` 明确调用 `com.yausername.ffmpeg.FFmpeg.init(context)`。
- Gradle 同时依赖 youtubedl-android 的 `library` 与 `ffmpeg` 模块；FFmpeg 用于音视频合并、音频提取、容器转换和字幕嵌入。
- Android README 记录 APK 内含 Python 解释器、FFmpeg 与 QuickJS，因此运行时不依赖手机上的外部 Python/FFmpeg 安装。
- `packaging.jniLibs.useLegacyPackaging = true` 用于把 Python/FFmpeg 原生库解压到磁盘运行。
- `GifConverter` 使用应用内置 FFmpeg，把 X 等平台以 MP4 提供的循环动图转换为标准 GIF；来源本身为 GIF 时保留原容器。
- `v1.6.0` 的 `GifCompression` 新增 5/10/20 MB 与自定义目标：按目标选择最大宽度、帧率、调色板颜色数和抖动算法，最多执行两档转换并保留更小的有效结果。标准档保持最高 1080px、20 fps、256 色；目标是近似上限而非精确码率保证。
- `MotionPhotoComposer` 使用 AndroidX Media3 Muxer 把静态封面与 MP4/MOV 合成为标准单文件 Motion Photo；`VivoLivePhotoComposer` 为 vivo/iQOO 生成相册可识别的同名 JPG + MP4 配对文件。
- `v1.5.0` 的 vivo/iQOO 合成会按文件头识别真正 JPEG，对 HEIC 等封面应用 EXIF 方向并转为 JPEG，同时迁移主要拍摄元数据；再结合图片/视频宽高、视频 Display Matrix 和中间帧内容相关性决定 0°/90°/180°/270° 校正。
- 当视频不是 OriginOS 相册偏好的原生布局时，内置 FFmpeg 会按需旋转、居中裁切、输出 H.264/yuv420p，并重新写入 Display Matrix；校正或合成失败时保留原始图片和动态视频。

### X/Twitter 多媒体与 GIF

- `TwitterMedia` 识别 `x.com`、`twitter.com` 状态链接，支持多图、多 GIF、多视频及三类媒体混排。
- 2026-12-21（`f36a657`）起将 `TwitterMedia` 从已返回 HTTP 403 的 Syndication 接口切换为 X 官方 GraphQL（`TweetResultByRestId`）优先 + `api.fxtwitter.com` 兜底；解析阶段透传 X 登录态 Cookie（`auth_token`/`ct0`），匿名模式缓存 `guest_token` 并支持 401/403/429 自动刷新；去重 `pbs.twimg.com` 原图 URL 中的 `name=orig` 参数避免重复参数导致 404。同期 `YdlEngine` 补齐 TLS 意外 EOF 与握手超时瞬断重试，并将解析失败摘要提升至警告日志。2026-12-22（`d658fe1`）进一步在 GraphQL/`fxtwitter` 中识别 `animated_gif` 并提取可用播放地址与最高码率，单视频与单 GIF 有可用流时直接返回 `ParsedVideo`（下载仍走 `DownloadBackend.YTDLP`），省去解析阶段额外启动 `yt-dlp`。
- 2026-12-23（`67740b4`）起，集合按媒体清单逐项下载。图片保存原图，动态资源按各自的播放地址交给 yt-dlp，`GifConverter` 将动图逐个转为 GIF。待恢复任务与历史选项新增 `twitter_keys`，不持久化临时播放地址；无此字段的旧任务重新获取清单。
- `YdlEngine.mediaKindForYtdlp()` 根据 X 的 `tweet_video` 路径及 GIF 扩展名识别循环动图，避免把普通 X 视频误判为 GIF。
- 新建任务页分别显示图片、视频与 GIF 数量。X 混排任务支持 `GIF_ONLY`；`MOTION_ONLY` 仅选普通视频。筛选后保留原始序号，历史详情按所选内容显示格式。
- `v1.6.0` 对非原始 GIF 显示源大小、预计输出范围和压缩档；任务可固化压缩开关与目标字节。原始 GIF 不重新编码，结果扫描已补充 `.gif` 扩展名。

### 小红书图文与实况媒体（v1.5.0）

- `XiaohongshuMedia` 识别 `xiaohongshu.com`、`xhslink.com` 和 `xhslink.cn`，读取作品页数据并区分普通视频、静态图集、纯实况图及静态/实况混合集合。
- 普通视频笔记继续交给 yt-dlp；集合媒体由 `DownloadBackend.XIAOHONGSHU_MEDIA` 下载，支持全部内容、仅静态图片、仅动态视频和智能实况选择。
- 图片解析优先使用平台返回的原图/大图字段，并依据 `traceId` 与已确认的命名空间构造无水印候选；明确排除带 `WM`、`wlteh`、`watermark` 等特征的展示图。
- 单个资源失败时刷新作品页取得新签名地址并重试一次；仍失败时保留已成功资源。集合下载最多 3 路并发，失败的 `.part` 文件会清理，部分成功结果记录失败资源数量。
- 智能实况输出复用现有 `MotionPhotoComposer` 与 `VivoLivePhotoComposer`：vivo/iQOO 生成同名 JPG + MP4，其他兼容设备生成标准 Motion Photo；也可单独保存静态或动态资源。
- `v1.6.0` 在后处理前统计可配对实况数量，每完成一组即向队列回报 `合成实况 x/y`；单组失败仍保留原始图片和动态视频并继续后续组合。
- 任务模型、队列、暂停/取消、待恢复快照、历史记录、结果清理和（当时 Compose 界面的）媒体标签已接入新后端。
- 以上能力随 `v1.5.0` 发布；追溯提交为 `915e8ffb1a2d81a7db591174938d9b4c99af6c26`。

### 抖音网页高清解析

- 2026-10-25 的 `97f2c3e` 引入 `DouyinWebResolver` 和 `DOUYIN_WEB` 下载后端。原生解析优先复用缓存（TTL 10 分钟）并检查短链跳转结果与作品类型；图集走 `DouyinGallery`，视频通过隐藏 WebView 读取桌面网页播放器数据，提取视频与音频格式。
- 2026-10-27 的 `7f0c309` 收紧目标作品 ID、网页路径校验、规范链接（`canonicalUrl`）和缓存别名约束，禁止把首页/推荐页或错配作品缓存为目标结果。
- 2026-12-19 至 20 日（`17276b4`、`8442813`）完善桌面高清优先、已识别视频的移动分享页备用线路和 yt-dlp 回退，并移除对预览包名的判断。解析入口桌面尝试上限 45 秒、移动分享页上限 8 秒，进入 yt-dlp 回退时至少预留 15 秒；用户取消立即中止后续线路，图集保持专用分流。
- `QueueManager` 为 `DOUYIN_WEB` 下载任务调用原生解析器，在临时目录生成 `douyin-web-info.json`，再经 `YdlEngine` 构建 yt-dlp 请求；候选 URL 到期时重新解析。普通 yt-dlp、集合下载及后处理仍按各后端执行。
- 2026-12-17（`17b3439`）为支持静音能力的隐藏解析 WebView 先静音再允许自动播放，旧版 WebView 继续要求播放手势。12 月 20 日（`052a970`、`82956a9`）引入 `WebViewWarmUp` 与 `DouyinParseTiming`，记录预热、缓存、预检、图集、网页尝试和回退耗时。12 月 21 日（`844e481`）进一步优化桌面解析稳定性：明确视频链接跳过无签名前置 `detail` 请求、为离屏 WebView 配置桌面（`1280×720`）/移动（`390×844`）视口并动态对齐真实 Chrome 主版本号 UA 与 `UserAgentMetadata`、增加验证路由识别及偏离目标/未完成状态下的单次受控重载与重载后早退、忽略 `stopLoading` 触发的旧页面 `onPageFinished`，并在 `DouyinParseTiming` 中记录脱敏诊断与重载/早退统计。
- 2026-12-22（`aa1671f`、`c390c73`）新增 `engine.douyin_parse_mode`（`AppConfig.douyinParseMode`，`hd` 高清优先 / `fast` 极速优先 720p，默认 `hd`）：`DouyinGallery.resolveShortLink()` 改为手动逐跳跟踪重定向（最多 8 跳、4s/6s 超时，兼容 `m.douyin.com`），高清与图集拿到作品 ID 即停跳，极速模式顺带读取有界 HTML（上限 2 MiB）经 `PreflightSharePage` 直接交给 `DouyinWebResolver` 解析 `window._ROUTER_DATA`（`/playwm/` 去水印、按 `ratio=` 缩放标称分辨率，失败回退 WebView，4s/6s 超时）；缓存与 `ParseCacheKey` 按模式双向隔离，下载阶段复用已缓存的移动回退结果避免重开 WebView，新建面板「用高清重解析」（`forceDouyinHd`）优先复用已解析的规范链接跳过二次短链跳转。
- 2026-12-22（`6634ca4`）隔离应用内代理与冷启动 WebView：`ProxyPolicy` 补齐国内字节系与抖音 CDN/SDK 直连后缀（保留海外与 TikTok 走代理），`withUpdateProxy` 改为作用域 `ProxySelector` 消除启动更新污染 Chromium 全局代理；`DouyinWebResolver` 加载前等待直连就绪，新增静默验证空壳双采样探测（3.5s 起每 1.5s，连续 1.5s 确认且满 5s 触发 `silentVerifyShell` 提前重载，保留 12s `noFinish` 兜底与防误杀），补充跳偏页即时返回 `off-target` 与重载重置 `pollCount`；`DouyinParseTiming` 放行 `silentVerifyShell`，`DouyinTiming` 与 `WebViewWarmUp` 完成日志提升至 `Log.i`。

### 抖音实况照片合成

- 抖音图集新增“实况照片（推荐）”智能选项；下载原图与动态视频后再按设备能力生成可被相册识别的实况照片。
- vivo/iQOO 使用同名 JPG + MP4 双文件格式；其他设备使用文件名以 `_MP` 结尾的标准 Motion Photo JPEG。
- 合成失败时保留原图和动态视频，并在任务结果说明中记录回退数量，不把失败的格式转换伪装成成功合成。
- `v1.6.0` 增加与小红书一致的实况合成计数回调，队列在下载完成后的处理阶段显示 `合成实况 x/y`。

### WebView 登录与 Cookie 保存

- Flutter `login_page.dart` 嵌入原生 `LoginPlatformView` WebView，经 `com.su.downloader/login/<ID>` 通道接收登录状态并执行保存、刷新、返回；支持 YouTube、Bilibili、X、抖音、小红书和自定义站点。
- WebView 启用 JavaScript、DOM Storage、第一方与第三方 Cookie，并针对站点跳转、非 HTTP(S) 深链和主文档加载失败做了处理。
- 登录界面轮询各内置站点的必要认证 Cookie（`REQUIRED_SITE_AUTH` 已覆盖 YouTube、Bilibili、X、抖音 `sessionid`/`sessionid_ss` 与小红书 `web_session`）。历史记录中 `97f2c3e` 曾提供 `network.auto_acquire_douyin_cookie` 开关以在抖音登录时自动跳转创作服务平台，该开关与自动跳转逻辑已于 2026-12-21 `5b3ecb5` 移除。
- 2026-12-21 至 12-22（`5b3ecb5`、`a6ecc9d`）起抖音与小红书均改用动态对齐本机 WebView Chrome 主版本号的桌面 UA 与 `UserAgentMetadata`（复用 `DouyinWebResolver`），开启混合内容兼容并放开 WebView 双指缩放；抖音登录页注入 `ENABLE_DOUYIN_DESKTOP_VIEWPORT`（1280px 桌面视口并触发 `resize`）与 `Accept-Language` 避免手机窄屏折叠扫码登录区；Flutter 登录页使用 `EagerGestureRecognizer` 让拖动与缩放优先交给 WebView。
- `WebViewProxyPolicy` 通过 AndroidX WebKit 管理登录 WebView 的代理覆盖并复用 `ProxyPolicy` 的国内域名绕过规则；2026-12-22（`6634ca4`）重构为按需租约控制器，仅外网登录页持有租约时启用代理、关闭后自动清除，国内登录与抖音解析等待直连就绪；代理设置变更由 `SuApp` 分发 `onConfigChanged` 动态同步，无需重启 App。
- `CookieStore.saveFromWebView()` 从相关根域和子域收集 Cookie，按 `REQUIRED_SITE_AUTH` 校验必要凭证后，以 Netscape 格式写入应用私有目录中的共享 `cookies/cookies.txt`。自 `97f2c3e` 起，当设备支持 `WebViewFeature.GET_COOKIE_INFO` 时优先通过 `CookieManagerCompat.getCookieInfo()` 导出 `domain`、子域标志、`path`、`Secure`、`HttpOnly`（`#HttpOnly_` 前缀）与真实过期时间，不再统一写入硬编码 2 年有效期；旧版 WebView 兼容回退到 `CookieManager.getCookie()`。`CookieStore.inspectSites()` 区分 `valid`、`expiring`（7 天内到期）、`expired`、`incomplete`、`unverified`、`missing` 状态；过期条目仍保留用于本地诊断，但在 `createYtdlpSnapshot()` 中被过滤。
- `SiteCookieCleaner` 配合 `webViewLock` 序列化导出与清理，支持按站点精准清除本机与 WebView 对应站点数据（`clearSiteCookies`），不波及兄弟站点；`clearCookies` 仅接受空参数执行全量清除。
- 写入使用 `AtomicFile`，保存目标站点时保留其他站点条目；旧版按站点拆分的 Cookie 会在应用启动时迁移到共享文件。
- 下载前会为当前任务生成临时 Cookie 快照，传给 yt-dlp；任务结束后删除快照，避免下载过程中共享 Cookie 文件被改写。

### 下载队列与任务恢复

- `QueueManager.kt` 管理并发槽位、排队、开始、暂停、继续、取消、重试、删除和状态更新。
- `DownloadBackend` 将内容展示类型与实际下载实现分离；`v1.5.0` 包含 `YTDLP`、`DOUYIN_GALLERY`、`TWITTER_MEDIA`、`XIAOHONGSHU_MEDIA`，2026-10-25（`97f2c3e`）增加 `DOUYIN_WEB`。队列依据后端选择停止、清理、下载与结果统计策略。
- 暂停通过结束当前 yt-dlp 进程并保留部分文件实现；继续时依赖 yt-dlp 的 `--continue` 断点续传。
- `ProgressAggregator.kt` 聚合字幕、视频流、音频流及后处理阶段的进度。
- `PendingTasks.kt` 把未完成任务原子写入应用私有目录的 `pending_tasks.json`；快照保存下载后端、资源数量，以及 `v1.6.0` 新增的 GIF 压缩开关/目标字节，并兼容缺少这些字段的旧任务。
- 任务完成、失败或取消后写入 `HistoryDb`；历史选项同步保存后端、资源数量和 GIF 压缩参数，重新下载时可恢复正确实现路径与 GIF 输出格式。
- GIF 转换任务进入 `PROCESSING` 状态并显示目标体积；若最低压缩档仍超出目标，保留有效文件并明确提示“已尽量压缩，未达到目标”。

### 后台下载服务

- `DownloadService.kt` 是 Manifest 声明的 `dataSync` 前台服务。
- 服务显示常驻下载/解析进度通知，提供暂停与取消动作，并为完成、失败或取消结果发送通知。
- 工作期间持有 `PARTIAL_WAKE_LOCK`，用于息屏状态下继续解析和下载。
- 服务依据队列中的解析和下载活动决定是否继续前台运行；销毁时会再触发一次待完成任务持久化。

## APK 构建方式

### 调试与发布构建

```bat
cd android
build.bat assembleDebug
build.bat assembleRelease
```

`build.bat` 先调用 `env.bat` 注入便携工具链（JDK 21、Android SDK、Gradle `9.7.1`、Flutter `3.47.6`），自动准备 Flutter 模块锁定依赖，并通过 `gradle/flutter-repositories.init.gradle` 配置镜像后转发参数给 Gradle（仓库同时包含 `gradlew` / `gradlew.bat` Wrapper）。

`封装.bat` 执行签名的 `:app:assembleRelease`，从 `app/build/outputs/apk/release/output-metadata.json` 读取版本名，将 `app-release.apk` 复制为 `dist/SuDownloader-Flutter-v<版本名>.apk`。当前版本配置为 `1.6.3` / `12`，正式包 `applicationId` 为 `com.su.downloader.preview`、显示名称 `Su Downloader`，沿用原 Flutter 预览版签名和数据。旧 Compose GitHub `v1.6.0` APK 使用 `com.su.downloader`；两者可以共存，数据相互独立。更新已安装的 Flutter 版本时直接覆盖安装即可。签名材料与产物均位于 Git 忽略目录。

## 已完成优化与计划

### arm64-v8a 单架构优化

状态：已完成。

时间：2026-08-24（随 `v1.2.0` 发布）。

Release 构建的 `ndk.abiFilters` 仅保留 `arm64-v8a`；`v1.2.0` APK 已验证仅包含 `arm64-v8a`。Flutter 迁移后 Debug 构建额外包含 `x86_64`，用于独立模拟器测试。

### APK 体积分析

状态：已完成。

初版 APK 体积说明最早可追溯到提交 `1bb7ee0d82b951fc4e3bfdfe25a561c885c7ad29`，其中记录 APK 约 107 MB，主要体积来自内嵌 Python、FFmpeg 与 QuickJS。

已确认的历史与当前发布测量：

| 文件 | 字节 | MiB |
| --- | ---: | ---: |
| `SuDownloader-v1.1.0.apk` | 112,084,860 | 106.89 |
| `SuDownloader-v1.1.1.apk` | 68,583,220 | 65.41 |
| `SuDownloader-v1.2.0.apk` | 55,645,525 | 53.07 |
| `SuDownloader-v1.2.1.apk` | 55,646,629 | 53.07 |
| `SuDownloader-v1.4.0.apk` | 55,683,697 | 53.10 |
| `SuDownloader-v1.5.0.apk` | 55,723,326 | 53.14 |
| `SuDownloader-v1.6.0.apk` | 55,760,414 | 53.18 |

从 `v1.1.0` 到 `v1.2.0` 减少 56,439,335 字节（53.82 MiB），体积下降约 50.35%。`dist/` 被 Git 忽略，因此该测量是本地交付物现状，不等同于 Git 中的可复现构建记录。

2026-08-27 对历史完整性再次盘点：本地仍有名为 `SuDownloader-v1.0.apk` 的文件，大小为 112,076,832 字节（106.88 MiB），但 Git 不保存该文件，不能仅凭文件名还原完整构建过程；当前没有 `SuDownloader-v1.3.0.apk`，其历史体积标记为“历史记录（产物与体积无法确认）”。当前同名 `SuDownloader-v1.4.0.apk` 的本地大小也已不同于上表的正式发布校验值，说明忽略目录中的文件可能被后续构建覆盖，不能用当前文件替换已记录的发布测量。

### R8 代码与资源压缩

状态：已完成。

时间：2026-08-24（随 `v1.2.0` 发布）。

Release 构建已启用 `isMinifyEnabled` 和 `isShrinkResources`，并通过 `proguard-rules.pro` 保留应用入口、youtubedl-android、FFmpeg 与 Commons Compress 的反射集成类。`v1.2.0` 已通过单元测试、Lint、R8 打包与签名验证。

追溯：`3bab2b0d5254f7e4df9589414114de93c6384331`。

### v1.2.1 站点解析与登录优化

状态：已完成。

时间：2026-08-25。

- 链接提取新增小红书 `xiaohongshu.com` 与 `xhslink.com` 优先识别，并把站点目录归类为“小红书”。
- 抖音登录页从已加载的首页发起到创作服务平台的站内跳转，页面完成后自动尝试保存 Cookie；15 秒未成功时保留页面并显示手动操作指引。
- “解析”和“解析并自动下载”意图固化到单次 `ParseSession.Attempt`，停止旧解析时同步使旧请求失效，避免请求切换后自动下载状态串扰。
- 新增小红书目录映射测试，并扩展 yt-dlp 请求/链接提取测试。

追溯：`00b966e4e3d36de708c21cd776ebc25ccd364064`。

### v1.3.0 抖音图集、GIF 与实况图下载

状态：已完成。

时间：2026-08-25。

- Android 新增独立抖音图集解析与下载引擎，支持普通图集、GIF、实况图及混合图集。
- 图集任务可选择全部内容、仅原图或仅动态视频；下载进度、暂停/取消、恢复快照和历史记录沿用现有队列体系。
- 新建任务、队列卡片和历史页面增加媒体类型、图片数量及结果目录展示。
- Windows 同步增强抖音图集/视频分流和网页高清资源解析，保持两端任务语义接近但实现独立。
- 新增 Android 图集分类测试并扩展 Windows 抖音解析测试。

追溯：`22168df7cf07e712e9fcad079a9ae69e7b763d19`。

### Android X 多媒体、GIF 与实况照片扩展

状态：已完成，并随 `v1.4.0` 发布。

时间：2026-08-26。

- 新增 X/Twitter 多图、多视频和图文混合解析下载。
- 新增通用循环动图识别及 MP4 到标准 GIF 的转换。
- 抖音实况图新增标准 Motion Photo 与 vivo/iQOO 双文件合成，并保留失败回退。
- 任务模型、队列、待完成任务、历史记录和 Compose 界面同步适配下载后端与多资源计数。
- 2026-08-26 已强制重跑 50 项 Android 单元测试和 `lintDebug`；测试 0 失败、0 错误，构建结果为 `BUILD SUCCESSFUL`。

追溯：

- `6f623ce6b5999588384b84b491cf5feaccc3f7c3`：功能接入。
- `e81f51e4bffe846bb9769cc5cd0d064883a9f39d`：发布 Android `v1.4.0`。

### v1.4.0 发布验证

状态：已完成。

- 版本配置：`versionName = 1.4.0`，`versionCode = 7`。
- 构建：`assembleRelease` 完成，R8、资源优化、Release Lint 和签名任务通过。
- APK：`dist/SuDownloader-v1.4.0.apk`，55,683,697 字节（53.10 MiB），仅包含 `arm64-v8a`。
- 签名：APK Signature Scheme v2 校验通过，签名者数量为 1。
- SHA-256：`4DF4A23DB3F35730555DBE9C807B368B950C1F1370F6893268909EBCFBF6B5F7`。

追溯：`e81f51e4bffe846bb9769cc5cd0d064883a9f39d`。

### v1.5.0 小红书、统一代理与实况兼容发布

状态：已完成，并随 `v1.5.0` 发布。

- 新增小红书图文、实况图和混合集合专用后端，并接入任务队列、恢复、历史、取消和清理链路。
- 优化小红书无水印原图候选、命名空间处理、签名地址刷新、失败资源隔离、最多 3 路并发和任务封面回退。
- 新增 `ProxyPolicy`，统一 yt-dlp、抖音/X/小红书直接请求、Coil 在线封面、WebView 登录和 yt-dlp 在线更新的代理策略。
- 新增 `WebViewProxyPolicy` 和 AndroidX WebKit 依赖，实现 WebView 代理覆盖、国内域名绕过及设置变更后的动态应用。
- vivo/iQOO 实况合成增加 JPEG 文件头识别、HEIC/EXIF 兼容、关键帧内容比对、方向/比例校正和原生 Display Matrix 输出；失败时保留原图与动态视频。
- 设置页新增代理地址/端口校验与明确错误信息；队列和历史增加图片、图集、实况图、多视频、混合和 GIF 标签。
- 新建任务文案、底部导航覆盖方式、任务卡密度和新增任务按钮位置已调整。

真机记录：用户已确认 vivo V2408A 上小红书实况的静态图与动态视频能够同时取得，并确认普通图集、多图及多组实况资源可写入公共下载目录。任务卡无水印封面、带 EXIF 旋转的动态方向、小红书 WebView 登录与 Cookie 保存、静态/动态单独选择、国内直连、海外代理、在线封面和 yt-dlp 在线更新仍需持续真机覆盖。

追溯：`915e8ffb1a2d81a7db591174938d9b4c99af6c26`、`v1.5.0`。详细逐项变化见 `android/CHANGELOG.md` 的 `1.5.0` 章节。

### v1.5.0 发布验证

状态：已完成。

- 版本配置：`versionName = 1.5.0`，`versionCode = 8`。
- 首轮构建发现并修复 `DouyinGallery` 失败日志缺少 `Log`/`TAG` 的 Kotlin 编译错误，随后从完整任务重新验证。
- 单元测试：`testDebugUnitTest` 共 57 项，0 失败、0 错误、0 跳过。
- 静态检查：`lintDebug`、`lintRelease` 均通过并生成 HTML/SARIF 报告；每个变体记录 25 项非阻断提示、0 个阻断错误。
- 干净构建：`clean testDebugUnitTest lintDebug lintRelease assembleRelease` 完成 Kotlin 编译、R8、资源优化与签名打包，结果为 `BUILD SUCCESSFUL`。
- APK：`dist/SuDownloader-v1.5.0.apk`，55,723,326 字节（53.14 MiB），包名 `com.su.downloader`，仅包含 `arm64-v8a`。
- 签名：APK Signature Scheme v2 校验通过，签名者数量为 1；证书 SHA-256 为 `6A413C7603A00999CCF059D0CCB2DE0A910D12AAF0A5B5EBE44CB67C0AFE22A5`。
- APK SHA-256：`FDF1E0440CEF26C9C2D8CD36D711C02FD5AC5750202AD0BBE2DA3E7823EE2976`。
- 分发：`v1.5.0` GitHub Release 已发布 APK 资产，远端大小 55,723,326 字节，远端 digest 与本地 SHA-256 一致。

追溯：`915e8ffb1a2d81a7db591174938d9b4c99af6c26`、`v1.5.0`。

### v1.6.0 Pager、历史记录与 GIF 输出完善

状态：已完成，并随 `v1.6.0` 发布。

时间：2026-08-30。

- 主界面移除旧顶层自定义滑动手势，将下载、历史、设置三页统一放入 Compose `HorizontalPager`；底部导航与手势共享 Pager 状态。
- 队列、历史和设置分别持有独立滚动状态，横向切换后不再重置位置；登录页仍保持独立路由。
- 历史页新增下拉聚焦搜索、互斥左滑、滚动/切页自动收起、点击已展开卡片只收起，以及清空/删除自定义确认弹窗。
- `GifCompression` 支持 5/10/20 MB 与自定义目标，根据目标逐级选择分辨率、帧率、颜色数和抖动；最多两次转换并保留更小结果。
- 新建任务页显示 GIF 源格式、源大小、预计输出区间和压缩档；队列显示压缩目标及“未达到目标”结果提示。
- `DownloadTask`、`PendingTasks`、`HistoryDb` 和历史重新下载链路同步保存/恢复 GIF 压缩开关与目标字节；旧记录使用关闭压缩和 10 MB 默认值。
- `YdlEngine.findResultFile()` 增加 `.gif` 结果识别，避免原始 GIF 下载成功后无法确定结果文件。
- 抖音和小红书集合后端增加实况合成进度回调，队列显示 `合成实况 x/y`，失败回退仍保留原始资源。

追溯：发布提交 `c2e7cab2bad049cfc823459ed2954ca028036df0`；标签 `v1.6.0`。详细逐项变化见 `android/CHANGELOG.md` 和 `docs/releases/v1.6.0.md`。

### v1.6.0 发布验证

状态：已完成。

- 版本配置：`versionName = 1.6.0`，`versionCode = 9`。
- 首轮干净验证完成单元测试和 Release 打包，但 Debug/Release Lint 报告 GIF 子进程清理使用 API 26 的 `Process.isAlive()`/`destroyForcibly()`，与 `minSdk 24` 不兼容。
- 最小修复移除新增 API 26 调用，恢复使用 `Process.destroy()`；随后重新执行完整 `clean testDebugUnitTest lintDebug lintRelease assembleRelease`。
- 最终结果：`BUILD SUCCESSFUL in 1m 43s`，86 个任务中 84 个执行、2 个为最新状态。
- 单元测试：61 项、10 个测试套件，0 失败、0 错误、0 跳过。
- Debug/Release Lint：均为 0 错误、25 个非阻断警告、1 个提示；Kotlin 编译、R8、资源优化和签名打包通过。
- APK：`dist/SuDownloader-v1.6.0.apk`，55,760,414 字节（53.18 MiB），包名 `com.su.downloader`，仅包含 `arm64-v8a`。
- 签名：APK Signature Scheme v2 校验通过，签名者 1 个；证书 SHA-256 为 `6A413C7603A00999CCF059D0CCB2DE0A910D12AAF0A5B5EBE44CB67C0AFE22A5`。
- APK SHA-256：`832524FF96E80234ABACB17ADB7E8A31CC6A3952D2AC222AC0EDC25CFDEC4473`。
- 分发：`v1.6.0` GitHub Release 已发布同名 APK，远端状态为 `uploaded`，大小和 SHA-256 与本地签名交付物一致。
- 非阻断提示：AGP 旧 Variant API/旧 Kotlin 集成配置后续将弃用；部分内置原生库无法剥离调试符号。
- 真机边界：Pager、历史手势与搜索、不同素材的 GIF 目标逼近效果和多组实况进度仍需持续设备回归。

追溯：发布提交 `c2e7cab2bad049cfc823459ed2954ca028036df0`；标签 `v1.6.0`。

### Flutter 改版与启动主题（2026-10-25 至 2026-10-27）

状态：代码已提交，已有预览包及专项离线/模拟器验证。

- `97f2c3e` 保存 Compose 液态玻璃、抖音网页解析（`DOUYIN_WEB`）、Cookie 完整属性导出与 `autoAcquireDouyinCookie` 开关基线，并补齐 Gradle Wrapper；`257ee57` 记录回退 APK、哈希、工具链和 FlClash `v0.9.2` 参考基线。
- `822cf46` 接入 Flutter 模块、FlClash 公共组件（GPL-3.0）、`dynamic_color` `2.1.0` 本地适配与原生桥接；`ce74bdc` 正式删除原 `ui/` 下全部旧 Compose 界面与测试，将 `MainActivity` 切换为 `FlutterActivity`，补充外观页色板/预览、自定义色表、连续字号缩放与独立模拟器桥接冒烟脚本 `android_bridge_smoke.py`，形成独立安装的预览版基线。
- `d97c250`、`e92cde3`、`8ab625b` 完成 12 项反馈修复，涵盖下载面板链接归一化回填与实况/混合媒体选项、分组设置与统一主题、历史详情与共享长按菜单及交互回归。
- `48d5e93` 记录 12 项反馈及验证范围（Flutter 23 项、Android 78 项测试通过，预览/Debug 构建通过；模拟器单次解析、本地 MP4 下载、历史查询与仅删记录已验证，完整删除矩阵受模拟器宿主异常退出影响）。
- `8522afd` 解决冷启动颜色闪变（其前序抖音解析收紧提交 `7f0c309` 同时作为启动修复前回退点 `backup/android-pre-startup-theme-20261027`）：延迟首帧以等待原生配置和动态取色，将派生主题色缓存到独立 SharedPreferences 并同步到原生过渡窗口与系统栏。专项记录确认 Flutter 31 项、Kotlin 91 项、预览构建/vital lint 与浅色/深色/纯黑三种首帧模拟渲染通过；手机冷/热启动仍待真机回归。

详见 [Flutter 迁移记录](../decisions/android-flutter-migration.md)、[反馈修复记录](development/android-flutter-feedback-20261026.md)、[启动主题记录](development/android-startup-theme-20261027.md)。

### Flutter 正式打包与交互修复（2026-12-17 至 2026-12-20）

状态：实现已提交，版本仍为 `1.6.0` / `9`。

- `627e337` 恢复单行链接输入与右侧粘贴文字按钮，输入为空时自动检测剪贴板并提示一键填入提取出的链接。
- `8442813` 移除独立 `preview` 构建类型，签名 Release 沿用原预览版 `com.su.downloader.preview` 包名与签名；`封装.bat` 改为从 `output-metadata.json` 读取版本名称并输出 `SuDownloader-Flutter-v<版本名>.apk`。
- `c6f574f` 为历史页加入分类左右滑动切换、分段选择联动、窄屏选中项自动滚入视野与随拖动拉伸回弹的果冻式指示条，同时保留搜索内容与各分类的滚动位置。
- 相关提交补充了 Flutter 界面、Kotlin 请求及解析回归测试；本地现存两份签名 APK 与部分 Kotlin 单元测试报告详见下节核验，新的 GitHub Release 资产及真机升级验证仍待补录。

### 抖音解析收紧、静音、回退、观测与稳定性优化（2026-10-27 至 2026-12-21）

状态：实现已提交，真实作品兼容、稳定性与提速幅度仍需真机实测。

- `7f0c309`（2026-10-27）强化目标作品 ID 与网页路径校验，统一输出规范链接（`canonicalUrl`），禁止缓存首页/推荐页或与目标作品 ID 不一致的资源。
- `17b3439`（2026-12-17）对支持静音能力的隐藏解析 WebView 先静音再允许自动播放，旧版 WebView 保持手势播放要求。
- `17276b4`（2026-12-19）修复桌面网页超时、加载失败或持续验证后未切换备用线路的问题，复用短链跳转结果并校验作品 ID，保留移动分享页（上限 8 秒）与 yt-dlp（至少预留 15 秒）备用路径，保持用户取消与图集分流行为。
- `8442813`（2026-12-20）移除抖音解析对预览包名的条件判断，使所有当前构建共用同一回退策略。
- `052a970`（2026-12-20）在 Flutter 首帧显示后注册 `WebViewWarmUp`，前台主线程空闲时每进程异步预热 WebView 内核一次，切后台时撤销待执行预热，不提前打开抖音页面。
- `82956a9`（2026-12-20）新增 `DouyinParseTiming`，在 Logcat 的 `DouyinTiming` 汇总中记录总耗时、各阶段耗时、桌面/移动尝试、前台会话连续性、预热状态、浏览器导航与播放器数据里程碑及结果；汇总仅接收固定标签与有界数值，不含 URL、作品 ID 或页面文本。
- `844e481`（2026-12-21）优化桌面网页解析稳定性并补充失败现场诊断：明确的视频链接跳过无签名前置 `detail` 接口请求（`DouyinGallery.shouldFetchDetail` / `tryParse` 仅对 `NOTE` 请求 `detail`），降低 HTTP 403 与桌面页降级风险；为离屏 WebView 配置桌面（`1280×720`）/移动（`390×844`）视口，桌面 UA 与 `UserAgentMetadata` 动态对齐真实 WebView Chrome 主版本号并保持动态桌面 UA 高清缓存优先级；补充验证路由识别、偏离目标或卡在未完成状态时的受控单次自动重载（`offTargetPage` 5s、`noTargetAfterFinish` 8s、`pendingAfterFinish` 10s、`noFinish` 12s）与重载后早退（`offTargetAfterReload` 5s、`noTargetAfterReload` 10s、`noFinishAfterReload` 15s），忽略 `stopLoading` 触发的旧页面 `onPageFinished`；在 `DouyinParseTiming` 中记录固定白名单与有界数值的脱敏诊断（`preReloadDiag`、`diag`）以及 `reloads`、`reloadReason`、`earlyFailReason`。同步更新 `DouyinGalleryTest`、`DouyinParseTimingTest`、`DouyinWebResolverTest` 与 `android/app/src/test/js/DouyinWebResolver.test.cjs`。
- 对应 Kotlin、JavaScript 单元测试覆盖超时、取消、作品匹配、计时、重载与脱敏诊断；本地现存四组 Kotlin 测试报告统计见下节。

### X 解析修复、凭证管理、失败诊断、抖音极速解析与代理隔离（2026-12-21 至 2026-12-22）

状态：代码、离线测试与 `6634ca4` 签名 Release APK 覆盖安装及抖音真机实测已通过；X / YouTube / TikTok 等外网站点真机回归待确认。

- `f36a657`：将 `TwitterMedia` 切换为 X 官方 GraphQL（`TweetResultByRestId`）优先 + `api.fxtwitter.com` 兜底，透传登录态 Cookie、缓存与刷新匿名 `guest_token`、去重 `pbs.twimg.com` `name=orig` 参数；`YdlEngine` 补齐 TLS 意外 EOF 与握手超时瞬断重试及失败摘要警告日志。
- `5b3ecb5`：补齐抖音与小红书 `REQUIRED_SITE_AUTH` 规则，新增 `CookieStore.inspectSites()` 凭证状态/7 天到期预警与 `SiteCookieCleaner` 按站点精准清理；移除 `autoAcquireDouyinCookie` 开关与自动跳转逻辑；抖音/小红书统一桌面 UA、放开 viewport 缩放与 Flutter `EagerGestureRecognizer` 手势保护；设置页增加凭证预警与 `yt-dlp` 更新结果提示。
- `5fc7b96`：新增 `ParseDiagnosis` 与受控 `openOriginal` 接口，新建下载面板新增 `_ParseFailureCard` 提供按错误类型定制的快捷入口与可展开技术详情。
- `aa1671f`：新增 `douyinParseMode`（高清优先 `hd` / 极速优先 720p `fast`），极速模式直取移动分享页 `window._ROUTER_DATA` 并隔离缓存，新建面板支持单次「用高清重解析」；版本升级至 `1.6.3` / `12` 并同步 `pubspec.lock`。
- `a6ecc9d`：抖音与小红书登录页改用动态对齐 Chrome 主版本号的桌面 UA 与 `UserAgentMetadata`，开启混合内容兼容，抖音登录页注入 1280px 桌面视口脚本避免折叠扫码登录区。
- `d658fe1`：`TwitterMedia` 扩展单视频与单 GIF 直出元数据（含码率体积估算），免去解析阶段额外启动 `yt-dlp`。
- `c390c73`：`DouyinGallery` 短链改为逐跳预检（高清/图集拿到 ID 即停跳，极速模式顺带复用分享页 HTML 消除重复请求），收紧 4s/6s 超时，修复下载阶段未复用移动回退缓存的问题，「用高清重解析」优先复用规范链接。
- 验证（2026-12-22，`c390c73`）：Android `testDebugUnitTest` 140 项通过（0 失败、0 错误、0 跳过）；Flutter `flutter test --no-pub` 44 项通过；`flutter analyze --no-pub` 在 `lib/` 与 `test/` 下 0 问题（第三方 `packages/dynamic_color/` 存在 12 条既有 `deprecated_member_use` 提示）；Douyin JS 单测 28 项通过。
- `6634ca4`：`WebViewProxyPolicy` 改为按需租约制并修复并发同步竞态；`ProxyPolicy` 补齐国内字节系直连后缀并将 `withUpdateProxy` 改为作用域 `ProxySelector` 修复冷启动代理污染；`DouyinWebResolver` 新增静默验证空壳双采样提前重载（`silentVerifyShell`）与跳偏页即时识别；`DouyinTiming` 与 `WebViewWarmUp` 日志提升至 `Log.i`。
- 验证（2026-12-22，`6634ca4`）：Android `testDebugUnitTest` 153 项通过（0 失败）、`lintDebug` 0 错误 0 警告、Douyin JS 单测 28 项通过；签名 Release APK 覆盖安装至测试机（`com.su.downloader.preview`，保留用户数据，`base.apk` SHA-256 `ad2ae2f5...` 与本地产物一致），应用内代理持续开启下抖音冷/热高清实测通过，冷启动代理卡死与 `yt-dlp` 更新报错归零。

### X 多 GIF 与混合媒体下载（2026-12-23）

- `67740b4`：修复多 GIF 被归为视频、混排时按视频数截断资源的问题。主接口信息不足时按标识补齐所选项，不按备用接口的返回位置替换。匹配失败、标识重复或输出校验失败时不报告完成。
- 离线验证：Android `testDebugUnitTest` 158 项通过（0 失败、0 错误、0 跳过），Flutter `flutter test --no-pub` 46 项通过。`dart analyze lib test` 无问题；全模块分析仍有第三方 `packages/dynamic_color/` 的 12 条既有弃用提示。
- 本地验证：在隔离临时目录通过本机 HTTP 服务提供无声 MP4，用桌面 yt-dlp 和 FFmpeg 按“GIF、视频、GIF”顺序验证下载与转换参数，得到两个 GIF 和一个 MP4。用户反馈可用，未记录具体真机样本、覆盖组合或 APK 校验值。
- `5a08fe1`：集合 MP4 视频与 GIF 源流改走 `HttpURLConnection` 直链下载（仅 `.m3u8` 回退 `yt-dlp`），支持取消断连、进度节流（`nanoTime` 差值）与截断流重试；GraphQL 与 FxTwitter 补齐 `/tweet_video/`、`/tweet_video_thumb/` 路径 GIF 兜底及外层无媒体时的引用推文回退；统一 `moveFile` 安全保存并补齐 `downloadPhoto` 失败/异常 `.part` 清理。离线验证：Android `testDebugUnitTest` 162 项通过（0 失败、0 错误、0 跳过，`TwitterMediaTest` 19 项通过，含本地 `ServerSocket` 回环 HTTP 测试），`:app:lintDebug` 通过（0 错误、0 警告，改动文件 0 问题）。`flutter_ui/` 未变动；未执行真机打包或线上 X 样本测试。

### 系统分享、零权限公共存储、清单安全删文件、Cookie 加密与快捷自愈（2026-12-25）

- `37f4a0a`：
  - **构建与包名隔离**：签名凭据由 `android/app/build.gradle.kts` 迁至忽略的 `android/keystore.properties`（提供 `keystore.properties.example`、环境变量回退及无签名 Release 构建支持）；Debug 应用 ID 隔离为 `com.su.downloader.debug`；`env.bat` 与 `build.bat` 优先便携工具链并兼容系统环境回退。
  - **系统分享直接下载**：新增透明 `ShareActivity`、`ShareLinks`、`ShareSession` 与独立 `/share` 路由（`SharePage`），净化外部 `ACTION_SEND` Intent 并提取最多 16 条公开 HTTP(S) 链接，支持单链接一键后台下载返回或预览选参。
  - **零权限 `MediaStore` 公共存储与实况保护**：移除 `MANAGE_EXTERNAL_STORAGE`；新增 `StoragePolicy`、`StoragePublisher` 与 `StorageMaintenance`，先在应用私有 `.staging/<taskId>` 完成下载与后处理再原子发布（实况与混排入 `DCIM/Su Downloader` 并预留校验 vivo `JPG + MP4` 共享基础名，纯视频入 `Movies`，纯图/GIF 入 `Pictures`，纯音频入 `Music`，外挂字幕入 `Download`），同时支持应用专属目录、SAF 自定义目录、空间统计、临时缓存清理与旧私有媒体一键导出至公共媒体库。
  - **历史库 v2 与清单防误删**：`HistoryDb` 升级至 v2（新增 `media_id`、`output_files_json` 及索引）；`HistoryFilePlan` 移除 `deleteRecursively()`，仅按产物清单或生成器白名单结合 `confirmedFiles` 删除任务文件并保留用户其他文件；`file_paths.xml` 移除 `<root-path>` 与根级 `<files-path>`。
  - **Cookie 加密与隐私控制**：`CookieCipher` + `CookieStore` 将凭据迁入 `noBackupFilesDir/cookies/cookies.enc`（Android Keystore `AES-256-GCM` 静态加密、自动迁移旧明文并支持 `.bak` 原子替换恢复），新增 `backup_rules.xml` 与 `data_extraction_rules.xml` 排除云备份和换机迁移，新增 `clipboardAutoDetect`、`saveHistory` 开关与 `DiagnosticReport` 脱敏诊断复制。
  - **快捷操作、失败自愈与服务超时保护**：已完成任务卡新增 `播放`/`查看`、`分享`（单/多文件 `ACTION_SEND_MULTIPLE`）、`打开目录`/`存入相册` 及 `更多操作` 菜单；失败卡片按诊断展示重新登录、清缓存重新解析、更新引擎等自愈入口；`DownloadService` 重写 Android 15+ `onTimeout` 安全暂停落盘，通知权限改为按需请求。
- 离线与构建验证（2026-12-25，`37f4a0a`）：Android `testDebugUnitTest` **189 项通过**（21 个测试套，0 失败、0 错误、0 跳过）；Flutter `flutter test --no-pub` **54 项通过**；Douyin JS **28 项通过**；`flutter analyze --no-pub lib test` **0 问题**；`:app:lintDebug` 与签名 `:app:assembleRelease`（含 R8、资源收缩、`:app:lintVitalRelease` 与 APK Signature Scheme v2 校验）均通过。真机覆盖安装、vivo `DCIM` 实况相册识别与跨应用分享回归待实测。

### 系统分享三模式、重复检测、图集逐项选择与批量串行下载（2026-12-25）

- `235dafe`：
  - **系统分享增强**：新增 `shareMode`（`sheet` 快捷确认面板 / `preview` 自动解析预览 / `quick` 极速后台直下，单链接极速模式免建 Flutter 引擎），`MainActivity` 与 `ShareActivity` 共用 `SuApp.flutterEngineGroup`，多链接分享上限提升至 20 条并支持一键全部串行下载。
  - **重复检测与画质升级**：新增 `WorkIdentity`、`DuplicateChecker` 与 `_DuplicateCard`，跨历史库（含旧记录兼容）与活动队列匹配作品 ID/链接，校验文件存在性并提示低清升高清升级下载。
  - **图集逐项网格选择与失败项重试**：新增 `GalleryResources` 与 `ParsedMediaItem`，抖音/小红书/X 集合支持三列缩略图逐项勾选与原序号保留；持久化 `selectedIndices` 与 `failedIndices`，支持「仅重试失败项」并保留已成功文件与原历史记录。
  - **批量链接串行解析**：新增 `BatchParseCoordinator`，支持新建面板多链接粘贴（最多 20 条去重）、逐条移除与共享下载偏好，串行解析逐条入队并在下载页展示批次进度与失败明细；关于页补充免责声明卡片。
- 离线验证（2026-12-25，`235dafe`）：Android `testDebugUnitTest` **209 项通过**（26 个测试套，0 失败、0 错误、0 跳过）；Flutter `flutter test --no-pub` **65 项通过**；Douyin JS **28 项通过**；`flutter analyze --no-pub lib test` **0 问题**；`:app:lintDebug` 通过。真机跨应用分享三模式、批量串行解析与图集部分失败重试仍待实测。

### 首次引导、应用自更新、脱敏备份恢复与网络策略自恢复（2026-12-25）

- `2409889`：
  - **首次启动三步引导**：新增可跳过 `OnboardingPage` 与通知状态/按需授权命令，`AppConfig.resolveOnboardingCompleted` 保障已有配置升级用户自动跳过，`/share` 路由不受阻断。
  - **应用自更新与校验**：新增 `AppUpdater`（GitHub Releases 稳定/测试通道、ETag 缓存、`ProxyPolicy` 分流、逐跳可信域名校验、下载与安装前双阶段 SHA-256/包名/签名证书校验），关于页分离应用更新与引擎更新并保留免责声明与开源许可。
  - **脱敏备份恢复与设置分组**：新增 `BackupManager`（SAF 读写、20 MB 上限、敏感信息剥离、历史按 `task_id` 事务去重合并）；设置首页归类为 5 个视觉分区，`yt-dlp 高级参数` 默认折叠、搜索直达自动展开。
  - **网络策略与厂商保活引导**：新增 `NetworkMonitor`/`NetworkPolicy`（仅 Wi-Fi 下载、移动网络大文件提醒、断网自恢复、Android 12+ 后台限制点击恢复通知及前台配额保护）与 `RomKeepAlive`（vivo/iQOO、小米、OPPO/一加、华为/荣耀、三星与通用 Android 保活指引）。
- 离线验证（2026-12-25，`2409889`，未执行 APK 打包）：Android `testDebugUnitTest` **227 项通过**（30 个测试套，0 失败、0 错误、0 跳过）；Flutter `flutter test --no-pub` **77 项通过**；Douyin JS **28 项通过**；`flutter analyze --no-pub lib test` **0 问题**；`:app:lintDebug` **0 错误**。切网回调、厂商保活跳转、SAF 备份文件读写与应用自更新安装器唤起仍待真机联调。

### 自适应与单色图标、同源包迁移指引、中英双语与开源基建（2026-12-25）

- `b332a09`、`4b83b9b`：
  - **品牌图标与同源包迁移**：新增安全区自适应图标与 Android 13+ 单色图标（含 API 24–25 兜底）；补齐 `<queries>` 并新增 `PackageMigration` 与 `PackageMigrationCard`，在首次引导与「隐私与安全」提供共存版本迁移提示与 SAF 恢复入口。
  - **中英文双语切换**：新增 `appLanguage`（`system`/`zh`/`en`）持久化与备份白名单，新增 `l10n.dart` 并升级 `SuUiLocalizations`，支持系统语言实时响应与「外观与交互」手动切换，覆盖全部 Flutter 页面与关于页免责声明。
  - **开源社区基建**：新增 `.github/workflows/android-ci.yml`、脱敏 Issue/PR 模板、`android/THIRD_PARTY_LICENSES.md` 并完善根 README 开源展示（保留原中英文免责声明与许可正文）。
- 离线验证（2026-12-25，`b332a09` / `4b83b9b`）：Android `testDebugUnitTest` **234 项通过**（31 个测试套，0 失败、0 错误、0 跳过）；Flutter `flutter test --no-pub` **88 项通过**；Douyin JS **28 项通过**；`flutter analyze --no-pub lib test` **0 问题**；`:app:lintDebug` **0 错误**（0 图标/Manifest/Query 警告）；4 份 `.github` YAML 校验通过。桌面图标呈现、共存包迁移交互、英文界面巡检与分发前第三方原生源码归档仍待实机/发布前核对。

### 2026-12-20 至 2026-12-21 构建产物与本地测试记录核验

核验时间为 2026-12-21，仅使用现存产物与测试报告，没有重新构建或运行测试。

| 本地 APK | 文件最后修改时间（Asia/Shanghai） | 字节 | SHA-256 |
| --- | --- | ---: | --- |
| `android/dist/SuDownloader-Flutter-v1.6.0.apk` | 2026-12-20 09:52:26 | 63,603,550 | `CEEBD9992B90EFA223ABA4102976458416A0AA9EFE8183AF00642B541F0E3F54` |
| `android/app/build/outputs/apk/release/app-release.apk` | 2026-12-21 17:54:34 | 63,613,374 | `B62F12B9C187FBC074505B26A002378192DBE6706C4CF23AECA463B3F2CD5B26` |

- 两份 APK 均用 `aapt dump badging` 与 `apksigner verify --verbose --print-certs` 核验：应用 ID `com.su.downloader.preview`，名称 `Su Downloader`，版本 `1.6.0` / `9`，`minSdk = 24`、`targetSdk = 36`、`arm64-v8a`；APK Signature Scheme v2 通过，签名者 1 个，证书 SHA-256 为 `6A413C7603A00999CCF059D0CCB2DE0A910D12AAF0A5B5EBE44CB67C0AFE22A5`，与已记录预览签名一致。
- `dist/` 内交付包（2026-12-20，早于 `844e481`）和 Gradle 构建输出（2026-12-21 重建）是不同产物；如需将新构建同步到 `dist/` 需运行 `android/封装.bat`。两者均为 Git 忽略文件，本地文件时间、签名和哈希无法单独证明对应的源码提交；不能用较新的 Gradle 结果替换旧交付包的校验值。
- `android/app/build/test-results/testDebugUnitTest` 中保存了 `2026-12-21 17:52:56`（Asia/Shanghai）的 4 组 XML 报告：`DouyinGalleryTest` 7 项、`DouyinParseTimingTest` 6 项、`DouyinWebResolverTest` 33 项、`YdlEngineRequestTest` 22 项，共 68 项测试，0 失败、0 错误、0 跳过。
- 这些报告可以确认该次部分 Kotlin 测试的结果，但无法仅凭本地报告单独绑定到具体提交。12 月完整 Flutter/Kotlin/JS/Lint 全量组合、真实手机回归和新的发布资产仍需对应记录。

### WebView 生命周期与后续稳定性优化

现状：`LoginPlatformView.dispose()` 会取消协程、解除通道处理器、停止加载并销毁 WebView；隐藏解析 WebView 的清理也会停止加载并销毁实例。12 月新增内核预热、阶段计时、桌面解析稳定性与脱敏诊断（`844e481`），以及按需代理租约隔离与静默验证空壳提前重载（`6634ca4`）。上述改动已提交，真实设备与线上站点的稳定性表现，以及重复登录、解析、取消后的长期内存及缓存增长仍需专项测量。

## Git 历史

下表仅按提交信息、改动文件和当前代码可确认的范围归纳；描述含糊的提交不推断未记录的意图。

| 时间（Asia/Shanghai） | Commit | 已确认内容 |
| --- | --- | --- |
| 2026-08-22 21:39 | `1bb7ee0d82b951fc4e3bfdfe25a561c885c7ad29` | Android APK 初版；引入 Gradle 工程、Compose UI、配置/Cookie/历史/队列、yt-dlp 引擎、前台服务、构建脚本与 Android 设计稿。 |
| 2026-08-23 00:26 | `33eec98b402885dd0f467008a5d73cd8f89d81b3` | 修改 Android UI、历史、登录、新建任务与队列；补充前台服务权限和封装脚本。提交标题未说明更细目的。 |
| 2026-08-23 01:02 | `2574cf6e332fd52336dc7cb0190247ea9ac537e7` | 修改主界面、新建任务和队列 UI。提交标题未说明更细目的。 |
| 2026-08-23 03:29 | `6f2ccea474b1ef20299e4af333a6b130833a0616` | 优化新建下载任务 UI、内置浏览器和相关导航/队列界面。 |
| 2026-08-23 14:02 | `fb3404aecc7365dc86ba462b6e5e38954339f8b3` | 修复下载恢复、X 登录和任务管理；新增进度聚合器及 Cookie、进度、请求测试。 |
| 2026-08-23 15:44 | `158141a2573c8786d088f3adecb9ab4d094a218e` | 优化 Android 历史记录与清晰度识别，并补充请求测试。 |
| 2026-08-23 16:10 | `a0b2e41689383ec806a9295061ef7960efe6c322` | 优化玻璃风格界面、历史/队列展示和视频快捷播放。 |
| 2026-08-23 19:00 | `c40493762479db8f872f930ffd49e97e71c274c6` | 增强 Android 解析与登录稳定性；修改 Cookie、YdlEngine、登录和新建任务并补充测试；该提交带 `v1.0` 标签。 |
| 2026-08-23 20:42 | `5366b9c1cf956f266d56ea50d59ce6c1ff4fb1d1` | 修复解析通知与后台下载稳定性；扩展 Cookie、引擎、前台服务和相关测试。 |
| 2026-08-23 22:12 | `1c494f9d384a8c7fef3133165cfc7a612b32e54a` | 发布 Android v1.1.0，更新版本配置、新建任务、队列、设置和封装脚本；该提交带 `v1.1.0` 标签。 |
| 2026-08-24 15:39 | `833200ecdc8b5c6dddf91ce49b8142534901f0af` | 发布 Android v1.1.1，更新版本配置并优化滑动导航、历史与设置界面。 |
| 2026-08-24 17:46 | `3bab2b0d5254f7e4df9589414114de93c6384331` | 发布 Android v1.2.0；落实 ARM64 单 ABI、R8 与资源收缩，并优化解析流程、前台解析通知及包体。 |
| 2026-08-25 05:52 | `00b966e4e3d36de708c21cd776ebc25ccd364064` | 发布 Android v1.2.1；新增小红书链接识别与目录映射，优化抖音 Cookie 自动获取和解析/自动下载请求隔离，并补充测试。 |
| 2026-08-25 08:22 | `22168df7cf07e712e9fcad079a9ae69e7b763d19` | 为 Android v1.3.0 增加抖音图集、GIF、实况图与混合图集下载，并同步增强 Windows 抖音解析。 |
| 2026-08-25 09:55 | `d38d4e569629489c014444baeb80c421ace4e39d` | 发布 Android v1.3.0，更新版本配置、README、设置页、封装脚本和相关开发文档。 |
| 2026-08-26 11:12 | `6f623ce6b5999588384b84b491cf5feaccc3f7c3` | 扩展 Android X 多媒体、GIF 转换和标准/vivo 实况照片支持，并将下载后端与媒体展示类型解耦。 |
| 2026-08-26 11:37 | `e81f51e4bffe846bb9769cc5cd0d064883a9f39d` | 发布 Android v1.4.0；更新版本配置、README、设置页和封装脚本，并完成签名 Release 构建。 |
| 2026-08-27 | `915e8ffb1a2d81a7db591174938d9b4c99af6c26` | 发布 Android v1.5.0；接入小红书集合媒体、统一代理、WebView/Coil/更新器代理覆盖、vivo/iQOO 实况方向兼容与 UI 调整，并完成干净 Release 验证。 |
| 2026-08-30 | `c2e7cab2bad049cfc823459ed2954ca028036df0` | 发布 Android v1.6.0；统一三页 Pager、保留滚动状态、完善历史交互、增加 GIF 目标体积压缩与实况合成进度，并修复 API 24 兼容阻断。 |
| 2026-10-25 12:55 | `97f2c3e` | 接入 Android 抖音网页解析与 `DOUYIN_WEB` 后端、Compose 液态玻璃交互、WebView Cookie 完整属性导出、`autoAcquireDouyinCookie` 开关与 Gradle Wrapper。 |
| 2026-10-25 23:50 | `257ee57` | 保存 Flutter 改版基线和回退记录。 |
| 2026-10-26 00:42 | `822cf46` | 接入 FlClash `v0.9.2` Flutter UI、`dynamic_color` `2.1.0` 本地适配与原生下载桥接预览。 |
| 2026-10-26 13:04 | `ce74bdc` | 正式移除旧 Jetpack Compose `ui/` 界面并将 `MainActivity` 转为 `FlutterActivity`，补充外观色板/预览、自定义色表、连续字号与模拟器冒烟脚本，保存独立预览基线。 |
| 2026-10-26 13:25 | `d97c250` | 修复下载面板链接同步与实况/混合媒体选项。 |
| 2026-10-26 13:50 | `e92cde3` | 统一分组设置、主题及输入面板间距与键盘避让。 |
| 2026-10-26 13:59 | `8ab625b` | 统一下载与历史长按菜单并补齐历史详情与交互回归。 |
| 2026-10-26 14:00 | `48d5e93` | 记录 12 项反馈修复及验证范围。 |
| 2026-10-27 18:32 | `7f0c309` | 补充抖音目标作品 ID、网页路径校验、规范链接及缓存别名约束。 |
| 2026-10-27 18:47 | `8522afd` | 修复 Flutter 首帧与原生启动过渡窗口主题衔接。 |
| 2026-12-17 19:45 | `627e337` | 恢复单行链接输入、粘贴按钮与剪贴板链接建议。 |
| 2026-12-17 19:48 | `17b3439` | 修复隐藏抖音解析 WebView 后台发声问题。 |
| 2026-12-19 19:29 | `17276b4` | 修复桌面网页解析超时/失败或持续验证后未切换移动分享页与 yt-dlp 备用线路的问题。 |
| 2026-12-20 10:40 | `8442813` | 统一 Flutter 正式版打包（沿用预览包名与签名）并移除抖音解析包名判断。 |
| 2026-12-20 10:40 | `c6f574f` | 历史分类支持左右滑动切换、分段控件联动、果冻式指示条及滚动/搜索状态保留。 |
| 2026-12-20 10:40 | `052a970` | Flutter 首帧显示后在前台主线程空闲时预热 Android WebView 内核。 |
| 2026-12-20 13:04 | `82956a9` | 新增 `DouyinParseTiming` 记录抖音解析各阶段耗时、WebView 预热状态与前台会话连续性。 |
| 2026-12-21 17:54 | `844e481` | 优化安卓抖音桌面网页解析稳定性（视频跳过前置 `detail` 请求、视口与动态 Chrome 主版本 UA/元数据、验证路由识别、受控单次重载与早退、忽略旧 `onPageFinished`）并补充脱敏诊断与重载统计。 |
| 2026-12-21 21:13 | `d070623` | 更新项目文档与开发记录至 `844e481`。 |
| 2026-12-21 22:27 | `f36a657` | 修复安卓 X 图片与图文解析（切换 GraphQL + `fxtwitter` 兜底、Cookie 透传与 `name=orig` 去重）并补齐 TLS 瞬断重试。 |
| 2026-12-21 23:53 | `5b3ecb5` | 优化安卓登录凭证诊断、按站点精准清理（`SiteCookieCleaner`）与内置登录页交互，移除 `autoAcquireDouyinCookie`。 |
| 2026-12-21 23:54 | `5fc7b96` | 新增 `ParseDiagnosis` 解析失败分类诊断、`openOriginal` 接口与新建面板 `_ParseFailureCard` 快捷引导卡片。 |
| 2026-12-22 00:02 | `aa1671f` | 新增抖音视频极速优先（720p）解析模式与单次「用高清重解析」，将版本升级至 `1.6.3` / `12` 并同步 `pubspec.lock`。 |
| 2026-12-22 00:03 | `fa3b10c` | 更新项目文档与开发记录至 `aa1671f`。 |
| 2026-12-22 04:04 | `a6ecc9d` | 修复抖音与小红书登录页动态桌面 UA、`UserAgentMetadata` 及抖音 1280px 桌面扫码视口。 |
| 2026-12-22 04:04 | `d658fe1` | 优化 X 单视频与单 GIF 解析直出元数据，免去解析阶段额外启动 `yt-dlp`。 |
| 2026-12-22 04:04 | `c390c73` | 优化抖音短链逐跳预检复用、极速模式 HTML 去重请求、下载阶段缓存复用与「用高清重解析」规范链接复用。 |
| 2026-12-22 22:19 | `6634ca4` | `WebViewProxyPolicy` 改为按需租约制，`ProxyPolicy` 补齐国内字节系直连并改用作用域 `ProxySelector` 修复冷启动污染，`DouyinWebResolver` 新增静默验证空壳双采样提前重载与 `Log.i` 耗时日志。 |
| 2026-12-23 00:22 | `67740b4` | 修复 X 多 GIF 误识别及混排漏下载，按清单逐项匹配、转换和校验，同步更新 Flutter 筛选、任务恢复与历史格式。 |
| 2026-12-23 01:38 | `5a08fe1` | 优化 X 集合 MP4 直链下载（仅 `.m3u8` 回退 `yt-dlp`），补充 GIF 路径兜底、引用推文媒体回退、`moveFile` 安全保存与 `.part` 清理，并完善回环 HTTP 与解析回归测试。 |
| 2026-12-25 10:41 | `37f4a0a` | 接入系统分享 `ShareActivity`（`/share`）、零权限 `MediaStore`/SAF 暂存发布与 `DCIM` vivo 实况配对保护、`HistoryDb` v2 清单精准防误删、`noBackup` AES-256-GCM Cookie 静态加密与备份排除、完成态快捷操作/分享、失败自愈诊断、Android 15+ `DownloadService.onTimeout` 保护，以及签名凭据外置和 `com.su.downloader.debug` 隔离。 |
| 2026-12-25 14:24 | `235dafe` | 接入系统分享三模式（`sheet`/`preview`/`quick`）与 `FlutterEngineGroup` 复用、重复下载检测与画质升级提示、图集三列网格逐项选择与「仅重试失败项」、多链接批量串行下载及关于页免责声明卡片。 |
| 2026-12-25 15:15 | `2409889` | 接入首次启动三步引导、`AppUpdater` GitHub Releases 自更新与双重签名校验、`BackupManager` 脱敏备份恢复、设置 5 视觉分区与高级参数折叠、`NetworkMonitor` 仅 Wi-Fi/流量提醒/断网自恢复及 `RomKeepAlive` 分厂商保活指引。 |
| 2026-12-25 19:59 | `b332a09` | 接入安全区自适应与 Android 13+ 单色图标、`PackageMigration` 同源包迁移指引及 `appLanguage`（`system`/`zh`/`en`）中英文双语切换。 |
| 2026-12-25 19:59 | `4b83b9b` | 补齐 `.github/workflows/android-ci.yml`、脱敏 Issue/PR 模板、`android/THIRD_PARTY_LICENSES.md` 与根 README 开源展示。 |
| 2026-12-25 21:28 | `f2bf96d` | 修复抖音桌面与移动 WebView 回退视频候选无水印地址规范化（`/playwm/` → `/play/` 去重后再缓存）并将「抖音视频解析」移至「下载偏好」，补充 2 项 Kotlin 解析回归、更新 `login_and_parse_test.dart` 与排查记录。 |
| 2026-12-25 21:30 | `0a4247a` | 统一界面反馈与操作组件（悬浮 `SnackBarThemeData`、`showAppNotice`、`AppProgressBar`、`AppActionChip`、`showDetails` 图标分组）；重构历史卡片（移除独立玻璃态、提纯规格/紧凑时间/文件缺失状态、封面角标、右侧 `⋮` 与长按菜单统一、失败卡底部重试/删除）并修复 `ScrollingSegments` 胶囊裁切与动态边缘渐隐；完善设置首页关于入口、外观语言分组与独立存储分区；`Formatter.safeFilename` 改按 UTF-8 180 字节逐码点安全截断并在 `QueueManager` 兜底净化；同步 `backup_and_settings_test.dart` 并新增历史卡片、存储分组与 UTF-8 文件名回归（Android 237 项/31 套、Flutter 91 项、JS 28 项全通过，`flutter analyze` 0 问题，`:app:lintDebug` 0 错误）。 |

跨平台目录重构提交 `720159efe1c3cbfbcff0aabe42ee25c81a66361f` 统一记录在《优化记录》和《架构说明》中。

## 独立实验记录

### 抖音网页高清解析实验

- 提交：`7eca8e999191fef0345412908bf8b5c784309601`
- 时间：2026-08-25 06:03:54（Asia/Shanghai）
- 位置：`experiments/douyin-hd-test/`
- 状态：实验保持独立。Windows 使用 Playwright 生产实现；Android 自 `97f2c3e` 起使用独立的 WebView 生产实现。

该 Python Demo 使用 Playwright 启动 Chrome、Edge 或 Chromium，从抖音桌面网页播放器的 `bitRateList` 读取候选媒体流，按分辨率、帧率、H.265 和码率选择资源，并使用 FFprobe 校验、HTTP 下载及 FFmpeg stream copy 拆流/合并。实验 README 记录样例已取得并验证 3840×2160、60fps、HEVC/HVC1 视频与 AAC/MP4A 音频，但不代表所有抖音链接都提供 4K/60fps。

本实验及最初 Windows 接入在 2026-08-25 未修改 Android 下载路径。Android 后续采用原生 WebView 读取播放器数据并接入队列；两端生产实现分别维护。Windows 接入提交为 `6cf78f208e8c1afbbd2b1c04917428b5a06f3a55`，Android 接入为 `97f2c3e`。

## 无法确认的历史信息

- 登录和隐藏解析 WebView 已有释放路径；暂缺重复使用场景的长期内存、缓存测量结果。
- `android/dist/`、`android/tools/` 与 `android/keystore/` 被 Git 忽略，无法仅凭 Git 还原每次 APK 构建、工具链变更与签名操作。
- Android 抖音网页解析已接入当前 Flutter 构建，真实站点可用性及任意作品的最高画质、帧率与成功率仍依赖站点和设备；12 月已有部分本地测试与产物校验记录，完整发布验证仍待确认。
- `v1.4.0` APK、工具链和签名材料位于 Git 忽略目录；本文记录了本次本地构建校验结果，但 Git 本身不保存或复现该二进制产物。
- `v1.3.0` 的 APK 当前不在 `android/dist/`，无法补写可信体积。
- `v1.6.0` 已完成离线单元测试、Debug/Release Lint、R8、资源优化、签名构建和 APK 静态校验；页面手势、GIF 压缩效果和实况合成进度仍需持续真机验证。
