# Su Downloader Android 变更记录

本文件记录 Android 客户端的用户可见变化。2.0.0（版本码 14）是首个面向公众发布的版本，正式应用 ID 为 `com.su.downloader`。

## [2.0.0](https://github.com/Su457/Su-Downloader/releases/tag/v2.0.0)（2026-12-29）

从上一个发布版本 1.6.0 到 2.0.0，Android 客户端改用 Flutter 界面和 Kotlin 下载引擎，修复了抖音解析超时、X 混排媒体漏下载和图集删除范围过大的问题，新增系统分享、批量下载、公共媒体库保存和加密凭据存储。下方各次本地构建记录列出了详细变化。

**安装提示**　首次安装请选择 ARM64 版 APK。已有内部测试版的用户请参阅[迁移说明](../docs/decisions/android-flutter-migration.md)。

- **设置与搜索**　设置首页按下载、通用、网络与账号、数据与维护、关于分成五组，共 11 个入口。「仅 Wi-Fi 下载」和分享方式移到下载偏好，代理与站点登录分开管理。关于与反馈保留应用更新和脱敏诊断，yt-dlp 更新统一从「下载引擎」进入。
- **格式与字幕**　切换视频和音频时只显示相应格式，兼容旧版 MP3 偏好。选择「视频＋字幕」后再调整字幕选项，关闭嵌入时字幕单独保存。
- **首次下载**　全新安装后直接进入下载页。欢迎卡片提供新建下载、分享教程和保存位置入口，关闭卡片或首次任务入队后隐藏。首次下载成功后可直接打开文件。
- **使用帮助**　在「设置 → 使用帮助」查看 15 个常见问题，或通过设置搜索找到相关入口。帮助页提供保存目录、网络、登录和备份等操作指引。
- **通知与隐私**　首次任务入队后可自行选择是否开启通知。解析、重试和接收分享时不会自动请求通知权限。关闭进度详情后，前台通知隐藏文件名、进度和速度，保留任务操作。
- **网络与流量**　「仅 Wi-Fi 下载」按连接类型判断，允许计费 Wi-Fi，阻止非 Wi-Fi 连接。关闭此限制后，单条手动下载在计费网络上达到设定的预估大小时会请求确认。
- **网络恢复**　下载因断网或等待 Wi-Fi 暂停时，满足网络条件后可按「网络恢复后自动继续下载」设置继续。手动暂停的任务仍需手动继续。系统限制后台启动时，可通过恢复通知继续下载。
- **系统暂停**　Android 15 及以上达到后台服务时限时，队列会记录系统暂停原因。重新打开应用后，可区分系统暂停与手动暂停。
- **旧版迁移**　检测到旧版与 Flutter 版同时安装时，下载页和隐私设置可提示迁移。原版本支持导出时，可通过备份转移设置和历史。请单独保管媒体文件，并在新应用中重新登录、授权自定义目录。

## 1.6.3（2026-12-21 至 2026-12-25，本地 Flutter 正式构建配置）

既有汇总基线为 `4d0aec1`（`3af97c6` 文档同步）之后至 `1c3131c`（含同期 `2ef5b3f`）的已提交变化；后续修复按各条目注明的日期补充。

### 界面视觉交互统一、历史卡片重构与文件名 UTF-8 截断加固（`1c3131c`）

- **历史卡片重构与筛选条圆角收边**：
  - 移除 `_HistoryCard` 单独开启的 `glass: true`，与下载页统一为平滑实底 `SurfaceCard`，消除下载与历史两个相邻页面切换时的视觉割裂。
  - **信息提纯与状态分层**：新增 `_historySpec` 与 `_compactHistoryTime`；已完成且文件存在的条目不再重复显示 `· 已完成`，改为展示站点与清晰度/格式/媒体类型规格（如 `Douyin · 1080p MP4`、`图集`、`实况`、`GIF`、`音频` 等，自动省略 `best`）；已完成但文件已移除时显式标出 `文件已移除` 并将封面透明度降至 `0.55`；失败与取消状态保留显式状态文案；时间去掉秒数且当年省略年份（跨年保留年份，如 `2026-12-25 12:53:45` → `12-25 12:53`）。
  - **显性操作入口与失败快捷恢复**：可打开封面右下角叠加半透明小角标（视频/音频为播放三角，图片/图集为图片图标），保持原点击播放与无障碍语义；右侧将孤立的分享图标改为与下载页一致的 **`⋮` 更多操作按钮**，与 `ContextMenuRegion` 长按菜单共用同一份 `menuItems`（含 `播放 / 打开`、`分享`、`存入相册`、`重试`、`打开所在文件夹`、`删除`），保留记录更新自动撤回旧菜单行为；仅在失败记录底部追加单行错误摘要与 `重试` / `删除` 两个 `AppActionChip`，正常历史记录保持紧凑浏览高度。
  - **筛选条收边与动态边缘渐隐**：`ScrollingSegments` 外层增加 `ShapeBorderClipper(shape: AppShape.full)` 胶囊裁切，解决横向可滚动筛选条右侧被硬切成直角的问题；并在左右存在溢出时叠加 20px 的柔和渐隐遮罩（使用 `surface.withValues(alpha: 0)` 避免浅色主题过渡发灰），保留原有自动居中滚动与历史页果冻式弹簧指示器尺寸。
- **全局视觉反馈与操作组件体系统一**：
  - `app_theme.dart` 配置圆角悬浮 `SnackBarThemeData`；`app_widgets.dart` 新增 `showAppNotice`（底部导航栏上方自适应安全边距 + 状态图标）、`AppProgressBar`（全圆角进度条）与主次分明的 `AppActionChip`；`showDetails` 操作列表改为带图标与危险态着色的分组列表。
  - 下载页任务卡（同步补齐菜单图标与底部 `88px` 安全留白）、新建下载面板（图集矢量勾选图标、重复检测卡、失败诊断卡）、登录页、同源包迁移卡、分享页按钮间距与关于页（引擎检查更新右箭头与开源许可证按钮）全面接入统一组件。
- **设置页分组与存储维护体验**：
  - 设置首页「关于与开源」补齐图标、次要色版本号与右箭头；外观页语言选择器改为 `generateGroup`。
  - 「存储与文件」拆分为独立分组卡片，保证保存位置三个选项正确占据卡片首/中/尾位置（`ItemPosition.start`/`middle`/`end`）；应用专属目录文件数为 0 时点击导出改为悬浮轻提示，不再误弹空确认框。
  - 同步更新 `backup_and_settings_test.dart`，与 `2ef5b3f` 将「抖音视频解析」迁至「下载偏好」保持一致。
- **文件名 UTF-8 字节安全截断加固**：
  - `Formatter.safeFilename` 改按 UTF-8 字节上限（默认 180 字节）逐 Unicode 码点安全截断并执行 `trim().trimEnd('.')`，防止超长中文标题触发 Android/Linux 255 字节文件名上限或切断 Emoji 代理对；`QueueManager` 启动任务前对超过 180 UTF-8 字节的持久化旧文件名兜底净化。

### 抖音回退无水印地址修复与解析偏好入口迁移（2026-12-25）

- 桌面与移动 WebView 提取的视频候选统一使用 HTTP 极速解析已有的 `/playwm/` → `/play/` 地址处理，并在处理后去重，修复高清解析失败后回退移动分享页可能下载带平台水印及片尾版本的问题。规范化发生在缓存之前，音频候选和普通 CDN 查询参数保持原样。
- 将“抖音视频解析”从“引擎与高级”移到“下载偏好”的“默认格式”之后，沿用 `douyinParseMode` 及 `hd` / `fast`，已有选择无需迁移。Android 使用说明同步更新。
- 新增桌面及移动回退地址回归，并更新设置入口测试。45 项 Kotlin 解析测试、23 项 Flutter 界面测试、28 项网页提取测试、定向静态检查和 Debug 构建通过；覆盖更新当前模拟器并成功启动。修复后实站点视频下载由用户自行测试，既有文件需要重新解析下载。
- 详见[完整排查与验证记录](../docs/archive/development/android-douyin-watermark-fallback-20261225.md)，包含登录后路径变化、本机模拟器崩溃与硬件渲染处理、验证边界和后续自测范围。

### 自适应与单色图标、同源包迁移指引、中英双语与开源基建（`2172f0e`、`9147b38`）

- **自适应与 Android 13+ 单色图标**：新增严格收敛于 66×66 安全区的矢量背景、前景与单色前景资源及 `mipmap-anydpi-v26` 自适应图标（保留 `mipmap-anydpi` 与 `drawable` 的 API 24–25 兜底），`AndroidManifest` 接入 `icon`/`roundIcon`。
- **同源旧包/预览包迁移指引**：`AndroidManifest` 新增 `com.su.downloader` 与 `com.su.downloader.preview` 包可见性 `<queries>`；新增 `PackageMigration` 与 `PackageMigrationCard`，检测到同源包共存时在首次引导与「隐私与安全」展示非阻断迁移卡并直连 SAF 脱敏备份恢复（`com.su.downloader.debug` 不打扰）。
- **中英文双语切换**：新增 `appLanguage`（`system` 跟随系统 / `zh` 简体中文 / `en` English）配置持久化、校验与备份支持；新增 `l10n.dart` 并升级 `SuUiLocalizations`，支持系统语言实时切换并在「外观与交互」提供语言选择（支持中英文搜索），覆盖主导航、任务、历史、新建、分享、首次引导、设置、关于页及免责声明。
- **开源 CI、第三方许可清单与社区模板（`9147b38`）**：新增 `.github/workflows/android-ci.yml`（覆盖 JS 单测、锁定版本 Flutter 分析与测试、Android 单测、`:app:lintDebug` 与 Debug 构建）、脱敏 Issue/PR 模板、[THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md)（逐项核对运行库与 GPL-3.0 对应源码指引）及根 README 开源展示。

### 首次启动引导、应用自更新、脱敏备份恢复与网络策略自恢复（`da5ce08`）

- **首次启动三步引导与按需通知授权**：新增可随时跳过的 `OnboardingPage`（欢迎与分享/粘贴介绍 → 默认保存位置及卸载影响说明 → 按需开启通知）与 `notificationStatus` / `requestNotifications` / `openNotificationSettings` 桥接命令；`AppConfig.resolveOnboardingCompleted` 自动为已有配置的旧版升级用户跳过引导，`/share` 系统分享入口不受阻断。
- **GitHub Releases 应用自更新与双重安全校验**：新增 `AppUpdater` 将应用更新与 yt-dlp 引擎更新分离，支持稳定版/测试版通道、ETag 缓存与 `ProxyPolicy` 代理分流；APK 下载逐跳校验可信 GitHub 域名，下载后及安装前双阶段复核 SHA-256、包名与当前应用签名证书一致性后安全交接系统安装器；关于页拆分展示应用更新、引擎版本与完整开源组件致谢，并保留免责声明与 FlClash 许可原文。
- **脱敏备份恢复与设置页分组重构**：新增 `BackupManager` 与 `HistoryDb` 全量导出/事务去重合并接口，支持通过系统 SAF 导出与导入 JSON 备份（20 MB 上限、白名单字段过滤、剥离 Cookie/代理凭据/高危参数与设备绑定 SAF URI，历史记录按 `task_id` 非破坏性合并）；设置首页归类为「下载 / 通用 / 网络与账号 / 安全与维护 / 关于」五个视觉分区（保留全部既有子页标题与深链接），`yt-dlp 高级参数` 默认折叠、搜索直达自动展开。
- **网络策略自恢复与厂商保活引导**：新增 `NetworkMonitor` 与 `NetworkPolicy`，支持「仅 Wi-Fi 下载」「移动网络大文件提醒（0/50/100/200/500 MB）」「网络恢复后自动继续下载」；等待 Wi-Fi 时不占用 `dataSync` 前台服务时长，Android 12+ 后台限制无法拉起前台服务时改发单条点击继续通知并在回前台后自动恢复调度；新增 `RomKeepAlive` 针对 vivo/iQOO、小米、OPPO/一加、华为/荣耀、三星与通用 Android 提供电池优化状态检测、分厂商保活步骤与系统设置直达。

### 系统分享三模式、重复检测、图集逐项选择与批量下载（`735bcef`）

- **系统分享三模式与引擎复用**：设置页「通知与后台」新增 `shareMode`（`sheet` 快捷确认面板 [默认] / `preview` 自动解析预览 / `quick` 极速后台直下）；极速模式处理单链接时直接后台入队并跳过 Flutter 引擎创建；`MainActivity` 与 `ShareActivity` 共用 `SuApp.flutterEngineGroup`（按需挂载透明 `FlutterFragment`）降低冷启动耗时与内存；多链接分享上限提升至 20 条，支持一键全部按默认设置串行解析入队。
- **重复下载检测与画质升级提示**：新增 `WorkIdentity` 与 `DuplicateChecker`，解析完成后按规范平台作品 ID 与链接同时检索历史库（兼容旧记录）和活动队列，校验本地文件是否存在并识别低清升高清场景（如 720p 极速 → 1080p/4K 高清）；新建面板与分享预览均展示非阻断重复提示卡片（支持打开已有文件、仍然下载或升级画质下载），并在持久化选项中补全清晰度信息。
- **图集逐项网格选择与失败项重试**：新增 `GalleryResources` 与 `ParsedMediaItem`，抖音、小红书与 X 集合解析透出逐项缩略图与类型清单；新建与分享预览面板新增三列缩略图勾选网格（保留原序号与快捷筛选胶囊），并将 `selectedIndices` 与 `failedIndices` 持久化至 `PendingTasks` 与 `HistoryDb`；部分成功或失败的集合任务提供「仅重试失败项」，保留原历史记录与已下载成功文件。
- **多链接批量串行解析**：新增 `BatchParseCoordinator`，新建下载面板支持一次粘贴多条分享文本（最多 20 条去重）、逐条移除与共享下载选项，以有界串行方式依次解析并入队（单条失败隔离）；下载页实时展示批次进度、失败明细、停止（不影响已入队任务）与关闭操作。
- **关于页完善**：关于页补充开源免责声明卡片。

### 系统分享、公共存储与安全体验（`2b8a501`）

- **系统分享直接下载**：新增透明 `ShareActivity`（`ACTION_SEND` `text/plain`）、`ShareLinks`、`ShareSession` 与独立 Flutter `/share` 路由（`SharePage`），净化外部 Intent 防止注入引擎/路由参数，提取最多 16 条公开 HTTP(S) 链接；单链接支持一键「下载并返回」（后台解析入队并通过通知反馈进度）或「先预览，选择下载内容」，多链接支持选择目标预览下载。
- **零权限 `MediaStore` 公共存储与实况保护**：移除 `MANAGE_EXTERNAL_STORAGE` 全文件访问权限（Android 7～9 仅在公共模式下按需申请 `WRITE_EXTERNAL_STORAGE` 并触发 `MediaScannerConnection`）；新增 `StoragePolicy`、`StoragePublisher` 与 `StorageMaintenance`，所有任务先在应用私有 `.staging/<taskId>` 完成下载与后处理再原子发布。公共媒体模式默认按类型分流：实况照片与混排集合写入 `DCIM/Su Downloader`（对 vivo/iQOO `JPG + MP4` 双文件预留同一可用基础文件名并校验提交后名称，防止单侧重命名破坏配对；保留 Motion Photo `_MP` 后缀），纯视频写入 `Movies/Su Downloader`，纯图片与 GIF 写入 `Pictures/Su Downloader`，纯音频写入 `Music/Su Downloader`，独立外挂字幕写入 `Download/Su Downloader`。支持切换应用专属目录、SAF 自定义目录（`ACTION_OPEN_DOCUMENT_TREE` 持久化授权），并提供空间占用统计、保护活动/暂停任务的临时文件清理及一键导出旧私有目录文件至公共媒体库（同步迁移历史记录路径）。
- **历史库 v2 与清单精准防误删**：`HistoryDb` 无损升级至 v2（新增 `media_id`、`output_files_json` 及索引）；重构 `HistoryFilePlan` 与 `DownloadActions.deleteHistory`，彻底移除 `deleteRecursively()`，仅按产物清单（旧图集记录按生成器命名白名单）及弹窗确认列表（`confirmedFiles`）删除任务文件与同名字幕，校验真实父目录防止符号链接越界，非空图集目录及用户自行放入的文件完整保留；`file_paths.xml` 移除 `<root-path>` 与根级 `<files-path>`。
- **Cookie 静态加密、备份隔离与隐私控制**：新增 `CookieCipher` 并将凭据迁至 `noBackupFilesDir/cookies/cookies.enc`，采用 Android Keystore `AES-256-GCM` 静态加密（自动合并清理旧明文 `cookies.txt`/`.bak`，兼容 Windows 原子替换与 `.bak` 加密恢复），解析与下载仅使用 `cacheDir/yt-cookie-snapshots` 短期快照；新增 `backup_rules.xml` 与 `data_extraction_rules.xml` 排除应用数据（含代理凭据、Cookie、WebView、历史与恢复文件）进入云备份或换机迁移；设置页新增「隐私与安全」分组（`clipboardAutoDetect` 新建面板剪贴板自动识别开关、`saveHistory` 历史记录开关及 `DiagnosticReport` 不含 URL/凭据/路径的一键脱敏诊断复制）。
- **完成卡片快捷操作、失败自愈与后台/构建加固**：已完成任务卡展示直接操作按钮（`播放`/`查看`、`分享` 单文件与最多 18 项 `ACTION_SEND_MULTIPLE` 多文件分享、`打开目录` 或私有文件 `存入相册`）及右上角显式 `更多操作` 菜单（历史页同步支持分享）；失败任务卡复用扩展后的分类诊断提供 `重新登录`、`重新解析`（清理解析缓存刷新过期直链）、`检查引擎更新`、`检查代理` 与 `存储设置` 按钮；`DownloadService` 重写 Android 15+ `onTimeout` 在达到系统 `dataSync` 后台时限时安全暂停并落盘队列；通知权限改为用户首次发起解析/入队或开启通知开关时按需请求；构建配置将签名凭据外置至忽略的 `android/keystore.properties`（提供 `keystore.properties.example`、环境变量回退与无签名 Release 支持），Debug 包名隔离为 `com.su.downloader.debug`，`env.bat`/`build.bat` 支持便携工具链优先与系统环境回退。

### 解析与网络

- **X 图片与图文解析修复及单视频/GIF 直出（`4be3650`、`53d4ed2`）**：将 `TwitterMedia` 从已返回 HTTP 403 的 Syndication 接口切换为 X 官方 GraphQL（`TweetResultByRestId`）优先 + `api.fxtwitter.com` 兜底；解析阶段透传 X 登录态 Cookie（`auth_token`/`ct0`），匿名模式缓存 `guest_token` 并在 401/403/429 时自动刷新；去重 `pbs.twimg.com` 原图 URL 中的 `name=orig` 参数避免重复参数导致 404；随后扩展单视频与单 GIF 识别（`animated_gif`、`hasPlayableUrl`、`maxBitrate`），有可用播放地址时直接返回元数据并估算体积，免去解析阶段额外启动 `yt-dlp`（下载仍交由 `YTDLP`，无可用地址或纯文本推文继续回退）。
- **X 多 GIF 与混排下载（`6a1231c`）**：修复多 GIF 被归为多视频、图片与 GIF 混排时漏项的问题。混合内容可选“仅图片”“仅 GIF”或“仅视频”。动图逐个转成 GIF，可按单个文件设置压缩目标；筛选后仍按推文原顺序编号。
- **X 集合 MP4 直链下载、GIF 路径兜底与引用推文回退（`165fd6f`）**：集合中的 MP4 视频与 GIF 源流优先按直链原样下载，仅 HLS（`.m3u8`）回退 `yt-dlp`，免去每项启动 Python 子进程并支持取消断连与截断重试；GraphQL 与 FxTwitter 补齐 `/tweet_video/`、`/tweet_video_thumb/` 路径 GIF 兜底及外层无媒体时的引用推文回退；统一 `moveFile` 安全覆盖/拷贝回退并补齐图片下载失败时的 `.part` 清理。
- **TLS 瞬断重试与摘要日志（`4be3650`）**：`YdlEngine` 补齐 TLS 意外 EOF（`unexpected_eof_while_reading`、`eof occurred in violation of protocol`、`unexpected eof`）及握手超时瞬断重试，并将解析失败摘要提升至警告日志。
- **抖音极速优先（720p）解析模式与短链预检复用（`d34b59e`、`e615fa6`）**：在设置页「引擎与高级」分组新增 `douyinParseMode`（`hd` 高清优先 / `fast` 极速优先 720p，默认 `hd`）及说明文案；极速模式直取移动分享页 `window._ROUTER_DATA`（`/playwm/` 去水印、按 `ratio=` 缩放标称分辨率，图集仍走原分流，失败回退 WebView），并与高清缓存双向隔离（`ParseCacheKey` 纳入 `douyinParseMode`）；`DouyinGallery.resolveShortLink()` 改为手动逐跳跟踪重定向（最多 8 跳、4s/6s 超时，兼容 `m.douyin.com`），高清与图集拿到作品 ID 即停跳，极速模式顺带读取有界 HTML（上限 2 MiB）经 `PreflightSharePage` 直接复用以消除重复分享页请求；下载阶段支持复用已缓存的移动回退结果避免重开 WebView；新建下载面板点击「用高清重解析」（`forceDouyinHd`）时优先复用已解析的规范链接跳过二次短链跳转。
- **代理隔离、冷启动 WebView 污染修复与抖音静默验证空壳提前重载（`ee86937`）**：将 `WebViewProxyPolicy` 改为按需租约制（仅外网登录页启用 WebView 代理，国内解析与登录等待直连就绪）；`ProxyPolicy` 补齐国内字节系/抖音 CDN 与 SDK 直连后缀（不影响海外与 TikTok），并将 `withUpdateProxy` 改为作用域 `ProxySelector` 以根治启动时 `yt-dlp` 更新写入全局代理属性污染 Chromium WebView 的问题；`DouyinWebResolver` 新增静默验证空壳双采样检测与满 5s 提前重载（`silentVerifyShell`，保留 12s `noFinish` 兜底与防误杀），补充跳偏页 `off-target` 即时识别与重载重置 `pollCount`；`DouyinTiming` 与 `WebViewWarmUp` 完成日志提升为 `Log.i`。

### 登录凭证与交互

- **凭证状态诊断与按站点精准清理（`5fdf40f`）**：在 `CookieStore` 补齐抖音（`sessionid`/`sessionid_ss`）与小红书（`web_session`）必要认证规则，统一登录轮询与本地检查；区分 `valid`、`expiring`（7 天内到期）、`expired`、`incomplete`、`unverified`、`missing` 状态；过期条目仅保留用于本地诊断，`createYtdlpSnapshot()` 自动过滤过期与损坏条目；新增 `SiteCookieCleaner` 并以 `webViewLock` 序列化清理与导出，支持通过 `clearSiteCookies` 精准清除单个站点的本机与 WebView 数据而不波及兄弟站点。
- **内置登录页交互与旧开关清理（`5fdf40f`、`6b3a978`）**：移除旧的抖音自动跳转创作服务平台逻辑及 `autoAcquireDouyinCookie` 配置项；抖音与小红书均改用动态对齐本机 WebView Chrome 主版本号的桌面 UA 与 `UserAgentMetadata`，开启混合内容兼容并放开 viewport 双指缩放；抖音登录页注入 1280px 桌面视口脚本并附带 `Accept-Language`，避免手机窄屏折叠扫码登录区；Flutter 登录页通过 `EagerGestureRecognizer` 让拖动与双指缩放优先交给 WebView（避免误触发右滑返回），展示各站点状态、到期时间、刷新与单站清除入口；设置页增加凭证过期/即将到期预警与 `yt-dlp` 更新结果提示。
- **解析失败分类诊断与快捷引导卡片（`45f538c`）**：新增 `ParseDiagnosis` 将常见解析错误归类为认证、过期、访问限制、网络、代理、限流、作品已下架、存储权限、空间不足、链接不支持、引擎异常等类型，仅信任内置站点与合法 `http`/`https` 链接；`FlutterBridge` 新增受控 `openOriginal` 接口；新建下载面板将错误区升级为 `_ParseFailureCard`，按类型提供重新登录对应站点、检查代理、存储设置、检查引擎更新、打开原链接等快捷入口与可展开原始技术详情，底部主按钮出错时切换为「重试解析」。

### 版本与验证记录

- Android（`build.gradle.kts`）与 Flutter（`pubspec.yaml`、`pubspec.lock`、关于页）版本更新为 `1.6.3` / `versionCode = 12`，其中 `pubspec.lock` 同步更新 `cupertino_ui`（`1.1.4` → `1.1.8`）与 `vector_math`（`2.4.3` → `2.4.4`）。
- 2026-12-22 在 `e615fa6` 上执行完整离线验证：Android `testDebugUnitTest` **140 项通过**（0 失败、0 错误、0 跳过）；Flutter `flutter test --no-pub` **44 项通过**；`flutter analyze --no-pub` 在 `lib/` 与 `test/` 下 **0 问题**（仅第三方 `packages/dynamic_color/` 存在 12 条既有 `deprecated_member_use` 提示）；Douyin JS 单测 **28 项通过**。
- 分批验证：`5fdf40f`、`45f538c` 与 `d34b59e` 均已通过各自阶段的 Android 与 Flutter 离线测试。
- 2026-12-22 在 `ee86937` 上执行离线验证与真机抖音实测：Android `testDebugUnitTest` **153 项通过**（0 失败）、`lintDebug` **0 错误 0 警告**、Douyin JS 单测 **28 项通过**；签名 Release APK 覆盖安装至测试机（`com.su.downloader.preview`，保留用户数据，`base.apk` SHA-256 `ad2ae2f5...`），在应用内代理持续开启下抖音冷/热高清解析均通过（`ready:loading, render:0` 与 `yt-dlp` 更新报错归零）。
- `6a1231c` 的离线验证：Android `testDebugUnitTest` **158 项通过**，Flutter `flutter test --no-pub` **46 项通过**，`dart analyze lib test` 未发现问题。本地无声 MP4 样例验证了两项动图转 GIF、普通视频保留 MP4。
- `165fd6f` 的离线验证：Android `testDebugUnitTest` **162 项通过**（0 失败、0 错误、0 跳过，15 个测试套，`TwitterMediaTest` 19 项通过），`:app:lintDebug` 通过（0 错误、0 警告，改动文件 0 问题）。`flutter_ui/` 自 `6a1231c` 起未变动。
- 2026-12-25 在 `2b8a501` 上执行全量离线验证：Android `testDebugUnitTest` **189 项通过**（0 失败、0 错误、0 跳过，21 个测试套，新增 `ShareLinksTest`、`StoragePolicyTest`、`HistoryDbMigrationTest`、`HistoryFilePlanTest`、`EncryptedCookieStoreTest`、`DiagnosticReportTest` 并扩展 `UiBridgeContractTest` 与 `DownloadServiceTest`）；Flutter `flutter test --no-pub` **54 项通过**（新增 `share_page_test.dart` 及快捷操作、失败自愈、存储模式与剪贴板隐私开关用例）；`flutter analyze --no-pub lib test` **0 问题**；Douyin JS 单测 **28 项通过**；`:app:lintDebug` 与 `:app:assembleRelease`（含 R8、资源收缩、`:app:lintVitalRelease` 与 v2 签名校验）均通过。
- 2026-12-25 在 `735bcef` 上执行全量离线验证：Android `testDebugUnitTest` **209 项通过**（0 失败、0 错误、0 跳过，26 个测试套，新增 `PendingTasksTest`、`GallerySelectionTest`、`BatchParseCoordinatorTest`、`DuplicateCheckerTest`、`ShareModeTest` 并扩展 `TwitterMediaTest`、`ShareLinksTest` 与 `UiBridgeContractTest`）；Flutter `flutter test --no-pub` **65 项通过**（新增 `batch_download_test.dart`、`duplicate_banner_test.dart` 并扩展 `share_page_test.dart` 与 `widget_test.dart`）；`flutter analyze --no-pub lib test` **0 问题**；Douyin JS 单测 **28 项通过**；`:app:lintDebug` 通过。
- 2026-12-25 在 `da5ce08` 上执行全量离线验证（未执行 APK 打包）：Android `testDebugUnitTest` **227 项通过**（0 失败、0 错误、0 跳过，30 个测试套，新增 `OnboardingConfigTest`、`AppUpdaterTest`、`BackupManagerTest`、`NetworkPolicyTest`）；Flutter `flutter test --no-pub` **77 项通过**（新增 `onboarding_test.dart`、`app_update_test.dart`、`backup_and_settings_test.dart`、`network_and_rom_test.dart`）；`flutter analyze --no-pub lib test` **0 问题**；Douyin JS 单测 **28 项通过**；`:app:lintDebug` **0 错误**。
- 2026-12-25 在 `2172f0e` / `9147b38` 上执行全量离线验证：Android `testDebugUnitTest` **234 项通过**（0 失败、0 错误、0 跳过，31 个测试套，新增 `PackageMigrationTest` 并扩展 `OnboardingConfigTest`、`BackupManagerTest`）；Flutter `flutter test --no-pub` **88 项通过**（新增 `package_migration_test.dart` 与 `localization_test.dart`）；`flutter analyze --no-pub lib test` **0 问题**；Douyin JS 单测 **28 项通过**；`:app:lintDebug` **0 错误**（0 图标/Manifest/Query 警告）；4 份 `.github` YAML 语法校验通过。
- 2026-12-25 在 `1c3131c`（含 `2ef5b3f`）上执行全量离线验证：Android `testDebugUnitTest` **237 项通过**（0 失败、0 错误、0 跳过，31 个测试套，新增 `DouyinWebResolverTest` 2 项回归与 `StoragePolicyTest.safeFilenameBoundsMultibyteUtf8WithoutSplittingEmoji` 1 项回归）；Flutter `flutter test --no-pub` **91 项通过**（新增历史卡片、存储卡片位置/悬浮提示、失败集合同行重试 3 项用例，并更新 `widget_test.dart` 历史菜单断言、`login_and_parse_test.dart` 与 `backup_and_settings_test.dart`）；`flutter analyze --no-pub lib test` **0 问题**；Douyin JS 单测 **28 项通过**（112.7ms）；`:app:lintDebug` **0 错误**（50 条非阻断警告）。注：本轮提交说明曾提及 `2ef5b3f` 范围的抖音去水印与解析偏好迁移，该部分实际已独立落库于前一提交 `2ef5b3f`。
- 待补充：vivo/iQOO 真机 `DCIM/Su Downloader` 实况相册识别、系统分享三模式与多链接跨应用交互、批量串行解析与图集逐项重试、切网/飞行模式自动恢复、厂商保活跳转、SAF 备份导出导入、应用自更新拉起系统安装器、自适应/单色图标启动器展示、同源包共存迁移卡片、英文界面布局巡检、历史卡片与筛选条渐隐深浅色真机目视验收、旧版覆盖升级迁移及线上 X / YouTube / TikTok 样本回归与 GitHub Release 资产（发布 GPL-3.0 正式包前同步核齐第三方原生库对应源码归档）。

追溯：`4be3650`、`5fdf40f`、`45f538c`、`d34b59e`、`6b3a978`、`53d4ed2`、`e615fa6`、`ee86937`、`6a1231c`、`165fd6f`、`2b8a501`、`735bcef`、`da5ce08`、`2172f0e`、`9147b38`、`2ef5b3f`、`1c3131c`。

## Flutter 改版、正式打包与抖音解析演进（2026-10-25 至 2026-12-21）

本节汇总旧 Compose `v1.6.0` 发布之后至 `3af97c6` 的已提交变化，Flutter 本地正式包仍使用 `1.6.0` / `9`。

### 界面与交互

- 迁移至 Flutter 界面，采用固定上游基线的 FlClash `v0.9.2` 公共组件与液态玻璃着色器；`7c83afe` 正式移除旧 Jetpack Compose 界面源码并将 `MainActivity` 切换为 `FlutterActivity`，下载引擎、队列、历史、配置与认证仍完全由 Kotlin 原生层托管。
- 外观与主题系统大幅扩展：支持跟随系统/浅色/深色与纯黑（AMOLED）模式、预设与自定义主题色板（最多保存 32 个颜色）、4 种色彩风格（`vivid`/`tinted`/`soft`/`monochrome`）、Material You 动态取色（Android 12+）、3 档玻璃材质（无/标准/极效）、导航切换动画（淡入/滑动）、`0.85`–`1.4` 连续字号缩放以及外观页迷你预览。
- 下载、历史和设置三个主页面保持常驻，通过底部 `NavigationDock` 切换；设置改用分组列表与浮动单选菜单，文本/数字输入采用按内容收缩的编辑面板并统一键盘避让。
- 下载与历史卡片统一复用长按菜单（空间允许时优先在卡片下方展开）；历史封面点击播放/打开媒体、正文点击查看历史详情（链接、路径、时间、大小、状态、错误及画质/格式），删除明确区分“仅删除记录”和“删除记录与文件”。
- 优化新建下载面板交互：分享文案在解析开始后自动回填为归一化纯链接；下载内容、清晰度与格式改用浮动选择菜单并将音频与格式分开呈现；清晰展示图片/视频/实况/GIF 数量并恢复实况“智能下载（推荐）”与“全部原始内容”区分；未知文件大小不再显示为 `0 B`。
- 恢复单行链接输入框及右侧粘贴按钮；面板打开且输入为空时自动检测剪贴板，提示一键填入提取出的链接。
- 历史分类支持左右滑动切换，与横向滚动分段控件和果冻式拉伸回弹指示条实时联动，窄屏下选中项自动滚入视野，同时保留搜索词与各分类各自的滚动位置。
- 修复冷启动首帧主题闪变：启动时暂缓 Flutter 首帧以等待原生配置与动态取色（带超时兜底），并将派生页面背景色同步到独立启动主题缓存供原生过渡窗口使用。

### 抖音解析、登录与性能

- 新增原生隐藏 WebView 桌面网页播放器高清解析（`DouyinWebResolver`）与 `DOUYIN_WEB` 下载后端，下载端通过临时 `douyin-web-info.json` 复用 yt-dlp，图集继续保留 `DouyinGallery` 专用路径。
- 强化作品目标校验与缓存约束：严格校验目标作品 ID 与规范链接，禁止缓存首页/推荐页或错配作品的资源，防止下载到非目标视频。
- 解决抖音解析期间后台发声问题：支持静音能力的隐藏 WebView 先开启静音再允许自动播放，旧版 WebView 继续要求播放手势。
- 修复桌面解析超时、加载失败或持续验证后未切换备用线路的问题：复用短链跳转结果并校验作品 ID，桌面尝试上限 45 秒，失败后对已识别视频尝试移动分享页（上限 8 秒），最终进入 yt-dlp 回退时至少预留 15 秒；用户取消立即中止后续线路，图集保持专用分流。
- 2026-12-21（`3af97c6`）进一步优化桌面网页解析稳定性并补充失败现场诊断：明确的视频链接跳过无签名前置 `detail` 接口请求以减少 HTTP 403 与桌面页降级风险；离屏 WebView 配置桌面（`1280×720`）/移动（`390×844`）视口，桌面 UA 与 `UserAgentMetadata` 动态对齐真实 WebView Chrome 主版本号并保持动态桌面 UA 高清缓存优先级；补充验证路由识别、偏离目标或卡在未完成状态时的受控单次自动重载与重载后早退逻辑，忽略 `stopLoading` 触发的旧页面 `onPageFinished`；在 `DouyinTiming` 汇总中记录脱敏诊断与重载/早退统计。
- Flutter 首帧显示后，在前台主线程空闲时通过 `WebViewWarmUp` 异步预热 WebView 内核（每进程仅尝试一次，切后台时取消待执行预热，不提前打开抖音网页），并由 `DouyinParseTiming` 记录全流程各阶段耗时、预热状态与前台会话连续性（不含 URL、作品 ID 或页面文本）。
- 升级内置 WebView 登录与 Cookie 导出：Flutter `LoginPage` 嵌入原生 `LoginPlatformView`；支持 `GET_COOKIE_INFO` 的设备通过 `CookieManagerCompat.getCookieInfo()` 导出含 `HttpOnly`（`#HttpOnly_`）、`Secure`、路径与真实过期时间的 Netscape `cookies.txt`（旧设备兼容回退）；设置页当时新增“抖音自动获取 Cookie”开关（已于 2026-12-21 `5fdf40f` 移除并改为统一的登录凭证诊断与按站点管理）。

### 本地正式包与数据

- 2026-12-20（`1ec8d1d`）移除独立 `preview` 构建类型，将 Flutter 正式构建统一为签名 Release：桌面名称显示 `Su Downloader`，沿用 `com.su.downloader.preview` 包名与原预览签名，直接覆盖安装即可保留原 Flutter 预览版数据。
- `android/封装.bat` 从构建元数据读取版本号，输出 `android/dist/SuDownloader-Flutter-v<版本名>.apk`。
- 原 GitHub `v1.6.0` Compose 安装包使用 `com.su.downloader`，可与 Flutter 版共存，应用数据相互独立。

### 验证记录

- 2026-10-26 反馈修复：Flutter 23 项、Android 78 项测试通过，预览/Debug 构建通过；独立模拟器验证单次解析、本地 MP4 下载、历史查询和仅删记录。详见 [反馈记录](../docs/archive/development/android-flutter-feedback-20261026.md)。
- 2026-10-27 启动主题修复：Flutter 31 项、Kotlin 91 项测试通过，预览构建、vital lint 与浅色/深色/纯黑三种首帧模拟渲染通过。详见 [启动主题记录](../docs/archive/development/android-startup-theme-20261027.md)。
- 2026-12-21 现存四组 Kotlin 单元测试报告共 68 项（`DouyinGalleryTest` 7、`DouyinParseTimingTest` 6、`DouyinWebResolverTest` 33、`YdlEngineRequestTest` 22），0 失败、0 错误、0 跳过。同日只读核验两份本地 Flutter 签名 APK（12 月 20 日 `dist/` 产物与 12 月 21 日 Gradle Release 输出），v2 签名和包信息均通过；文件、哈希、报告统计及源码绑定限制见 [Android 开发记录](../docs/archive/Android开发记录.md)。
- 12 月完整 Flutter/Kotlin/JS/Lint 全量组合、真机覆盖升级/实站点回归及新的 GitHub Release 资产仍待补充记录。

追溯：`99fbe8c`、`0510122`、`b3bab27`、`7c83afe`、`bcdfb01`、`08df97d`、`b6eefdc`、`d3584b8`、`5c163d9`、`3c09271`、`dd75a69`、`ea8f033`、`c4ab8fa`、`1ec8d1d`、`f99f6f7`、`be5c57c`、`ef67b5f`、`3af97c6`。完整开发记录与本地核验见 [Android 开发记录](../docs/archive/Android开发记录.md)。

## 1.6.0（2026-08-30）

以下 1.x 记录保留当时的构建与验证结果。旧版发布页和 APK 已撤下，可通过 [Git 标签](https://github.com/Su457/Su-Downloader/tags)查阅对应源码，安装请前往[最新正式版](https://github.com/Su457/Su-Downloader/releases/latest)。

### 新增

- 下载、历史和设置三页改用 Jetpack Compose `HorizontalPager`；手势滑页和底部导航使用同一 Pager 状态，选中项始终同步。
- 三页分别保留 `LazyListState`/`ScrollState`，横向切换后恢复原滚动位置；相邻页面保持预加载。
- 历史页新增顶部下拉聚焦搜索：列表已在顶部时继续下拉并松手，会定位搜索框、请求焦点并唤起键盘。
- 历史卡片左滑操作改为单卡互斥；列表滚动、横向切页、点击卡片或外部区域时自动收起。
- MP4 循环动图新增 GIF 目标体积压缩，可选 5 MB、10 MB、20 MB 或 1～200 MB 自定义目标。
- GIF 任务新增源格式/大小、预计输出区间、当前压缩档和最终未达目标提示。
- 抖音、小红书实况照片后处理新增 `合成实况 x/y` 阶段进度。

### 完善

- 移除旧的顶层自定义横向指针手势和三页导航栈跳转，统一交由 Pager 处理页面拖动和动画。
- 历史搜索词和筛选条件使用可保存 Compose 状态，页面重组后继续保留。
- 清空历史和删除单条记录改用统一自定义确认弹窗；明确区分“仅删除记录”和“删除记录与文件”，并提示同名字幕会随文件删除。
- GIF 标准转换继续使用最高 1080px、20 fps、256 色；压缩模式依据目标从 1080p/20 fps 逐步降低到 320p/10 fps。
- GIF 压缩最多尝试两档，首档超过目标时再执行下一档，并保留有效结果中体积更小的文件；异常或取消时清理所有隐藏 `.part.gif` 候选。
- GIF 转换阶段显示目标体积；无法达到目标时仍保留有效 GIF，并在完成状态明确说明。
- 实况合成失败继续保留原始图片和动态视频，单组失败不阻断后续组合。

### 修复

- 修复顶层切页手势与历史记录卡片左滑手势竞争的问题。
- 修复横向切换页面后队列、历史和设置滚动位置丢失的问题。
- 修复多个历史卡片操作区可能同时保持展开的问题。
- 修复 GIF 压缩开关和目标大小未写入待恢复任务及历史记录，导致重启/重新下载后配置丢失的问题。
- 修复重新下载 GIF 历史任务时格式可能回落到 MP4 的问题。
- 修复来源本身为 GIF 时，下载已成功但 `YdlEngine.findResultFile()` 未把 `.gif` 识别为媒体结果的问题。
- 修复发布首轮 Lint 发现的最低系统兼容问题：新 GIF 子进程清理调用 API 26 的 `Process.isAlive()`/`destroyForcibly()`，与 `minSdk 24` 冲突；现恢复使用 API 24 可用的 `Process.destroy()`。

### 内部更改

- `DownloadTask` 新增 `gifCompressionEnabled`、`gifTargetBytes`；`PendingTasks` 与 `HistoryDb` 同步持久化，旧记录默认关闭压缩并使用 10 MB 目标。
- `GifCompression` 集中管理目标字节换算、压缩档选择、最多两次尝试和输出区间估算。
- `DouyinGallery`、`XiaohongshuMedia` 增加实况合成进度回调，`QueueManager` 统一转换为 `PROCESSING` 状态和阶段文案。
- Android 版本更新为 `versionName = 1.6.0`、`versionCode = 9`，签名交付文件名更新为 `SuDownloader-v1.6.0.apk`。
- 同次仓库更新还独立完善 Windows 深色/浅色/跟随系统主题，但 Windows 与 Android 仍不共享运行时代码；`experiments/douyin-hd-test/` 未修改。

### 发布验证

- 首轮执行 `clean testDebugUnitTest lintDebug lintRelease assembleRelease`：单元测试及 Release 打包完成，但 Debug/Release Lint 报告 GIF 子进程清理包含 2 个 `NewApi` 错误；完成 API 24 兼容修复后从 `clean` 重新完整验证。
- 最终干净验证：`BUILD SUCCESSFUL in 1m 43s`，86 个任务中 84 个执行、2 个为最新状态。
- `testDebugUnitTest`：61 项测试，0 失败、0 错误、0 跳过，共 10 个测试套件。
- `lintDebug` 与 `lintRelease`：均通过；每个变体 0 错误、25 个非阻断警告、1 个提示。
- Kotlin Debug/Release 编译、R8、资源优化、签名与 APK 打包均通过。
- 已知非阻断构建提示：AGP 旧 Variant API/旧 Kotlin 集成配置后续将弃用；部分内置原生库无法剥离调试符号。
- APK：`SuDownloader-v1.6.0.apk`，55,760,414 字节（53.18 MiB）。
- 包信息：`com.su.downloader`，`versionCode = 9`，`versionName = 1.6.0`，`minSdk = 24`，`targetSdk = 36`，仅包含 `arm64-v8a`。
- 签名：APK Signature Scheme v2 校验通过，签名者 1 个；证书 SHA-256 为 `6A413C7603A00999CCF059D0CCB2DE0A910D12AAF0A5B5EBE44CB67C0AFE22A5`。
- APK SHA-256：`832524FF96E80234ABACB17ADB7E8A31CC6A3952D2AC222AC0EDC25CFDEC4473`。
- 发布时核验了 `SuDownloader-v1.6.0.apk`，远端大小为 55,760,414 字节，摘要与本地 SHA-256 一致。
- 待真机回归：Pager 页面手势及状态保留、历史页下拉搜索和互斥左滑、不同长度 GIF 的压缩效果、多组实况合成阶段进度。

追溯：发布提交 `64850e63ceb68486e6388383850d13ab2ae791ba`；标签 `v1.6.0`。完整说明见 `docs/releases/v1.6.0.md`。

## 1.5.0（2026-08-27）

### 新增

- 新增小红书专用图文下载后端，识别 `xiaohongshu.com`、`xhslink.com` 和 `xhslink.cn` 链接。
- 支持小红书单张图片、多张图片、纯实况图以及静态图与实况图混合图集。
- 支持分别选择静态图片、动态视频或智能实况；智能模式在 vivo/iQOO 设备生成相册兼容的图片与视频组合，在其他兼容设备生成标准 Motion Photo。
- 小红书普通视频笔记继续交由 yt-dlp，保留现有画质、编码和格式选择能力。
- 新增小红书 Cookie 登录入口及解析失败提示；无需登录即可访问的作品仍可直接解析。
- 新增统一代理分流策略，覆盖 yt-dlp 解析与下载、抖音/X/小红书直连资源、Coil 在线封面、登录 WebView 和 yt-dlp 在线更新。
- 新增代理地址格式和端口校验；支持 HTTP、HTTPS、SOCKS、SOCKS4 与 SOCKS5。
- 新增媒体缩略图文字标记：`图片`、`图集`、`实况图`、`多视频`、`混合`、`GIF`。

### 修复

- 修复小红书实况照片静态封面和部分普通图集图片保存后带中央“小红书”水印的问题。
- 根据图片 `traceId` 构造多个原图 CDN 候选，并支持 `spectrum/…` 类型标识。
- 修复 `notes_pre_post/…` 类型图片在重构无水印地址时丢失路径前缀、导致普通图集和实况封面下载返回 HTTP 404 的问题。
- 修复 `notes_uhdr/…` 与 `note_pre_post_uhdr/…` 类型原图在重构地址时丢失命名空间、导致实况仅保存 MP4 或整部作品下载失败的问题。
- 增加网页图片地址去除水印处理模板后的下载兜底，保留平台返回的完整签名目录，兼容无法通过 `traceId` 重构的图片。
- 补充识别 `original`、`origin_img`、`url_multi_level`、`url_size_large` 等小红书原图字段，并优先使用平台返回的有效原图/大图地址，减少无效 CDN 轮询和 HTTP 404。
- 小红书单个资源失败时会刷新作品页获取新地址并重试一次；重试后仍失败时继续下载图集中的其他资源，不再让整组已可用内容全部失败。
- 小红书图集资源改为最多 3 路并行下载，并清理失败下载留下的 `.part` 临时文件；部分成功时在任务结果中显示失败资源数量。
- 修复部分小红书图集解析成功后没有任务封面的问题；封面展示与无水印原图下载改用独立候选地址。
- 小红书任务卡封面恢复为优先显示无水印原图，网页预览图仅在原图地址不可用时兜底。
- 修复任务卡直接加载大尺寸原图或 HEIC 后封面空白的问题；改为加载同源无水印 CDN 生成的 720px JPEG 缩略图。
- 修复 vivo 实况方向处理误重编码真正 JPEG 封面的问题；真正 JPEG 仍按原始字节保留。对于被小红书错误标记并保存为 `.jpg` 的 HEIC，现按文件头识别并转换成 vivo 可配对的真正 JPEG，同时迁移主要拍摄参数。
- vivo 实况方向判断增加图片/视频实际显示比例和中间关键帧内容比对，可区分 0°/180° 与顺/逆 90°；视频在必要时居中裁切到照片比例，并归一为原生相机常见的“横向编码 + Display Matrix”布局。
- 修复部分设备返回硬件位图时关键帧像素读取失败、导致抖音和小红书实况统一回退为原图与 `_live.mp4` 的问题；关键帧比对失败时现安全回退到尺寸/方向元数据，HEIC 解码失败时回退系统 `BitmapFactory`，不再中断实况合成。
- 排除带 `WM`、`wlteh`、`watermark` 等水印特征的网页展示图；无水印原图不可用时不再静默回退到带水印版本。
- 修复开启代理后国内站点页面、图片或视频 CDN 也被强制代理的问题；已识别的国内站点和 `.cn` 域名默认直连。
- 修复代理配置无效时部分网络请求静默回退直连的问题，降低代理绕过风险。
- 修复 yt-dlp 在线更新未使用应用代理且失败原因不明确的问题。
- 修复队列与历史记录中多媒体标签信息过于简略，无法区分图集、实况、多视频和混合内容的问题。
- 修复抖音实况合成失败日志缺少 Android `Log` 引用和模块标签、导致 Debug/Release Kotlin 编译失败的问题。

### 界面与交互调整

- 底部导航改为覆盖在页面底部显示，不再由 `Scaffold` 为导航条额外保留整块页面高度。
- 下载页新增任务按钮上移，避免与底部导航重叠。
- 缩小下载任务卡片的纵向内边距、元素间距和底部操作按钮高度，使卡片更紧凑。
- 新建任务输入从“视频链接”调整为“作品链接”，提示图片、实况和视频均可解析。
- 设置页代理说明改为“国内站点直连，其他站点使用代理”，并显示代理输入错误提示。
- 设置页将“yt-dlp 版本”简化为“版本”，在线更新失败时显示具体错误。
- 小红书内置登录单独使用电脑端 Chrome UA、宽视口和页面缩放，并从桌面版作品页进入；其他站点继续使用移动端模式。

### 内部更改

- 新增 `DownloadBackend.XIAOHONGSHU_MEDIA`，接入队列进度、取消、恢复、清理和历史记录链路。
- 抖音与 X 的直接网络请求改用统一的 `ProxyPolicy`，移除各自重复的代理解析代码。
- Application 持续监听代理设置，使 WebView 与在线封面加载无需重启即可应用新分流规则。
- 引入 AndroidX WebKit 以支持应用内登录 WebView 的代理覆盖与国内域名绕过。
- 增加代理策略和 yt-dlp 请求参数相关的本地测试代码。
- Android 版本更新为 `versionName = 1.5.0`、`versionCode = 8`，签名交付文件名更新为 `SuDownloader-v1.5.0.apk`。

### 发布验证

- 首轮验证发现 `DouyinGallery` 的实况合成失败日志缺少 `Log` 导入和 `TAG`，导致 Debug/Release Kotlin 编译失败；完成最小修复后重新执行全部发布验证。
- `testDebugUnitTest`：57 项测试，0 失败、0 错误、0 跳过。
- `lintDebug` 与 `lintRelease`：均通过并生成 HTML/SARIF 报告；每个变体报告 25 项非阻断提示、0 个阻断错误。
- 干净构建命令：`clean testDebugUnitTest lintDebug lintRelease assembleRelease`；通过 Kotlin 编译、R8、资源优化和签名打包，最终结果为 `BUILD SUCCESSFUL`。
- APK：`SuDownloader-v1.5.0.apk`，55,723,326 字节（53.14 MiB）。
- 包信息：`com.su.downloader`，`versionCode = 8`，`versionName = 1.5.0`，`minSdk = 24`，`targetSdk = 36`，仅包含 `arm64-v8a`。
- 签名：APK Signature Scheme v2 校验通过，签名者数量为 1；证书 SHA-256 为 `6A413C7603A00999CCF059D0CCB2DE0A910D12AAF0A5B5EBE44CB67C0AFE22A5`。
- APK SHA-256：`FDF1E0440CEF26C9C2D8CD36D711C02FD5AC5750202AD0BBE2DA3E7823EE2976`。
- 发布时核验了 `SuDownloader-v1.5.0.apk`，远端大小与 SHA-256 均和本地签名交付物一致。
- 已在 vivo V2408A 真机定位实况仅保存 MP4 的原因：`notes_uhdr` 与 `note_pre_post_uhdr` 原图命名空间被丢失；补全后的原图 CDN 地址已验证返回 `HTTP 200 image/jpeg`。
- 用户已确认修复后小红书实况下载测试成功，静态图与动态视频能够正常取得，不再只留下 `_live.mp4`。
- 真机下载目录已确认普通图集、多图图集及多组实况图片/视频可以写入公共 `Download/Su Downloader/小红书` 目录。
- 待继续验证：任务卡无水印封面、带 EXIF 旋转的实况动态方向、小红书电脑端 WebView 登录与 Cookie 保存、静态/动态内容单独选择、国内直连、海外代理、在线封面及 yt-dlp 在线更新。

追溯：发布提交 `6a79411eab793fe8f51dd1d1ae9ca25aacddb09b`；标签 `v1.5.0`。

## 1.4.0（2026-08-26）

### 新增

- 新增 X/Twitter 多图片、多视频及图文混合解析与集合下载，图片使用原图下载路径，视频继续复用 yt-dlp。
- 新增通用循环动图识别；X 等平台以 MP4 提供的循环动图可使用内置 FFmpeg 转换为标准 GIF。
- 抖音实况图新增标准单文件 Motion Photo 合成；vivo/iQOO 设备可生成相册兼容的同名 JPG + MP4 配对文件。
- 下载后端与媒体展示类型分离，正式加入 `YTDLP`、`DOUYIN_GALLERY`、`TWITTER_MEDIA` 三种后端路由。

### 完善

- 队列、待恢复任务、历史记录和 Compose 界面同步支持 GIF、多视频、混合媒体、后端类型及图片/视频数量。
- 实况照片合成失败时保留原始图片和动态视频，并记录回退结果，避免把未完成的合成显示为成功。
- 发布版本更新为 `versionName = 1.4.0`、`versionCode = 7`。

### 已记录验证

- 50 项 Android 本地单元测试和 `lintDebug` 已重新执行，记录结果为 `BUILD SUCCESSFUL`。
- 签名 Release 构建、R8、资源优化和 Release Lint 已通过。
- 已验证发布 APK 仅包含 `arm64-v8a`，APK Signature Scheme v2 校验通过。

追溯：功能提交 `14fc8c845182a44145181158daff2cc8d19fb273`；发布提交及标签 `968b5c06617a00cc97e488af78752b1b7fc1b5bd`（`v1.4.0`）。

## 1.3.0（2026-08-25）

### 新增

- 新增 Android 抖音图集专用解析与下载后端，支持普通图集、GIF、实况图和静态/动态混合图集。
- 图集任务支持下载全部内容、仅原图或仅动态视频，并按作品建立独立结果目录。
- 新建任务、队列和历史记录增加媒体类型、图片数量及结果目录展示。

### 完善

- 多资源任务接入既有队列、进度、暂停/取消、前台通知、待完成任务恢复和历史记录链路。
- 同一功能提交同步增强了 Windows 抖音图集/视频分流和网页高清解析的取消能力；两个平台仍保持独立实现。
- 发布版本更新为 `versionName = 1.3.0`、`versionCode = 6`。

追溯：功能提交 `b2bd7f1117068e762e3eaf58fd9b373a3b98bee2`；发布提交及标签 `669de05ab5d33879936ac163acdc55f9b0befde0`（`v1.3.0`）。

## 1.2.1（2026-08-25）

### 新增与优化

- 链接提取优先识别 `xiaohongshu.com` 和 `xhslink.com`，并将下载目录映射为“小红书”；本版本尚未包含后续的小红书专用图文下载后端。
- 抖音 WebView 登录从已加载首页发起到创作服务平台的站内跳转，并自动尝试保存 Cookie；超时后保留页面并提供手动指引。
- 将“解析”和“解析并自动下载”意图固化到单次解析 Attempt，旧解析被替换时同步失效，降低自动下载状态串扰。
- 增加小红书目录映射、链接提取和 yt-dlp 请求相关测试。

追溯：发布提交 `e81b07f6b6af113c1c5669f5826debec5a62c7eb`。Git 中没有可确认的 `v1.2.1` 标签。

## 1.2.0（2026-08-24）

### 构建与体积

- Release 构建只保留 `arm64-v8a` ABI，移除其他架构原生负载。
- 启用 R8 代码压缩和资源收缩，并为应用入口、youtubedl-android、FFmpeg 与 Commons Compress 补充保留规则。
- 已记录完成单元测试、Lint、R8 打包、签名和单 ABI 检查。

### 稳定性

- 优化 yt-dlp 解析请求和前台解析通知流程。
- 前台服务增加解析活动处理，使解析与下载期间的后台生命周期更稳定。
- 发布版本更新为 `versionName = 1.2.0`、`versionCode = 4`。

追溯：发布提交及标签 `a9114def0ab3f1526ed7912570e454e2d54b32e5`（`v1.2.0`）。

## 1.1.1（2026-08-24）

- 优化主界面滑动导航和页面切换体验。
- 调整历史记录、设置页面和相关 Compose 界面。
- 发布版本更新为 `versionName = 1.1.1`、`versionCode = 3`。

追溯：发布提交及标签 `0f06a32e78827d127921f4f97f4c3edf9efaf3ca`（`v1.1.1`）。

## 1.1.0（2026-08-23）

### 稳定性

- 修复解析通知与后台下载稳定性，扩展前台服务对解析和下载活动的管理。
- 完善 Cookie 保存、yt-dlp 请求及相关错误处理，并补充 Cookie、下载服务和请求测试。

### 界面

- 调整新建任务、下载队列和设置页面的交互及展示。
- 发布版本更新为 `versionName = 1.1.0`、`versionCode = 2`。

追溯：稳定性提交 `497f8344855c4589caf2a0c748217b4fa29fe82a`；发布提交及标签 `32c9c36d8e76fa1c6f3f27858d4d4155deee8475`（`v1.1.0`）。

## 1.0（2026-08-23）

- 增强 Android 链接解析、Cookie 处理和内置登录稳定性。
- 完善 yt-dlp 请求构建、新建任务解析流程及错误反馈。
- 增加 CookieStore 和 YdlEngine 请求相关测试。

追溯：提交及标签 `45123fd1977413a96311bfb67398b246d6594098`（`v1.0`）。

## 历史边界

- Git 可追溯历史始于 2026-08-22；`v1.0` 之前的初版开发由多个提交逐步形成，不在本文件中虚构为未存在的正式版本。
- `android/dist/`、工具链与签名材料被 Git 忽略，旧 APK 的生成时间、精确构建环境和每次覆盖过程不能只根据提交历史还原。
