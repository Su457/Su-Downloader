# Su Downloader · Android 版

Android 版支持解析分享链接、批量下载图片和视频、提取音频、保存字幕及管理下载历史。Flutter 提供界面，Kotlin 宿主管理下载和后台服务。[youtubedl-android](https://github.com/yausername/youtubedl-android) 将 yt-dlp、Python 运行时和 FFmpeg 随 APK 分发，手机上无需另装这些工具。

## 安装与升级

签名 Release 适用于 Android 7.0（API 24）及以上的 64 位 ARM 设备（`arm64-v8a`）。安装前先确认应用 ID。两种应用可以同时安装，桌面名称都可能显示为 Su Downloader。

| 安装包 | 应用 ID | 升级与数据 |
| --- | --- | --- |
| 本地 Flutter 签名 Release | `com.su.downloader.preview` | 沿用 Flutter 预览版的应用身份和原签名，支持兼容版本覆盖升级 |
| [旧 Compose v1.6.0 发布包](https://github.com/Su457/Su-Downloader/releases/tag/v1.6.0) | `com.su.downloader` | 私有目录独立，安装 Flutter 版不会自动迁移旧版配置、历史和任务 |

**保留 Flutter 数据时不要先卸载或清除数据。** 如果系统提示签名或版本冲突，先核对包名、版本和签名。Debug 也使用基础应用 ID `com.su.downloader`，可能与旧 Compose 安装包冲突，建议在隔离的模拟器上调试。

[应用构建配置](app/build.gradle.kts)和 [Flutter 包配置](../flutter_ui/pubspec.yaml)记录源码版本。以 `1.6.3` / `versionCode 12` 为例，封装成功时会得到 `SuDownloader-Flutter-v1.6.3.apk`。构建配置、实际生成的 APK 和 GitHub 发布资产需分别核实，历史核验见[变更记录](CHANGELOG.md)。

## 新建下载

1. 在“下载”页打开“新建下载”，粘贴链接或分享文本。输入为空时可选择剪贴板中的链接建议。
2. 解析后核对标题、作者、站点和媒体类型。图集会列出图片、视频、实况或动图数量。可直接按默认设置下载，或先调整本次任务的选项。
3. 普通媒体可选视频、视频＋字幕或音频。视频支持自动最佳、4K、2K、1080p、720p、480p 和 MP4、MKV、WEBM 容器，音频可选 MP3 或 FLAC。实际可用清晰度取决于源站和作品。
4. 在“更多选项”中修改文件名或模板、保存目录、字幕语言、自动下载和嵌入选项。文件名留空时使用作品标题。经常使用的偏好可在“设置 → 下载偏好”和“字幕”中保存。

### 各类媒体的处理方式

| 内容 | 解析、下载与结果 |
| --- | --- |
| 抖音视频 | 默认“高清优先”。通过隐藏 WebView 获取桌面播放器候选，必要时尝试移动分享页和 yt-dlp。支持静音的 WebView 会先静音。短链逐跳识别目标，拒绝与作品 ID 不符的候选，下载时可复用移动回退结果。 |
| 抖音极速解析 | 在“设置 → 引擎与高级 → 抖音视频解析”选择“极速优先”。直接请求移动分享页或复用短链预检取得的页面，通常最高 720p。解析后可点“用高清重解析”，本次优先使用规范作品链接，不更改默认模式。 |
| 抖音图集 | 图集独立分流，不受视频解析模式影响。普通图集、GIF、实况和混合内容可按资源类型选择智能下载、全部原始内容、仅图片或仅动态视频。 |
| X / Twitter | 优先通过 X GraphQL 解析（外层无媒体时回退读取引用推文媒体，并对 `/tweet_video/`、`/tweet_video_thumb/` 路径做 GIF 兜底），必要时回退到 FxTwitter 或 yt-dlp。单视频或单动图有可用流时直接读取元数据，下载仍使用 yt-dlp。多图、多 GIF、多视频和混排推文分别统计图片、GIF 和视频，可下载全部内容或只选其中一种；集合中的 MP4 视频与 GIF 源流优先按直链原样下载，仅 HLS（`.m3u8`）回退 yt-dlp。仅在所选内容包含普通视频时显示清晰度选项。 |
| 小红书 | 单图、多图、实况和混合图集优先选择可用原图。单项失败会刷新地址并重试，仍失败时保留其他成功资源。视频笔记走 yt-dlp。 |

**实况照片。** 抖音和小红书的智能下载会根据设备自动选择合成方式。vivo/iQOO 设备使用同名 JPG 和 MP4 配对，处理封面 EXIF、视频方向及显示矩阵。其他设备尝试生成标准单文件 Motion Photo。合成失败时保留原始素材。移动或备份配对文件时请保留两份文件及相同的基础文件名。相册能否识别实况取决于系统和厂商实现。

**X 混排示例。** 一条推文按顺序包含图片、GIF、视频、GIF 时，预览显示“1 张图片 · 1 个视频 · 2 个 GIF”。选择“仅 GIF”会保留原序号，得到 `02_gif.gif` 和 `04_gif.gif`。如果所选资源无法匹配或文件校验失败，任务会报错，不会把缺项当作完成。

**GIF。** 对以 MP4 等格式提供的循环动图，可在“更多选项”中启用“按目标大小压缩 GIF”。目标值（1～200 MB）作用于每个 GIF，不是整个集合的大小上限。转换会逐档尝试，结果可能超过目标。源文件本身是 GIF 时直接保存。

## 队列、通知与历史

- “下载偏好”中同时下载数量默认为 2，可选 1～10。失败重试次数默认为 3，可选 0～20。限速可填 `2M` 等值，留空不限速。独立的图集下载器不一定使用 yt-dlp 的限速设置。
- 长按任务卡片查看当前状态可执行的操作。普通 yt-dlp 任务暂停时结束下载进程并保留部分文件，继续时重新入队，能否续传取决于源站和保留的分片。合并、转码等处理阶段不提供暂停。取消可能清理分片，计划稍后继续时请使用暂停。
- 解析和下载期间由前台服务维护进度。通知可显示解析结果、完成或失败信息，下载中可直接暂停或取消。Android 13 及以上请允许通知，并检查“设置 → 通知与后台”。锁屏后能否持续运行还受系统后台策略影响。再次启动应用时会尝试恢复已保存的未完成任务。
- 底部导航保留下载、历史和设置页面状态。历史支持搜索、左右滑动分类和独立滚动位置。可按视频、图集、音频、已完成或失败筛选。点击封面打开媒体，点击正文查看详情，长按可查看可用操作。
- 从队列移除已结束任务与删除历史分别处理。清空历史或仅删除记录会保留下载文件。**选择“删除记录和文件”前请核对媒体、关联字幕和图集目录。** 删除的文件无法自动撤销。

## 外观与交互

“设置 → 外观与交互”提供小屏预览。可跟随系统或固定浅色、深色，深色界面还可启用纯黑背景。主题支持系统动态取色和自定义颜色。默认色板有 8 色，编辑后的色板最多保存 32 色。

配色风格有鲜明、染色、柔和和单色，玻璃效果可选关闭、标准或完整。页面切换支持滑动和淡入淡出，文字大小可在 0.85～1.4 倍之间连续调整。

## 存储、网络与登录

### 保存位置

默认目录为 `Download/Su Downloader`，默认开启按站点分类。相对路径的起点由“设置 → 存储与文件”控制。

| 条件 | 相对路径的起点 |
| --- | --- |
| 默认设置、Android 11 以下，或公共存储授权不足 | 应用专属目录，无需授予所有文件访问权限 |
| Android 11 及以上，开启“保存到公共下载目录”并授予“所有文件访问” | 共享存储根目录，默认写入公共 Download 下的 Su Downloader |

开启公共目录时，系统可能跳转到授权页。绝对路径按指定位置处理，仍须具有写入权限。可在“存储与文件”选择自动重命名、覆盖或跳过同名文件。默认自动重命名。卸载前请另行备份应用专属目录中的重要下载文件。

### 登录和凭证

在“设置 → 网络与登录 → 登录账号与 Cookie”选择 YouTube、Bilibili、X、抖音、小红书或自定义站点，通过内置 WebView 登录。必要时点击“保存登录凭证”。抖音与小红书使用匹配本机 WebView 的桌面浏览器标识，抖音登录页使用宽视口显示扫码区域，可双指缩放。

凭据保存到应用私有目录中的 Netscape 格式文件。支持完整属性读取的 WebView 可保留 HttpOnly、Secure、路径和过期时间，旧版本可获取的属性较少。下载进程使用独立的临时副本。Android 端没有桌面浏览器 Cookie 读取或外部 Cookie 文件导入入口。

登录页显示本机凭证状态和 7 天内到期提示，实际登录状态仍以站点为准。按站点清除会尝试同步清理内置浏览器中的对应数据。若页面仍显示登录，请在站内确认。“清除已保存的 Cookie”会清理所有站点的本机凭证。

### 代理和排障

- 可选 HTTP、HTTPS、SOCKS4 或 SOCKS5 代理。Bilibili、抖音、小红书等已列入直连规则的站点及 CDN 默认直连。其他媒体请求、在线封面和引擎更新按代理配置分流。内置网页采用按需租约制代理：仅外网登录页启用 WebView 代理（依赖系统 WebView 支持），国内站点登录与抖音解析默认保持直连。
- 解析失败时展开详情，按错误卡片检查登录、访问权限、网络、代理或可用空间。YouTube 提示需要确认身份时，先在内置页面确认账号登录状态并保存凭证。
- 若站点近期调整，可在“设置 → 引擎与高级 → yt-dlp 版本与更新”检查更新。此处也可启用启动时自动更新引擎或设置高级参数。更新下载引擎不会升级应用界面。

请只下载有权保存的内容并遵守平台条款和当地法律。不要分享含 Cookie、令牌、私人链接的日志、配置或应用数据目录。

## 与 Windows 版的区别

两端各自维护队列、配置、凭据和 SQLite 历史，不自动同步。Windows 通过 Qt 工作线程等待来暂停，支持读取浏览器或文件中的 Cookie，使用外部 FFmpeg 和 Playwright。Android 使用前台服务、内置运行时和 WebView。跨平台排障时请区分各自的解析器、输出目录及恢复文件。

## 本机构建和测试

### 首次准备

仓库不分发 `tools/`、`local.properties`、密钥库和 APK。以下命令在仓库根目录的 PowerShell 中运行。

1. 按 [env.bat](env.bat) 指定的位置准备 JDK 21、Android SDK 和 Gradle 9.7.1。脚本期望 JDK 位于 `android/tools/jdk/jdk-21.0.12.1+1`，Gradle 位于 `android/tools/gradle/gradle-9.7.1`，SDK 位于 `android/tools/android-sdk`。安装 SDK Platform 36、Build Tools 和 Platform Tools，检查本地 SDK 路径。
2. 按 [Flutter 环境说明](../flutter_ui/README.md) 将[锁定版本](../flutter_ui/.flutter-version)的 SDK 放在 `android/tools/flutter`。首次解析依赖需要网络。
3. [build.bat](build.bat) 先执行 Flutter 的 `pub get`，再将 Gradle 参数转给便携工具链。[settings.gradle.kts](settings.gradle.kts) 引用 Flutter 生成的集成文件。[仓库初始化脚本](gradle/flutter-repositories.init.gradle) 配置阿里云镜像、Flutter 镜像、Google 和 Maven Central 等依赖源。Gradle 缓存在 `android/tools/gradle-home/`。

### 调试和验证

```powershell
.\android\build.bat assembleDebug
.\android\build.bat testDebugUnitTest
node --test android/app/src/test/js/DouyinWebResolver.test.cjs
```

Debug 额外支持 x86_64 模拟器，APK 位于 `android/app/build/outputs/apk/debug/`。第二条命令运行 Kotlin 本地单元测试。第三条命令仅用于抖音网页提取脚本测试，需要 Node.js。Flutter 分析、界面测试和隔离模拟器验证见 [Flutter 指南](../flutter_ui/README.md)。

### 签名和交付

签名构建需要原有本地密钥库 `android/keystore/su-downloader.jks` 及对应凭据。通过安全渠道获取授权材料，勿提交、粘贴或打印密钥与口令。缺少发布密钥时仍可开发和测试 Debug 版本。

```powershell
.\android\封装.bat
```

也可在资源管理器中双击 [封装.bat](封装.bat)。脚本执行 `:app:assembleRelease`，从 `app/build/outputs/apk/release/output-metadata.json` 读取版本名，再将签名包复制为 `android/dist/SuDownloader-Flutter-v<版本名>.apk`。看到 `[DONE]` 后按提示取包。同版本再次封装会覆盖同名文件，需保留旧包时请先备份。

Release 构建启用 R8 和资源收缩。仅运行 `.\android\build.bat assembleRelease` 时，产物位于 `android/app/build/outputs/apk/release/`，不会更新 `dist/`。

## 目录与资料

```text
android/
├── env.bat / build.bat / 封装.bat       环境、构建、签名包交付
├── settings.gradle.kts / gradle/        宿主集成与仓库配置
├── app/
│   ├── build.gradle.kts                 应用身份、SDK、ABI、依赖和构建变体
│   └── src/
│       ├── main/java/com/su/downloader/
│       │   ├── MainActivity.kt          FlutterActivity 入口
│       │   ├── SuApp.kt                 共享服务、任务恢复与引擎初始化
│       │   ├── data/                    DataStore、SQLite、凭据与恢复快照
│       │   ├── engine/                  解析、下载队列、代理与媒体后处理
│       │   ├── platform/                Flutter 桥接、登录视图和文件操作
│       │   └── service/                 前台下载服务与通知
│       └── test/                        Kotlin 单测与网页脚本测试
├── tools/                               本地工具链和缓存
├── keystore/                            本地签名材料
└── dist/                                本地封装结果
```

- [Flutter 界面源码](../flutter_ui/lib/)和[架构说明](../docs/架构说明.md)介绍界面、原生宿主和下载引擎的关系。
- [变更记录](CHANGELOG.md)、[开发归档](../docs/archive/Android开发记录.md)和[优化记录](../docs/优化记录.md)保留各版本的功能、已验证范围与待复测项目。
- [迁移决策](../docs/decisions/android-flutter-migration.md)说明保留预览包名的原因，[迁移时间线](../docs/archive/development/android-flutter-migration.md)记录回退基线和设备验证。
- 旧 Compose 发布说明见 [v1.6.0](../docs/releases/v1.6.0.md) 和 [v1.5.0](../docs/releases/v1.5.0.md)。
