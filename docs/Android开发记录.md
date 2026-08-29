# Android 开发记录

## 记录基线

- 本文基于当前仓库 `main` 分支和 2026-08-30 发布工作区整理；最新正式版本为 `v1.6.0`（`versionCode = 9`）。
- `v1.6.0` 完成三页 Pager、滚动状态保留、历史记录交互重做、GIF 目标体积压缩、实况合成阶段进度及 API 24 兼容修复；发布提交为 `c2e7cab2bad049cfc823459ed2954ca028036df0`。
- 同次仓库更新另含 Windows 独立主题系统；该部分不进入 Android APK，也不改变 Android/Windows 运行时代码隔离边界，详见《Windows 开发记录》与《架构说明》。
- `v1.5.0` 的小红书集合媒体、统一代理分流、WebView/Coil/更新器代理覆盖和 vivo/iQOO 实况兼容仍为当前架构基础，发布提交为 `915e8ffb1a2d81a7db591174938d9b4c99af6c26`。
- Git 历史、现有源码、Gradle 配置、Manifest、构建脚本和现存 APK 是本文的主要证据。
- ARM64 单架构与 R8 代码/资源压缩随 `v1.2.0` 纳入发布，并通过完整 Release 构建验证。

## 项目技术栈

| 项目 | 当前实现 |
| --- | --- |
| 开发语言 | Kotlin |
| UI | Jetpack Compose、Material 3、Navigation Compose |
| Android 配置 | compileSdk 36、targetSdk 36、minSdk 24 |
| JVM | Java/JVM 17 目标 |
| 状态与异步 | Kotlin Coroutines、Flow |
| 本地配置 | AndroidX DataStore Preferences |
| 历史记录 | Android SQLite |
| 图片加载 | Coil Compose |
| WebView 网络控制 | AndroidX WebKit `1.17.0` |
| Motion Photo | AndroidX Media3 Muxer `1.9.3` |
| 下载引擎 | youtubedl-android `0.18.1`，内部调用 yt-dlp |
| 媒体处理 | youtubedl-android FFmpeg `0.18.1` |
| Python 运行环境 | 随 youtubedl-android 原生负载内嵌，不要求手机另装 Python |
| JS 运行时 | Android README 记录为随包内置 QuickJS，用于 yt-dlp/YouTube JS 挑战 |
| 架构 | 当前 Gradle 配置只保留 `arm64-v8a` |

Gradle 插件版本为 Android Application `9.3.0`、Kotlin Android 与 Compose 插件 `2.4.10`；Compose 依赖通过 BOM `2025.12.01` 管理。

## 目录与模块

```text
android/
├── app/
│   ├── build.gradle.kts                 # Android 模块、依赖、ABI、签名与 release 配置
│   └── src/main/
│       ├── AndroidManifest.xml          # 权限、Activity、前台服务、FileProvider
│       └── java/com/su/downloader/
│           ├── SuApp.kt                 # 应用初始化、队列恢复、通知渠道、引擎就绪
│           ├── MainActivity.kt          # 单 Activity Compose 入口与导航
│           ├── data/                    # 配置、Cookie、SQLite 历史、待恢复任务、数据模型
│           ├── engine/                  # yt-dlp、抖音/X/小红书多资源、代理分流、GIF/Motion Photo、队列与进度
│           ├── service/                 # 下载前台服务与通知
│           └── ui/                      # 新建任务、队列、历史、设置、登录等界面
├── build.bat                            # 加载便携环境后调用 Gradle
├── 封装.bat                             # 构建签名 release 并复制到 dist
├── settings.gradle.kts / build.gradle.kts
├── tools/                               # 本地便携工具链；已被 Git 忽略
├── keystore/                            # 签名材料；已被 Git 忽略
└── dist/                                # APK 交付物；已被 Git 忽略
```

## 核心功能

### Kotlin 与 Jetpack Compose

- `MainActivity.kt` 承载单 Activity Compose 应用、底部导航和页面切换。
- `v1.6.0` 将下载、历史、设置三页放入 `HorizontalPager`，底部导航直接驱动 Pager；三页分别由 `rememberLazyListState()`/`rememberScrollState()` 持有滚动位置，相邻页面预加载，登录页继续使用独立 Navigation 路由。
- `ui/` 下包含新建任务、下载队列、历史记录、设置和内置登录界面；公共组件与主题分别位于 `ui/components/`、`ui/theme/`。
- `ConfigStore.kt` 使用 DataStore 保存应用配置，`HistoryDb.kt` 使用 SQLite 保存历史记录。
- 历史页在 `v1.6.0` 增加顶部下拉聚焦搜索、单卡片互斥左滑、滚动/切页自动收起和统一确认弹窗；搜索词与筛选条件使用 `rememberSaveable` 保留。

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

- `TwitterMedia` 识别 `x.com`、`twitter.com` 状态链接，支持多图、多视频和图文混合内容。
- 图片由专用下载逻辑保存原图，视频继续通过 yt-dlp 播放列表下载；两类资源统一进入队列进度、暂停/取消、历史和恢复链路。
- `YdlEngine.mediaKindForYtdlp()` 根据 X 的 `tweet_video` 路径及 GIF 扩展名识别循环动图，避免把普通 X 视频误判为 GIF。
- 新建任务页固定 GIF 输出和集合任务格式，队列页与历史页显示 GIF、多视频和混合媒体类型及资源数量。
- `v1.6.0` 对非原始 GIF 显示源大小、预计输出范围和压缩档；任务可固化压缩开关与目标字节。原始 GIF 不重新编码，结果扫描已补充 `.gif` 扩展名。

### 小红书图文与实况媒体（v1.5.0）

- `XiaohongshuMedia` 识别 `xiaohongshu.com`、`xhslink.com` 和 `xhslink.cn`，读取作品页数据并区分普通视频、静态图集、纯实况图及静态/实况混合集合。
- 普通视频笔记继续交给 yt-dlp；集合媒体由 `DownloadBackend.XIAOHONGSHU_MEDIA` 下载，支持全部内容、仅静态图片、仅动态视频和智能实况选择。
- 图片解析优先使用平台返回的原图/大图字段，并依据 `traceId` 与已确认的命名空间构造无水印候选；明确排除带 `WM`、`wlteh`、`watermark` 等特征的展示图。
- 单个资源失败时刷新作品页取得新签名地址并重试一次；仍失败时保留已成功资源。集合下载最多 3 路并发，失败的 `.part` 文件会清理，部分成功结果记录失败资源数量。
- 智能实况输出复用现有 `MotionPhotoComposer` 与 `VivoLivePhotoComposer`：vivo/iQOO 生成同名 JPG + MP4，其他兼容设备生成标准 Motion Photo；也可单独保存静态或动态资源。
- `v1.6.0` 在后处理前统计可配对实况数量，每完成一组即向队列回报 `合成实况 x/y`；单组失败仍保留原始图片和动态视频并继续后续组合。
- 任务模型、队列、暂停/取消、待恢复快照、历史记录、结果清理和 Compose 媒体标签已接入新后端。
- 以上能力随 `v1.5.0` 发布；追溯提交为 `915e8ffb1a2d81a7db591174938d9b4c99af6c26`。

### 抖音实况照片合成

- 抖音图集新增“实况照片（推荐）”智能选项；下载原图与动态视频后再按设备能力生成可被相册识别的实况照片。
- vivo/iQOO 使用同名 JPG + MP4 双文件格式；其他设备使用文件名以 `_MP` 结尾的标准 Motion Photo JPEG。
- 合成失败时保留原图和动态视频，并在任务结果说明中记录回退数量，不把失败的格式转换伪装成成功合成。
- `v1.6.0` 增加与小红书一致的实况合成计数回调，队列在下载完成后的处理阶段显示 `合成实况 x/y`。

### WebView 登录与 Cookie 保存

- `LoginScreen.kt` 使用 Compose `AndroidView` 创建登录 WebView，支持 YouTube、Bilibili、X、抖音、小红书和自定义站点。
- WebView 启用 JavaScript、DOM Storage、第一方与第三方 Cookie，并针对站点跳转、非 HTTP(S) 深链和主文档加载失败做了处理。
- 登录界面会轮询关键认证 Cookie；抖音会从首页自动跳转创作服务平台尝试保存 Cookie，失败时显示手动操作指引。
- `v1.5.0` 为小红书使用电脑端 Chrome UA、宽视口、页面缩放和桌面作品页入口，其他站点继续保持移动端 WebView 模式。
- `WebViewProxyPolicy` 通过 AndroidX WebKit 将应用代理覆盖到登录 WebView，并复用 `ProxyPolicy` 的国内域名绕过规则；代理设置变更后由 Application 侧监听并重新应用，无需重启 App。
- `CookieStore.saveFromWebView()` 从相关根域和子域收集 Cookie，校验 YouTube、Bilibili、X 的关键凭证后，以 Netscape 格式写入应用私有目录中的共享 `cookies/cookies.txt`。
- 写入使用 `AtomicFile`，保存目标站点时保留其他站点条目；旧版按站点拆分的 Cookie 会在应用启动时迁移到共享文件。
- 下载前会为当前任务生成临时 Cookie 快照，传给 yt-dlp；任务结束后删除快照，避免下载过程中共享 Cookie 文件被改写。

### 下载队列与任务恢复

- `QueueManager.kt` 管理并发槽位、排队、开始、暂停、继续、取消、重试、删除和状态更新。
- `DownloadBackend` 将内容展示类型与实际下载实现分离；`v1.5.0` 包含 `YTDLP`、`DOUYIN_GALLERY`、`TWITTER_MEDIA`、`XIAOHONGSHU_MEDIA`。队列依据后端选择停止、清理、下载与结果统计策略。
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

`build.bat` 先调用 `env.bat` 注入便携 JDK、Android SDK 与 Gradle 环境，再转发参数给 Gradle。Android README 记录的便携工具链为 JDK 21、Android SDK、Gradle 9.7.1。

`封装.bat` 执行签名的 `assembleRelease`，成功后把 `app/build/outputs/apk/release/app-release.apk` 复制为 `dist/SuDownloader-v1.6.0.apk`。release 签名配置存在于 Gradle 文件；密钥目录被 `.gitignore` 排除。签名口令属于敏感配置，不在本长期记录中重复保存。

## 已完成优化与计划

### arm64-v8a 单架构优化

状态：已完成。

时间：2026-08-24（随 `v1.2.0` 发布）。

当前 `android/app/build.gradle.kts` 的 `ndk.abiFilters` 只保留 `arm64-v8a`，移除 `armeabi-v7a`、x86 和 x86_64 原生负载。`v1.2.0` APK 已验证仅包含 `arm64-v8a`。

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

### WebView 生命周期优化计划

状态：计划中。

时间：历史记录（时间未知）。

目标是在登录页退出或 Compose 节点释放时停止加载、解除回调并销毁 WebView，减少页面缓存和原生资源持续占用。当前登录功能已存在，但该专项优化没有对应 Git 提交。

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

跨平台目录重构提交 `720159efe1c3cbfbcff0aabe42ee25c81a66361f` 统一记录在《优化记录》和《架构说明》中。

## 独立实验记录

### 抖音网页高清解析实验

- 提交：`7eca8e999191fef0345412908bf8b5c784309601`
- 时间：2026-08-25 06:03:54（Asia/Shanghai）
- 位置：`experiments/douyin-hd-test/`
- 状态：Android 尚未集成；Windows 已在独立生产模块中接入，未直接导入实验包。

该 Python Demo 使用 Playwright 启动 Chrome、Edge 或 Chromium，从抖音桌面网页播放器的 `bitRateList` 读取候选媒体流，按分辨率、帧率、H.265 和码率选择资源，并使用 FFprobe 校验、HTTP 下载及 FFmpeg stream copy 拆流/合并。实验 README 记录样例已取得并验证 3840×2160、60fps、HEVC/HVC1 视频与 AAC/MP4A 音频，但不代表所有抖音链接都提供 4K/60fps。

本实验及 Windows 后续接入均没有修改 `android/` 生产下载路径。实验 README 明确指出 Android 不适合直接移植 Playwright；若未来接入，需要另行评估 WebView 播放器数据或受控服务方案。Windows 接入提交为 `6cf78f208e8c1afbbd2b1c04917428b5a06f3a55`。

## 无法确认的历史信息

- WebView 生命周期优化仍只有计划，没有可用的已完成提交。
- `android/dist/`、`android/tools/` 与 `android/keystore/` 被 Git 忽略，无法仅凭 Git 还原每次 APK 构建、工具链变更与签名操作。
- 抖音高清解析虽然已在独立实验和 Windows 生产模块中实现，仍不能记录为 Android 正式功能。
- `v1.4.0` APK、工具链和签名材料位于 Git 忽略目录；本文记录了本次本地构建校验结果，但 Git 本身不保存或复现该二进制产物。
- `v1.3.0` 的 APK 当前不在 `android/dist/`，无法补写可信体积。
- `v1.6.0` 已完成离线单元测试、Debug/Release Lint、R8、资源优化、签名构建和 APK 静态校验；页面手势、GIF 压缩效果和实况合成进度仍需持续真机验证。
