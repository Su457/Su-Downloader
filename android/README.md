# Su Downloader · Android 版

**[下载 Su Downloader 2.0.0 APK](https://github.com/Su457/Su-Downloader/releases/download/v2.0.0/SuDownloader-v2.0.0.apk)**，适用于 Android 7.0 及以上的 ARM64 手机。[核对 SHA-256](../README.md#apk-sha-256-校验方法) 后打开 APK 安装。已有旧版或预览版请先看[安装与升级](#安装与升级)。

## 第一次下载

首次从桌面打开应用会看到「开始你的第一个下载」欢迎卡片。可直接使用默认设置，或先点「保存位置」更改目录。下图使用示例数据，请换成你有权下载的视频链接。

<details>
<summary>查看欢迎卡片和粘贴链接的位置</summary>

<p align="center">
  <img src="../docs/screenshots/download.png" width="300" alt="首次启动时，点欢迎卡片中的新建下载">
  <img src="../docs/screenshots/new-task.png" width="300" alt="点作品链接右边的粘贴，再点解析并选择">
</p>

</details>

1. **复制链接**　在视频页面点「分享 → 复制链接」。如果复制的是整段分享文字，也可以直接使用。
2. **粘贴并解析**　打开 Su Downloader，在「下载」页点「新建下载 → 粘贴 → 解析并选择」。
3. **确认作品**　核对标题后，按住「选择下载内容」面板顶部的短横条往上拖。清晰度可保留「自动最佳」，也可选择 1080p 等选项。确认格式和保存位置后点「开始下载」。实际画质取决于片源。

<img src="../docs/screenshots/preview.png" width="300" alt="解析视频后，在选择下载内容面板中确认画质和格式，再点开始下载">

**查看进度**　回到「下载」页就能看到任务。如果出现通知提示，可点「开启通知」在通知栏查看进度，也可点「暂不开启」继续下载。

**找到文件**　在「首次下载完成」卡片中点「打开文件」。视频默认保存在公共媒体目录，可在系统相册查看。开启历史记录后，也可以点「查看历史」。

<img src="../docs/screenshots/complete.png" width="300" alt="首次下载完成卡片显示保存位置和打开文件按钮">

欢迎卡片在关闭或首个任务加入队列后会消失。需要再看步骤时，可在「设置 → 使用帮助 → 快速入门」中查看「如何下载第一个视频？」。找不到文件时，查看[保存位置](#保存位置)。

### 系统分享、图集、GIF 和实况照片

- **系统分享**　从作品页点「分享 → 更多」或「系统分享」，选 Su Downloader。默认面板中，点「下载并返回」沿用默认设置，或点「先预览，选择下载内容」调整画质和格式。分享列表里找不到应用时，改用上面的复制链接方式。
- **图集**　解析抖音、小红书或 X 的多图作品后，点缩略图勾选或取消要保存的项目，再点底部的「下载所选」按钮。文件保留原序号。
- **GIF 动图**　下载 X 上图文、动图或视频混排的帖子时，选择「仅 GIF」即可只保存动图。单条动图可直接点「下载 GIF 动图」。
- **实况照片（Live Photo）**　解析抖音或小红书的实况图集后，可按作品类型选择「智能下载（推荐）」或「实况照片（推荐）」。如果生成同名的 JPG 和 MP4，请一起保留。实况播放取决于手机相册的支持情况。

<details>
<summary>查看分享面板、实况照片和 GIF 筛选示例</summary>

<p align="center">
  <img src="../docs/screenshots/share.png" width="300" alt="系统分享后，选择下载并返回或先预览">
  <img src="../docs/screenshots/live.png" width="300" alt="取消静态图片，只勾选两张实况照片">
  <img src="../docs/screenshots/gif.png" width="300" alt="在 X 混排帖子中选择仅 GIF">
</p>

</details>

## 安装与升级

[2.0.0 发布页](https://github.com/Su457/Su-Downloader/releases/tag/v2.0.0)中的 `SuDownloader-v2.0.0.apk` 为签名正式版（最低 API 24，`arm64-v8a`）。首次安装只需 APK，无需下载源码压缩包或另装下载引擎。

| 安装包 | 应用 ID | 升级与数据 |
| --- | --- | --- |
| 2.0.0 正式构建 | `com.su.downloader` | 与 Compose 1.6.0 使用相同应用 ID，签名匹配且版本码更高时可覆盖安装 |
| 早期 Flutter 预览版 | `com.su.downloader.preview` | 与正式版独立，需通过备份迁移设置与历史 |

升级前请保留原应用及重要文件。出现签名或版本冲突时，先核对应用 ID、签名和版本码，避免卸载或清除数据。Debug 使用独立的 `com.su.downloader.debug`。详见[迁移说明](../docs/decisions/android-flutter-migration.md)。

[应用构建配置](app/build.gradle.kts)和 [Flutter 包配置](../flutter_ui/pubspec.yaml)记录源码版本。2.0.0 的版本码为 14。本地封装脚本生成的文件名为 `SuDownloader-Flutter-v2.0.0.apk`，GitHub 发布附件名为 `SuDownloader-v2.0.0.apk`。校验时请使用与下载文件对应的摘要。

## 新建下载

- **分享偏好**　在「设置 → 下载偏好 → 接收分享时的操作」中，可选快捷确认面板（默认）、自动解析预览或极速后台直下（单条链接直接进入后台下载）。
- **批量下载**　一次可分享或粘贴最多 20 条去重链接。分享时可按默认偏好全部下载。在「新建下载」中粘贴时，可逐条移除链接，再按共用偏好依次解析并加入队列。
- **重复提醒**　如果历史记录或队列中已有同一作品，可以查看已有文件或选择「仍然下载」。有更高清版本时可按提示升级画质。
- **画质与格式**　普通媒体可选视频、视频＋字幕或音频。视频支持自动最佳、4K、2K、1080p、720p、480p 和 MP4、MKV、WEBM 容器，音频可选 MP3 或 FLAC。实际可用清晰度取决于源站和作品。
- **更多选项**　可修改文件名、模板和保存目录。文件名留空时使用作品标题。选择「视频＋字幕」后，可设置字幕语言、嵌入方式及是否保留独立字幕文件。不嵌入时始终单独保存字幕。常用偏好可在「设置 → 下载偏好」和「设置 → 字幕」中保存。

### 各类媒体的处理方式

| 内容 | 解析、下载与结果 |
| --- | --- |
| 抖音视频 | 默认“极速优先（720p）”。直接请求移动分享页或复用短链预检取得的页面，通常无需登录即可约 1 秒返回结果。解析后可点“用高清重解析”，本次优先使用规范作品链接，不更改默认模式。 |
| 抖音高清解析 | 在“设置 → 下载偏好 → 抖音视频解析”切换为“高清优先”。通过隐藏 WebView 获取桌面播放器候选（通常需先登录抖音才能取得高清清晰度），必要时回退移动分享页和 yt-dlp；支持静音的 WebView 会先静音，短链逐跳识别目标并拒绝与作品 ID 不符的候选。 |
| 抖音图集 | 图集独立分流，不受视频解析模式影响。普通图集、GIF、实况和混合内容可按资源类型选择智能下载、全部原始内容、仅图片或仅动态视频。 |
| X / Twitter | 优先通过 X GraphQL 解析（外层无媒体时回退读取引用推文媒体，并对 `/tweet_video/`、`/tweet_video_thumb/` 路径做 GIF 兜底），必要时回退到 FxTwitter 或 yt-dlp。单视频或单动图有可用流时直接读取元数据，下载仍使用 yt-dlp。多图、多 GIF、多视频和混排推文分别统计图片、GIF 和视频，可下载全部内容或只选其中一种；集合中的 MP4 视频与 GIF 源流优先按直链原样下载，仅 HLS（`.m3u8`）回退 yt-dlp。仅在所选内容包含普通视频时显示清晰度选项。 |
| 小红书 | 单图、多图、实况和混合图集优先选择可用原图。单项失败会刷新地址并重试，仍失败时保留其他成功资源。视频笔记走 yt-dlp。 |

**实况照片。** 抖音和小红书的智能下载会根据设备自动选择合成方式。vivo/iQOO 设备使用同名 JPG 和 MP4 配对，处理封面 EXIF、视频方向及显示矩阵。其他设备尝试生成标准单文件 Motion Photo。合成失败时保留原始素材。移动或备份配对文件时请保留两份文件及相同的基础文件名。相册能否识别实况取决于系统和厂商实现。

**X 混排示例。** 一条推文按顺序包含图片、GIF、视频、GIF 时，预览显示“1 张图片 · 1 个视频 · 2 个 GIF”。选择“仅 GIF”会保留原序号，得到 `02_gif.gif` 和 `04_gif.gif`。如果所选资源无法匹配或文件校验失败，任务会报错，不会把缺项当作完成。

**GIF。** 对以 MP4 等格式提供的循环动图，可在“更多选项”中启用“按目标大小压缩 GIF”。目标值（1～200 MB）作用于每个 GIF，不是整个集合的大小上限。转换会逐档尝试，结果可能超过目标。源文件本身是 GIF 时直接保存。

## 队列、通知与历史

- “下载偏好”中同时下载数量默认为 2，可选 1～10。失败重试次数默认为 3，可选 0～20。限速可填 `2M` 等值，留空不限速。独立的图集下载器不一定使用 yt-dlp 的限速设置。
- 已完成任务卡片直接提供播放/查看、系统单文件或多文件分享（单次上限 18 项）、打开目录（应用专属目录文件可点“存入相册”）及右上角“更多操作”菜单；失败卡片按分类诊断展示重新登录对应站点、重新解析刷新过期直链、检查引擎更新、检查代理或存储设置等自愈按钮；集合任务存在部分或全部子项失败时提供“仅重试失败项”，保留已成功文件与原历史记录。长按卡片仍保留完整操作菜单。批量链接解析期间，下载页实时显示批次进度、失败明细及停止/关闭控制（停止不影响已入队任务）。普通 yt-dlp 任务暂停时结束下载进程并保留部分文件，继续时重新入队，能否续传取决于源站和保留的分片。合并、转码等处理阶段不提供暂停。取消可能清理分片，计划稍后继续时请使用暂停。
- 解析和下载期间由前台服务维护进度（全新安装在首个任务入队后提示开启通知，只有主动点击才申请权限，拒绝后仍可继续下载）。关闭“在通知中显示下载进度”后，前台服务仍保留基础通知和操作按钮，隐藏下载文件名、进度和速度。“下载结果通知”单独控制完成、失败和取消提醒，下载中可直接暂停或取消；Android 15 及以上达到系统 `dataSync` 后台时限时会自动安全暂停任务、落盘进度并发送恢复通知。可在“设置 → 通知与后台 → 后台运行设置”查看按厂商定制的保活步骤并直达电池/应用详情设置；锁屏后能否持续运行还受系统后台策略影响。再次启动应用时会尝试恢复已保存的未完成任务。
- 底部导航保留下载、历史和设置页面状态。历史支持搜索、左右滑动分类和独立滚动位置。可按视频、图集、音频、已完成或失败筛选。点击封面打开媒体，点击正文查看详情，支持直接分享与长按菜单。
- 从队列移除已结束任务与删除历史分别处理。清空历史或仅删除记录会保留下载文件。**选择“删除记录和文件”时仅按记录的产物清单（旧记录按生成器编号白名单）与确认列表精准删除任务文件及关联外挂字幕，保留目录内用户另存的其他文件及非空目录。** 删除的文件无法自动撤销。

## 外观与交互

“设置 → 外观与交互”提供语言选择（跟随系统 / 简体中文 / English，支持系统语言实时切换）与小屏预览。应用图标支持 Android 自适应图标与 Android 13+ 单色主题图标。可跟随系统或固定浅色、深色，深色界面还可启用纯黑背景。主题支持系统动态取色和自定义颜色。默认色板有 8 色，编辑后的色板最多保存 32 色。

配色风格有鲜明、染色、柔和和单色，玻璃效果可选关闭、标准或完整。页面切换支持滑动和淡入淡出，文字大小可在 0.85～1.4 倍之间连续调整。

## 设置导航

| 分区 | 入口 |
| --- | --- |
| 下载 | 下载偏好、存储与文件、字幕 |
| 通用 | 外观与交互、通知与后台 |
| 网络与账号 | 网络代理、账号与登录 |
| 数据与维护 | 隐私与备份、下载引擎 |
| 关于 | 使用帮助、关于与反馈 |

设置搜索支持中英文标题、常用别名和帮助主题。点搜索结果会定位到对应设置，不会自动开启选项、检查更新或清除数据。

## 存储、网络与登录

### 保存位置

应用不再申请“所有文件访问权限（`MANAGE_EXTERNAL_STORAGE`）”，下载和后处理先在应用专属暂存目录完成后再原子发布。可在“设置 → 存储与文件”选择三种保存模式（默认开启按站点分类建子目录，同名冲突可选自动重命名、覆盖或跳过）：

| 模式 | 保存行为与权限 |
| --- | --- |
| 公共媒体目录（默认） | Android 10 及以上通过 `MediaStore` 免权限写入（Android 7～9 按需申请传统外部存储写权限并触发媒体扫描）：实况照片与图文视频混排集合存 `DCIM/Su Downloader`（保障 vivo/iQOO 同目录同名 `JPG + MP4` 配对），纯视频存 `Movies/Su Downloader`，纯图片与 GIF 存 `Pictures/Su Downloader`，纯音频存 `Music/Su Downloader`，独立外挂字幕存 `Download/Su Downloader`。卸载应用不会删除已发布的公共媒体 |
| 应用专属目录 | 保存在应用私有外部目录，不进入系统相册；卸载应用时会被系统一并清理 |
| 自定义目录 | 通过系统目录选择器（SAF `ACTION_OPEN_DOCUMENT_TREE`）授权任意目标目录并持久化访问权限 |

“存储与文件”页面同时展示剩余空间、应用目录媒体与临时缓存占用，支持**迁移下载文件至公共目录**（自动重命名防覆盖，同步更新历史路径，成功后删除应用内副本）及**清理临时文件与缩略图缓存**（保护队列中活动与暂停任务的暂存分片）。

### 登录、凭证与隐私

在“设置 → 账号与登录”选择 YouTube、Bilibili、X、抖音、小红书或自定义站点，通过内置 WebView 登录。必要时点击“保存登录凭证”。抖音与小红书使用匹配本机 WebView 的桌面浏览器标识，抖音登录页使用宽视口显示扫码区域，可双指缩放。

凭据保存在 `noBackupFilesDir/cookies/cookies.enc`，使用 Android Keystore 管理的 `AES-256-GCM` 密钥静态加密（启动时自动合并迁移旧明文 Cookie 并删除原件），并通过 `backup_rules.xml` 与 `data_extraction_rules.xml` 排除云备份与换机迁移。支持完整属性读取的 WebView 可保留 HttpOnly、Secure、路径和过期时间；解析与下载进程仅使用短期解密的临时快照并在结束时清理。Android 端没有桌面浏览器 Cookie 读取或外部 Cookie 文件导入入口。

登录页显示本机凭证状态和 7 天内到期提示，实际登录状态仍以站点为准。按站点清除会尝试同步清理内置浏览器中的对应数据。“清除所有登录凭证”会清理所有站点的本机加密凭证、快照与 WebView 状态。在“设置 → 隐私与备份”中可按需关闭打开新建面板时的剪贴板链接自动识别、关闭下载历史记录，或通过系统文件选择器**导出/恢复脱敏设置与历史备份**（不含 Cookie、代理密码、设备绑定目录授权与媒体文件，导入时历史按 `task_id` 去重合并）；若本机同时安装了正式版与预览版（`com.su.downloader` ↔ `com.su.downloader.preview`），首次使用的下载页与隐私页会展示迁移提示卡片以便通过备份迁移。

### 代理、网络策略、更新和排障

- “设置 → 网络代理”可选 HTTP、HTTPS、SOCKS4 或 SOCKS5 代理。Bilibili、抖音、小红书等已列入直连规则的站点及 CDN 默认直连。其他媒体请求、在线封面、应用更新与引擎更新均按代理配置分流。内置网页采用按需租约制代理：仅外网登录页启用 WebView 代理（依赖系统 WebView 支持），国内站点登录与抖音解析默认保持直连。
- 在“设置 → 下载偏好 → 网络与流量”可设置“仅 Wi-Fi 下载”和“网络恢复后自动继续下载”。仅 Wi-Fi 模式允许计费 Wi-Fi，阻止其他连接；此时保留但停用大文件提醒。关闭仅 Wi-Fi 后，可设置“计费网络大文件提醒”（关闭或 50/100/200/500 MB），单条手动下载的预估大小达到阈值时会在入队前确认。处于等待 Wi-Fi 或无网状态时不白耗前台服务时长，Android 12+ 后台恢复受限时改发单条点击继续通知。
- 解析失败时展开详情，按错误卡片检查登录、访问权限、网络、代理或可用空间。YouTube 提示需要确认身份时，先在内置页面确认账号登录状态并保存凭证。
- 应用更新与下载引擎更新相互独立：在“设置 → 关于与反馈”可复制脱敏诊断信息，也可按稳定版/测试版通道检查 GitHub Releases 应用更新，下载后及安装前均校验 SHA-256、包名与签名证书一致性；在“设置 → 下载引擎 → yt-dlp 版本与更新”检查下载引擎更新（`yt-dlp 高级参数` 默认折叠，搜索直达时自动展开），更新下载引擎不会升级应用界面。

请只下载有权保存的内容并遵守平台条款和当地法律。不要分享含 Cookie、令牌、私人链接的日志、配置或应用数据目录。

## 与 Windows 版的区别

两端各自维护队列、配置、凭据和 SQLite 历史，不自动同步。Windows 通过 Qt 工作线程等待来暂停，支持读取浏览器或文件中的 Cookie，使用外部 FFmpeg 和 Playwright。Android 使用前台服务、内置运行时和 WebView。跨平台排障时请区分各自的解析器、输出目录及恢复文件。

## 本机构建和测试

Flutter 提供界面，Kotlin 宿主管理下载和后台服务。[youtubedl-android](https://github.com/yausername/youtubedl-android) 将 yt-dlp、Python 运行时和 FFmpeg 随 APK 分发。

### 首次准备

仓库不分发 `tools/`、`local.properties`、密钥库和 APK。以下命令在仓库根目录的 PowerShell 中运行。

1. 按 [env.bat](env.bat) 指定的位置准备 JDK 21、Android SDK 和 Gradle 9.7.1。脚本优先使用便携工具链，JDK 位于 `android/tools/jdk/jdk-21.0.12.1+1`，Gradle 位于 `android/tools/gradle/gradle-9.7.1`，SDK 位于 `android/tools/android-sdk`。缺少对应工具时，脚本使用 `JAVA_HOME`、`ANDROID_HOME` 或 `ANDROID_SDK_ROOT`，Gradle 依次回退到 `gradlew.bat` 和 `PATH` 中的 `gradle`。请安装 SDK Platform 36、Build Tools 和 Platform Tools。
2. 按 [Flutter 环境说明](../flutter_ui/README.md) 将[锁定版本](../flutter_ui/.flutter-version)的 SDK 放在 `android/tools/flutter`，或将 `flutter` 加入 `PATH`。首次解析依赖需要网络。
3. [build.bat](build.bat) 先执行 Flutter 的 `pub get`，再调用 Gradle。[settings.gradle.kts](settings.gradle.kts) 引用 Flutter 生成的集成文件。[仓库初始化脚本](gradle/flutter-repositories.init.gradle) 配置阿里云镜像、Flutter 镜像、Google 和 Maven Central 等依赖源。若 `android/tools/gradle-home/` 已存在，脚本会优先用它作 Gradle 缓存。

### 调试和验证

```powershell
.\android\build.bat assembleDebug
.\android\build.bat testDebugUnitTest
node --test android/app/src/test/js/DouyinWebResolver.test.cjs
```

Debug 额外支持 x86_64 模拟器，APK 位于 `android/app/build/outputs/apk/debug/`。第二条命令运行 Kotlin 本地单元测试。第三条命令仅用于抖音网页提取脚本测试，需要 Node.js。Flutter 分析、界面测试和隔离模拟器验证见 [Flutter 指南](../flutter_ui/README.md)。

### 签名和交付

签名构建需要原有本地密钥库 `android/keystore/su-downloader.jks` 及对应凭据。复制 [keystore.properties.example](keystore.properties.example) 为 `android/keystore.properties` 并在本地填写，或在没有该文件时设置示例所列的四个环境变量。勿提交、粘贴或打印密钥与口令。缺少配置或密钥库时，`.\android\build.bat :app:assembleRelease` 会生成 `app-release-unsigned.apk`，封装脚本会报错退出。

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
│       │   ├── MainActivity.kt / ShareActivity.kt  主界面与系统分享透明入口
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
- [第三方许可与对应源码说明](THIRD_PARTY_LICENSES.md)列出 Android 随包依赖、内嵌运行时版本、GPL-3.0-only 对应源码指引与未签名复现构建方法。
- [变更记录](CHANGELOG.md)、[开发归档](../docs/archive/Android开发记录.md)和[优化记录](../docs/优化记录.md)保留各版本的功能、已验证范围与待复测项目。
- [迁移决策](../docs/decisions/android-flutter-migration.md)说明正式包名和测试版数据迁移方式，[迁移时间线](../docs/archive/development/android-flutter-migration.md)记录回退基线和设备验证。
- 旧 Compose 发布说明见 [v1.6.0](../docs/releases/v1.6.0.md) 和 [v1.5.0](../docs/releases/v1.5.0.md)。
